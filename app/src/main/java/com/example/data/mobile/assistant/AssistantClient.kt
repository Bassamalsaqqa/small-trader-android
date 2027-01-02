package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.readclient.*
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.data.mobile.session.*
import java.util.UUID

internal enum class Endpoint(val path: String, val request: Rule, val response: Rule) {
    Capabilities("capabilities", AssistantSchema.CapabilitiesRequest, AssistantSchema.Capabilities),
    Turn("turn", AssistantSchema.TurnRequest, one(AssistantSchema.Answer, AssistantSchema.Review, AssistantSchema.Choice)),
    Revise("revise", AssistantSchema.ReviseRequest, one(AssistantSchema.Review, AssistantSchema.Choice)),
    Confirm("confirm", AssistantSchema.ConfirmRequest, one(AssistantSchema.Receipt, AssistantSchema.Status)),
    Cancel("cancel", AssistantSchema.CancelRequest, one(AssistantSchema.Cancelled, AssistantSchema.Receipt)),
    Status("status", AssistantSchema.StatusRequest, one(AssistantSchema.Status, AssistantSchema.Receipt, AssistantSchema.ProvenAbsence)),
    Media("media/prepare", AssistantSchema.PrepareMediaRequest, AssistantSchema.MediaPermit)
}

internal class AssistantFailure(val code: String, val scopedDenial: Boolean = false) : Exception()
internal enum class DocumentStatus { Posted, Reversed }

internal class Reply(val card: Json, val started: Long, val observed: Long, val documentStatus: DocumentStatus? = null, val shopDate: String? = null, val lifecycle: String? = null, val followUps: Boolean = false, val aliases: String? = null, val balanceChoices: Boolean = false, val saleHandoff: Boolean = false, val balanceRole: String? = null, val saleReselect: Boolean = false,
    val history: Boolean = false, val lastPayment: String? = null, val customerCode: String? = null)
internal fun uuid() = UUID.randomUUID().toString()
internal fun Json.parent() = pick("operation_ref", "review_ref", "revision")
internal fun Json.event() = pick("operation_ref", "request_key", "client_event_id", "payload_digest")
internal fun Json.amounts() = pick("total", "cash_received", "due", "currency", "minor_units")

internal fun confirmation(review: Json, key: String = uuid(), event: String = uuid()): Body {
    require(key != event)
    if (review.workflow) require(setOf(key, event, review.str("operation_ref"), review.str("review_ref")).size == 4)
    val version = if (review.workflow) mapOf("workflow_version" to 1) else emptyMap()
    val body = version + review.parent() + review.pick("action_ref", "review_digest") +
        mapOf("protocol_version" to 1, "request_key" to key, "client_event_id" to event)
    return body + ("payload_digest" to Canonical.computeDigest(body).value)
}

internal fun receiptVersion(path: String): String? {
    if (path.substringAfter('/') !in setOf("confirm", "cancel", "status")) return null
    return when (path.substringBefore('/')) {
        "records", "drafts", "posting", "receiving" -> "1"
        "purchases" -> "2"
        else -> null
    }
}

internal class AssistantClient(
    private val transport: ReadClientTransport,
    private val origin: String,
    val company: String,
    val actor: String,
    private val token: () -> String,
    private val denied: () -> Unit,
    private val receiptLifecycle: Boolean = false
) {
    fun post(endpoint: Endpoint, payload: Body, saleHandoff: Boolean = false): Reply {
        require(!saleHandoff || endpoint == Endpoint.Capabilities)
        return send(endpoint.path, endpoint.request, endpoint.response, payload, saleHandoff = saleHandoff)
    }

    fun handoff(payload: Body) = send("sale-handoff", Clarifications.handoff,
        one(AssistantSchema.Receipt, RecordSchema.Review), payload, saleHandoff = true)

    fun openDraft(action: RecordAction, source: String): Reply {
        require(action.editingDraft)
        if (action.purchase) return send("amendments/open", Amendment.Open.request, Amendment.Open.response,
            mapOf("action" to action.key, "source" to source, "amendment_version" to 1))
        return send("drafts/open", Draft.Open.request, Draft.Open.response,
            mapOf("action" to action.key, "source" to source, "draft_version" to 1))
    }

    fun record(endpoint: Record, payload: Body = emptyMap(), profile: RecordProfile = RecordProfile.Create): Reply {
        val body = payload + (profile.version to 1)
        val ids = listOf("operation_ref", "review_ref", "client_event_id", "request_key", "lookup_id")
        val values = ids.mapNotNull { key ->
            when (val raw = body[key]) {
                is com.example.data.mobile.contract.StrictJsonString -> raw.value
                else -> raw as String?
            }
        }
        require(values.distinct().size == values.size)
        if (profile == RecordProfile.Posting || profile == RecordProfile.Receiving) {
            require(endpoint != Record.Revise)
            require((body["form"] as? Json)?.str("source") !in values)
            if (profile == RecordProfile.Posting) {
                val route = Posting.valueOf(endpoint.name)
                return send("posting/" + route.path, route.request, route.response, body)
            }
            val route = Receiving.valueOf(endpoint.name)
            return send("receiving/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.PayrollReversal) {
            val route = PayrollReversal.valueOf(endpoint.name)
            return send("payroll_reversals/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Payroll) {
            val route = Payroll.valueOf(endpoint.name)
            return send("payroll/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Staff) {
            val route = Staff.valueOf(endpoint.name)
            return send("staff/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Returns) {
            val route = Return.valueOf(endpoint.name)
            return send("returns/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Openings) {
            val route = Opening.valueOf(endpoint.name)
            return send("openings/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.StockOpenings) {
            val route = StockOpening.valueOf(endpoint.name)
            return send("stock_openings/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Corrections) {
            val route = Correction.valueOf(endpoint.name)
            return send("corrections/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Inventory) {
            val route = Inventory.valueOf(endpoint.name)
            return send("inventory/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Amendments) {
            val route = Amendment.valueOf(endpoint.name)
            require((body["form"] as? Json)?.str("source") !in values)
            return send("amendments/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Drafts) {
            val route = Draft.valueOf(endpoint.name)
            val source = (body["form"] as? Json)?.str("source")
            require(source == null || source !in values)
            return send("drafts/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Directories) {
            val route = Directory.valueOf(endpoint.name)
            return send("directories/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Quotes) {
            val route = Quote.valueOf(endpoint.name)
            return send("quotes/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Purchases) {
            val route = Purchase.valueOf(endpoint.name)
            return send("purchases/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Catalog) {
            val route = Catalog.valueOf(endpoint.name)
            return send("catalog/" + route.path, route.request, route.response, body)
        }
        if (profile == RecordProfile.Change) {
            val route = Update.valueOf(endpoint.name)
            return send("updates/" + route.path, route.request, route.response, body)
        }
        return send("records/" + endpoint.path, endpoint.request, endpoint.response, body)
    }

    fun work(endpoint: Workflow, payload: Body = emptyMap()): Reply =
        send("workflows/" + endpoint.path, endpoint.request, endpoint.response, payload + ("workflow_version" to 1))

    fun staffReport(endpoint: StaffReport, payload: Body = emptyMap()) =
        send("staff_reports/" + endpoint.path, endpoint.request, endpoint.response, payload + ("staff_report_version" to 1))

    fun sharing(endpoint: Sharing, payload: Body = emptyMap()) =
        send("sharing/" + endpoint.path, endpoint.request, endpoint.response, payload + ("sharing_version" to 1))

    fun alias(endpoint: Alias, payload: Body): Reply {
        val result = send("aliases/" + endpoint.path, endpoint.request, endpoint.response, payload + ("alias_version" to 1))
        require(result.card.str("request_key") == payload["request_key"])
        return result
    }

    fun statement(endpoint: Statement, payload: Body = emptyMap()) =
        send("statements/" + endpoint.path, endpoint.request, endpoint.response, payload + ("statement_version" to 1))

    fun profile(endpoint: Profile, payload: Body = emptyMap(), cataloguePrices: Boolean = false, followUp: Boolean = false, aliases: Boolean = false,
        balanceChoices: Boolean = false, selection: String? = null, history: Boolean = false): Reply {
        require(!history || endpoint == Profile.Capabilities ||
            (endpoint == Profile.Ask && !followUp && payload.keys == setOf("text") && historyQuestion(payload["text"] as String)))
        require(!balanceChoices || endpoint == Profile.Capabilities ||
            (endpoint == Profile.Ask && !followUp && payload.keys == setOf("text")))
        require(selection == null || (balanceChoices && endpoint == Profile.Ask))
        val response = when {
            selection != null -> AssistantSchema.Answer
            balanceChoices && endpoint == Profile.Ask -> one(endpoint.response, Clarifications.choices)
            else -> endpoint.response
        }
        require(!(cataloguePrices || followUp) || endpoint == Profile.Capabilities || endpoint == Profile.Ask)
        require(!aliases || endpoint == Profile.Capabilities)
        val request = payload + ("profile_version" to 1)
        return send("profiles/" + endpoint.path, endpoint.request, response,
            if (endpoint.mutation) request + ("request_key" to uuid()) else request, cataloguePrices, followUp, aliases, balanceChoices, selection, history = history)
    }

    private fun send(path: String, requestRule: Rule, responseRule: Rule, payload: Body, cataloguePrices: Boolean = false, followUp: Boolean = false, aliases: Boolean = false,
        balanceChoices: Boolean = false, selection: String? = null, saleHandoff: Boolean = false, history: Boolean = false): Reply {
        val extendedReceipt = if (receiptLifecycle) receiptVersion(path) else null
        val body = Canonical.serialize(payload + ("protocol_version" to 1))
        require(body.toByteArray().size <= 1048576)
        val reselect = "reselect_lines" in payload
        require(requestRule(StrictJsonParser.parseObject(body).withoutReselection(path)))
        val request = TransportRequest(HttpMethod.POST, "/api/mobile/assistant/v1/companies/$company/" + path,
            origin, headers = mapOf("Accept" to "application/json", "Content-Type" to "application/json",
                "Authorization" to "Bearer " + token()) +
                (if (reselect || path in reselectDiscovery) mapOf(SALE_RESELECT to "1") else emptyMap()) +
                (if (extendedReceipt != null) mapOf("X-Assistant-Receipt-Lifecycle" to extendedReceipt) else emptyMap()) +
                (if (saleHandoff) mapOf("X-Assistant-Sale-Handoff" to "1") else emptyMap()) +
                (if (history) mapOf(HISTORY to "1") else emptyMap()) +
                (if (balanceChoices) mapOf("X-Assistant-Balance-Choices" to "1") else emptyMap()) +
                (if (selection != null) mapOf("X-Assistant-Balance-Choice" to selection) else emptyMap()) +
                (if (aliases) mapOf("X-Assistant-Aliases" to "1") else emptyMap()) +
                (if (followUp) mapOf("X-Assistant-Follow-Up" to "1") else emptyMap()) +
                (if (cataloguePrices) mapOf("X-Assistant-Catalogue-Price" to "1") else emptyMap()), body = body)
        val response = try {
            transport.execute(request)
        } catch (e: HttpTransportException) {
            if (e.httpStatusCode == 403) throw AssistantFailure("DENIED")
            throw e
        }
        if (path == "profiles/capabilities" && response.statusCode == 404) {
            token()
            throw AssistantFailure("NO_PROFILES")
        }
        return decode(response, responseRule, path = path, history = history, extendedReceipt = extendedReceipt, optionalWork = path.endsWith("/capabilities") && !path.startsWith("profiles/")).also {
            require(!reselect || it.saleReselect)
        }
    }

    fun upload(type: String, bytes: ByteArray): Body {
        require(bytes.size in 1..2097152)
        val permit = post(Endpoint.Media, mapOf("request_key" to uuid(), "content_type" to type, "byte_count" to bytes.size))
        val card = permit.card
        require(card.str("content_type") == type && card.require("byte_limit").asInt() >= bytes.size &&
            instant(card.str("expires_at")) > permit.observed)
        val operation = card.str("operation_ref")
        val http = transport as com.example.data.mobile.readclient.http.OkHttpTransport
        require(http.validatedOrigin == origin)
        val response = http.transferAssistantMedia(company, token(), operation, card.str("upload_ref"), type, bytes)
        val result = decode(response, fields("protocol_version" to equal(1), "operation_ref" to equal(operation),
            "media_ref" to AssistantSchema.OpaqueToken, "expires_at" to AssistantSchema.Instant))
        require(instant(result.card.str("expires_at")) > result.observed)
        return result.card.pick("media_ref", "operation_ref") + ("kind" to "media")
    }

    private fun decode(response: TransportResponse, schema: Rule, optionalWork: Boolean = false, extendedReceipt: String? = null,
        path: String? = null, history: Boolean = false): Reply {
        token() // discard a completion from a different workspace
        fun header(name: String) = response.headers.entries.single { it.key.equals(name, true) }.value
        fun verifiedBody(): Json {
            require(header("Cache-Control").split(',').any { it.trim().equals("no-store", true) })
            require(header("Content-Type").substringBefore(';').trim().equals("application/json", true))
            require(response.body.toByteArray().size <= 1048576)
            return StrictJsonParser.parseObject(response.body)
        }
        when (response.statusCode) {
            401 -> { denied(); throw AssistantFailure("DENIED") }
            403 -> {
                // Only a verified closed denial may lead to separate profile discovery.
                val valid = try { AssistantSchema.Error403(verifiedBody()) } catch (_: Exception) { false }
                throw AssistantFailure("DENIED", scopedDenial = valid)
            }
        }
        if (optionalWork && (response.statusCode in setOf(404, 405, 429) || response.statusCode in 500..599)) {
            // A verified platform stop supersedes earlier grants. Proxy outages affect only this extension.
            if (response.statusCode == 503) {
                val stopped = try {
                    val error = verifiedBody()
                    AssistantSchema.Error503(error) && error.str("code") == "STOPPED"
                } catch (_: Exception) { false }
                if (stopped) throw AssistantFailure("STOPPED")
            }
            throw AssistantFailure("UNAVAILABLE")
        }
        val card = verifiedBody()
        if (response.statusCode != 200) {
            val rule = when (response.statusCode) {
                409 -> AssistantSchema.Error409
                422 -> AssistantSchema.Error422
                429 -> AssistantSchema.Error429
                503 -> AssistantSchema.Error503
                else -> throw AssistantFailure("UNAVAILABLE")
            }
            require(rule(card))
            throw AssistantFailure(card.str("code"))
        }
        require(schema(card))
        if (card.workflow || RecordProfile.entries.any { card[it.version] != null }) {
            val ids = listOf("request_key", "operation_ref", "review_ref", "client_event_id", "lookup_id")
                .mapNotNull { card[it]?.asString() }
            require(ids.toSet().size == ids.size)
        }
        val start = instant(header("X-Assistant-Started-At"))
        val end = instant(header("X-Assistant-Time"))
        require(start <= end)
        val scope = if (card["company"] != null) card else card["terms"]?.asObject() ?: card
        if (scope["company"] != null) {
            require(scope.obj("company").str("id") == company && scope.obj("actor").str("id") == actor)
        }
        if (card["company_id"] != null) require(card.str("company_id") == company)
        fun optionalHeader(name: String): String? {
            val matches = response.headers.entries.filter { it.key.equals(name, true) }
            require(matches.size <= 1)
            return matches.singleOrNull()?.value
        }
        // Today's forms must match the company's calendar. Historical receipts keep their original date.
        val today = if (card.workflow && card.str("kind") == "work_review") optionalHeader("X-Assistant-Shop-Date") else null
        if (today != null && today != card.obj("terms").str("date")) throw AssistantFailure("STALE_REVIEW")
        val status = if (card["kind"]?.asString() in setOf("receipt", "work_receipt")) {
            when (optionalHeader("X-Assistant-Document-Status")) {
                null -> null
                "posted" -> DocumentStatus.Posted
                "reversed" -> DocumentStatus.Reversed
                else -> throw IllegalArgumentException("Invalid document status")
            }
        } else null
        if (RecordProfile.entries.any { card[it.version] != null }) {
            val status = optionalHeader("X-Assistant-Record-Status")
            // OkHttp joins repeated values with commas. A lifecycle must be a single state.
            require(status == null || ',' !in status)
            val echo = optionalHeader("X-Assistant-Receipt-Lifecycle")
            // Return receipts already support void independently of this extension.
            if (echo != null || status == "removed" || (status == "void" && card[RecordProfile.Returns.version] == null)) {
                require(extendedReceipt != null && echo == extendedReceipt && card.str("kind") == "record_result" && card.str("state") == "saved")
                val action = RecordAction.from(card.str("action"))
                require(card[action.version] != null)
                require(if (extendedReceipt == "2") {
                    status == "removed" && action == RecordAction.PurchaseDraft && card.obj("record")["number"] === StrictJsonNull
                } else when (status) {
                    "removed" -> action == RecordAction.Sale || action == RecordAction.EditSale
                    "void" -> action.posting
                    else -> false
                })
            }
            return Reply(card, start, end, shopDate = optionalHeader("X-Assistant-Shop-Date"), lifecycle = status,
                saleReselect = response.headers.entries.singleOrNull { it.key.equals(SALE_RESELECT, true) }?.value == "1")
        }
        if (card["staff_report_version"] != null) return Reply(card, start, end, shopDate = requireNotNull(optionalHeader("X-Assistant-Shop-Date")).also { businessDay(it) })
        val echo = history && optionalHeader(HISTORY) == "1"
        val payment = if (history && path == "profiles/ask" && card.optional("kind") != "balance_choices") {
            require(echo && card.optional("kind") == "answer" && card.optional("metric") == "record.balance" &&
                optionalHeader("X-Assistant-Balance-Role") == "customer")
            val cutoff = businessDay(requireNotNull(optionalHeader("X-Assistant-Shop-Date")))
            requireNotNull(optionalHeader("X-Assistant-Last-Payment")).also {
                if (it != "none") require(businessDay(it) <= cutoff)
            }
        } else null
        val shopDay = if (path == "statements/capabilities") optionalHeader("X-Assistant-Shop-Date") else today
        return Reply(card, start, end, status, shopDay, history = echo, lastPayment = payment,
            customerCode = if (payment != null) customerCode(optionalHeader("X-Assistant-Customer-Code")) else null,
            followUps = optionalHeader("X-Assistant-Follow-Up") == "1",
            aliases = optionalHeader("X-Assistant-Aliases"), balanceChoices = optionalHeader("X-Assistant-Balance-Choices") == "1",
            saleHandoff = optionalHeader("X-Assistant-Sale-Handoff") == "1",
            balanceRole = optionalHeader("X-Assistant-Balance-Role")?.also {
                require(card.optional("kind") == "answer" && card.optional("metric") == "record.balance")
                require(it == "customer" || it == "vendor")
            })
    }
}

internal fun Reply.proposal(parent: Json?, actions: List<String>): Json {
    when (card.str("kind")) {
        "answer" -> {
            require(parent == null && "record.balance" in actions && instant(card.str("as_of")) <= observed)
            require((card.dec("balance").signum() == 0) == (card.str("direction") == "settled"))
        }
        "review", "choice" -> {
            require(instant(card.str("expires_at")) > observed)
            if (parent != null) {
                require(card.str("operation_ref") == parent.str("operation_ref") &&
                    card.str("review_ref") != parent.str("review_ref") &&
                    card.require("revision").asLong() == parent.require("revision").asLong() + 1)
                if (card["action_ref"] != null) require(card["action_ref"] != parent["action_ref"])
            }
            if (card.str("kind") == "review") {
                require("sale.cash.partial" in actions)
                card.verifySale()
            } else {
                val options = card.rows("options")
                require(options.distinctBy { it.str("choice_ref") }.size == options.size)
            }
        }
        else -> error("Unsupported card")
    }
    return card
}

internal fun evidence(review: Json, command: Body, dispatched: Long): Json {
    val terms = review.obj("terms")
    val details = if (review.workflow) review.pick("action") + terms.pick("amount", "currency") else terms.amounts()
    val owner = if (review.workflow) review else terms
    val record = command - "action_ref" + details + review.pick("expires_at") +
        mapOf("company_id" to owner.obj("company").str("id"), "dispatched" to dispatched)
    return StrictJsonParser.parseObject(Canonical.serialize(record))
}

internal fun Reply.outcome(original: Json, lookup: String?): Json {
    val sent = original.require("dispatched").asLong()
    require(original.workflow == card.workflow)
    require(sent <= started && original.event() == card.event() && original["company_id"] == card["company_id"])
    if (card.str("state") == "committed") {
        require(instant(card.str("posted_at")) in sent..observed &&
            original["review_digest"] == card["review_digest"])
        if (original.workflow) {
            require(card.str("kind") == "work_receipt")
            card.verifyWork(original.moneyAction())
            require(original.pick("amount", "currency") == card.obj("terms").pick("amount", "currency"))
        } else {
            require(original.amounts() == card.amounts() && card["invoice_id"] != card["payment_id"] &&
                card["invoice_number"] != card["payment_receipt_number"])
        }
    } else {
        require(instant(card.str("checked_at")) in started..observed)
        if (card.str("state") == "known_absent") {
            require(card.str("lookup_id") == lookup && original.parent() == card.parent() &&
                card["review_digest"] == original["review_digest"] && card["expires_at"] == original["expires_at"])
        }
    }
    return card
}

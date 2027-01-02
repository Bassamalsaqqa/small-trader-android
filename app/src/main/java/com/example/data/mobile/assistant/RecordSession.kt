package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonNull

internal data class RecordState(
    val actions: List<RecordAction> = emptyList(),
    val action: RecordAction? = null,
    val card: Json? = null,
    val stale: Boolean = false,
    val revisionLost: Boolean = false,
    val lifecycle: String? = null,
    val manualPrice: Boolean = false,
    val origin: DraftOrigin? = null,
    val postCandidate: RecordAction? = null,
    val authorizedPost: RecordAction? = null,
    val deliveryInvoice: Json? = null,
    val canOpenDraft: Boolean = false,
    val saleReselect: Boolean = false
) {
    val canFinish get() = when (card?.optional("state")) {
        "saved" -> action?.posting != true || lifecycle == "posted" || lifecycle == "void"
        "cancelled" -> true
        "rejected" -> action == RecordAction.OpeningStock
        else -> false
    }
}

internal fun recordCommand(review: Json, key: String = uuid(), event: String = uuid()): Body {
    val body = review.parent() + review.pick("action_ref", "review_digest") +
        mapOf("protocol_version" to 1, RecordAction.from(review.str("action")).version to 1, "request_key" to key, "client_event_id" to event)
    return body + ("payload_digest" to Canonical.computeDigest(body).value)
}

/** Serialized by AssistantHost. Status and cancellation do not need new-work grants. */
internal class RecordSession(
    private val api: AssistantClient, private val records: Recovery,
    private val manualPrice: Boolean = false,
    private val drafts: Recovery? = null, private val draftsEnabled: Boolean = false,
    private val amendments: Recovery? = null, private val amendmentsEnabled: Boolean = false,
    private val recordPermissions: Set<String> = emptySet(),
    private val postingEnabled: Boolean = false,
    private val receivingEnabled: Boolean = false,
    private val postingScope: PostingScope? = null,
    private val purchaseReturnsEnabled: Boolean = false,
    private val clock: () -> Long
) {
    var state = RecordState()
        private set
    private data class Revision(val action: RecordAction, val form: Json, val parent: Json?, val payload: Body)
    private var attempt: Revision? = null
    private var pending: Json? = null
    // Posting atomically replaces the proof in the original draft's encrypted slot.
    private var postingSlot: Recovery? = null
    private val store get() = when {
        state.action?.posting == true -> checkNotNull(postingSlot)
        state.action == RecordAction.EditPurchase -> checkNotNull(amendments)
        state.action?.editingDraft == true -> checkNotNull(drafts)
        else -> records
    }
    private var receipt: RecordState? = null
    private var anchor = 0L
    private var received = 0L

    fun clear() {
        postingSlot = null
        state = RecordState()
        receipt = null
        attempt = null
        pending = null
    }

    private fun requireRecoveryGrant(action: RecordAction) {
        if (!action.employee && !action.payroll) return
        val allowed = "employees.view" in recordPermissions && when (action) {
            RecordAction.Advance, RecordAction.ReverseAdvance -> "money.cash.view" in recordPermissions &&
                ("payroll.advance.manage" in recordPermissions || "payroll.salary.view" in recordPermissions)
            RecordAction.SalaryEntry, RecordAction.ReverseEntry -> "payroll.salary.view" in recordPermissions
            RecordAction.SalaryPayment, RecordAction.ReversePayment -> "money.cash.view" in recordPermissions && "payroll.salary.view" in recordPermissions
            else -> action.employee
        }
        if (!allowed) throw AssistantFailure("DENIED")
    }

    fun restore(): Boolean {
        // A crash between writing an edit proof and retiring its parent can leave both.
        val edit = drafts?.read()
        val amendment = amendments?.read()
        check(edit == null || amendment == null)
        val saved = amendment ?: edit ?: records.read() ?: return false
        val action = RecordAction.from(saved.str("action"))
        requireRecoveryGrant(action)
        if (action.payrollReversal) require(AssistantSchema.Digest(saved.require("target_digest")) && saved.actionDigest() == saved.str("action_digest"))
        else if (action.payroll) require(saved.payrollProof() == saved.pick("action_digest", "target_digest"))
        if (action.posting) {
            require(edit == null || action == RecordAction.CreditSale)
            require(amendment == null || action == RecordAction.ReceivePurchase)
            postingSlot = if (edit != null) drafts else if (amendment != null) amendments else records
        } else {
            require((action.profile == RecordProfile.Drafts) == (edit != null))
            require((action.profile == RecordProfile.Amendments) == (amendment != null))
        }
        require(saved.str("company_id") == api.company && saved.require(action.version).asInt() == 1)
        require(RecordProfile.entries.count { saved[it.version] != null } == 1)
        if (action.bindsTarget) require(AssistantSchema.Digest(saved.require("target_digest")))
        pending = saved
        state = RecordState(action = action)
        return true
    }

    fun discover(profile: RecordProfile = RecordProfile.Create) {
        check(profile != RecordProfile.Posting && profile != RecordProfile.Receiving)
        check(pending == null && profile != RecordProfile.Drafts && profile != RecordProfile.Amendments)
        if (profile in setOf(RecordProfile.Payroll, RecordProfile.PayrollReversal) && RecordAction.entries.none {
                it.profile == profile && recordPermissions.containsAll(it.payrollGrants()) }) return
        if (profile == RecordProfile.Staff && !recordPermissions.containsAll(
                listOf("ai.assistant.use", "employees.view", "employees.manage"))) return
        if (profile == RecordProfile.Returns && RecordAction.entries.none { it.canReturn(recordPermissions, purchaseReturnsEnabled) }) return
        if (profile == RecordProfile.Openings && RecordAction.entries.none { it.opening && it.canOpenBalance(recordPermissions) }) return
        val stockGrant = when (profile) {
            RecordProfile.Inventory -> "inventory.stock.transfer"
            RecordProfile.StockOpenings, RecordProfile.Corrections -> "inventory.stock.adjust"
            else -> null
        }
        val missingCost = profile == RecordProfile.StockOpenings && "inventory.cost.view" !in recordPermissions
        if (missingCost || (stockGrant != null && !recordPermissions.containsAll(listOf("ai.assistant.use", "inventory.stock.view", stockGrant)))) {
            state = state.copy(actions = state.actions.filterNot { it.profile == profile })
            return
        }
        val reply = api.record(Record.Capabilities, profile = profile)
        val offered = reply.card.strings("actions").map(RecordAction::from)
        require(offered.all { it.profile == profile })
        state = RecordState(actions = state.actions.filter { it.profile != profile } +
            offered.filter {
                (!it.payroll || recordPermissions.containsAll(it.payrollGrants())) &&
                (!it.returning || it.canReturn(recordPermissions, purchaseReturnsEnabled)) &&
                (!it.opening || it.canOpenBalance(recordPermissions)) &&
                    (!it.priced || "inventory.cost.view" in recordPermissions)
            }, manualPrice = manualPrice,
            saleReselect = if (profile == RecordProfile.Create) reply.saleReselect else state.saleReselect)
    }

    fun canHandoff(source: Json) = postingEnabled && draftsEnabled && postingScope != null &&
        state.action == null && RecordAction.Sale in state.actions && RecordAction.CreditSale.canPostDraft(recordPermissions) &&
        source.canBecomeDraft(manualPrice)

    fun acceptHandoff(source: Json, reply: Reply) {
        check(canHandoff(source))
        checkStorage()
        reply.card.verifyHandoff(source)
        val invoice = reply.card.obj("terms")
        checkNotNull(postingScope).verify(invoice, false)
        accept(reply, RecordAction.Sale, invoice.obj("form"), null, verifiedHandoff = true)
    }

    fun checkPosting(card: Json) {
        val action = checkNotNull(state.postCandidate)
        check(state.card === card && action.canPostDraft(recordPermissions))
        val grant = api.record(Record.Capabilities, profile = action.profile)
        if (action.key !in grant.card.strings("actions")) {
            state = state.copy(postCandidate = null)
            return
        }
        // A receipt alone cannot tell the operator which warehouse or quantities to acknowledge.
        val invoice = if (action == RecordAction.ReceivePurchase) {
            val proof = checkNotNull(pending)
            check(store.read() == proof && proof.str("result_digest") == Canonical.computeDigest(card).value)
            val opened = api.openDraft(RecordAction.EditPurchase, card.str("operation_ref"))
            require(opened.started >= grant.observed)
            val snapshot = DraftOrigin.verified(card, state.lifecycle, opened, manualPrice).before
            require(snapshot.obj("warehouse").str("label").isNotBlank())
            require(Canonical.computeDigest(snapshot).value == proof.str("invoice_digest"))
            checkNotNull(postingScope).verify(snapshot, true)
            snapshot
        } else null
        state = state.copy(postCandidate = null, authorizedPost = action, deliveryInvoice = invoice)
    }

    fun reviewPosting(card: Json, receivedInFull: Boolean) {
        val action = checkNotNull(state.authorizedPost)
        check(state.card === card && state.lifecycle == "draft" && receipt == null)
        check(receivedInFull == (action == RecordAction.ReceivePurchase))
        val proof = checkNotNull(pending)
        check(store.read() == proof && proof.str("result_digest") == Canonical.computeDigest(card).value)
        if (receivedInFull) require(Canonical.computeDigest(checkNotNull(state.deliveryInvoice)).value == proof.str("invoice_digest"))
        val source = card.str("operation_ref")
        val form = recordJson(mapOf("source" to source) + if (receivedInFull) mapOf("received_in_full" to true) else emptyMap())
        val key = uuid()
        val reply = api.record(Record.Prepare, mapOf("form" to form, "action" to action.key, "request_key" to key), action.profile)
        val terms = reply.card.obj("terms")
        require(setOf(source, key, reply.card.str("operation_ref"), reply.card.str("review_ref")).size == 4)
        require(terms.obj("source")["id"] == card.obj("record")["id"])
        val invoice = terms.obj("invoice")
        require(Canonical.computeDigest(invoice).value == proof.str("invoice_digest"))
        checkNotNull(postingScope).verify(invoice, receivedInFull)
        if (!receivedInFull && !manualPrice) require(invoice.rows("lines").none { it.str("basis") == "manual" })
        val original = state.copy(authorizedPost = null, postCandidate = action, deliveryInvoice = null)
        val slot = store
        accept(reply, action, form, null)
        postingSlot = slot
        receipt = original
        state = state.copy(actions = listOf(action))
    }

    fun openDraft(card: Json) {
        check(state.canOpenDraft && state.card === card)
        val action = RecordAction.from(checkNotNull(DraftOrigin.actionFor(card, state.lifecycle)))
        val reselect: Boolean
        val reply = try {
            val grants = api.record(Record.Capabilities, profile = action.profile)
            reselect = grants.saleReselect
            if (action.key !in grants.card.strings("actions")) throw AssistantFailure("DRAFT_EDIT_DENIED")
            api.openDraft(action, card.str("operation_ref")).also { require(it.started >= grants.observed) }
        } catch (error: AssistantFailure) {
            if (!error.scopedDenial && error.code != "DRAFT_EDIT_DENIED") throw error
            state = state.copy(canOpenDraft = false)
            throw AssistantFailure("DRAFT_EDIT_DENIED")
        }
        val opened = DraftOrigin.verified(card, state.lifecycle, reply, manualPrice)
        receipt = state
        state = RecordState(listOf(action), action, manualPrice = manualPrice, origin = opened, saleReselect = reselect)
    }

    fun returnToReceipt() {
        check((state.origin != null || state.action?.posting == true) && attempt == null)
        state = checkNotNull(receipt)
        receipt = null
    }

    private fun checkStorage() {
        if (receipt == null) {
            check(pending == null && records.read() == null && drafts?.read() == null && amendments?.read() == null)
        } else {
            val prior = checkNotNull(pending)
            check(prior.optional("terminal") == "saved")
            if (state.action?.posting == true) check(store.read() == prior)
            else if (prior[checkNotNull(state.action).version] != null) check(store.read() == prior)
            else check(records.read() == prior && drafts?.read() == null && amendments?.read() == null)
        }
    }

    fun prepare(action: RecordAction, form: Json, parent: Json? = null, reselectLines: List<Int> = emptyList()) {
        check(!action.posting)
        check(action in state.actions && parent === state.card)
        check(attempt == null)
        checkStorage()
        if (action.payroll) form.checkPayrollForm(action, parent?.obj("terms")?.obj("form"))
        if (action.employee) {
            require(Json(form.properties - "changes").validIdentityFields())
            if (action == RecordAction.EmployeeEdit) require(form.obj("changes").validIdentityFields())
            if (parent != null) require(form["code"] == parent.obj("terms")["code"])
        }
        if (action.returning) {
            require(form.properties.keys.all { form.str(it).safeReturnText() })
            if (parent != null) require(form.properties - setOf("quantity", "reason") ==
                parent.obj("terms").obj("form").properties - setOf("quantity", "reason"))
        }
        if (action.opening) {
            require(form.validOpeningForm())
            if (parent != null) require(form["party_code"] == parent.obj("terms").obj("form")["party_code"])
        }
        if (action == RecordAction.Product) require(!form.optional("sku").isNullOrBlank())
        if (action.draft && !action.update && !manualPrice) check(form.rows("lines").all { it["unit_price"] === StrictJsonNull })
        val input = if (action.editingDraft) {
            val opened = checkNotNull(state.origin)
            opened.checkForm(form)
            require(opened.before.obj("form") != form)
            recordJson(mapOf("source" to opened.source.str("operation_ref"), "proposed" to form))
        } else form
        val payload = mapOf("action" to action.key, "form" to input, "request_key" to uuid())
        if (parent == null && reselectLines.isEmpty()) {
            accept(api.record(Record.Prepare, payload, action.profile), action, form, null)
        } else {
            if (parent != null) check(parent.str("kind") == "record_review" && state.action == action)
            val request = payload + (parent?.parent() ?: emptyMap())
            val frozen = if (reselectLines.isEmpty()) request else {
                check(state.saleReselect && (action == RecordAction.EditSale || (action == RecordAction.Sale && parent != null)))
                request + ("reselect_lines" to reselectLines.toList())
            }
            attempt = Revision(action, form, parent, frozen)
            state = state.copy(stale = true, revisionLost = true)
            recoverRevision()
        }
    }

    // A revision never authorizes a save. Forget both reviews without issuing a cancellation.
    fun leaveRevision() {
        check(attempt != null && state.revisionLost)
        attempt = null
        if (receipt != null) return returnToReceipt()
        state = RecordState(actions = state.actions, manualPrice = manualPrice, saleReselect = state.saleReselect)
    }

    fun recoverRevision() {
        val revision = checkNotNull(attempt)
        check(state.card === revision.parent && state.revisionLost)
        checkStorage()
        val reply = try {
            api.record(if (revision.parent == null) Record.Prepare else Record.Revise, revision.payload, revision.action.profile)
        } catch (e: AssistantFailure) {
            if (e.code in setOf("CANNOT_PREPARE", "STALE_REVIEW", "CONFLICT")) {
                attempt = null
                state = state.copy(revisionLost = false)
            }
            throw e
        }
        accept(reply, revision.action, revision.form, revision.parent)
        attempt = null
    }

    private fun accept(reply: Reply, action: RecordAction, form: Json, parent: Json?, verifiedHandoff: Boolean = false) {
        val card = reply.card
        if (action.editingDraft) checkNotNull(state.origin).verifyReview(card, form, parent)
        else {
            card.verifyRecord(action, form)
            card.verifyRecordIdentities(parent, action, verifiedHandoff)
        }
        var expired = instant(card.str("expires_at")) <= reply.observed
        if (action.posting || action.draft || action.quoteStatus || action.excludesEntities) {
            val today = reply.shopDate ?: throw AssistantFailure("STALE_REVIEW")
            val day = instant(today + "T00:00:00Z")
            val terms = card.obj("terms")
            if (action.quoteStatus) terms.verifyQuoteDate(action, today)
            val issued = when {
                action.posting -> terms.obj("invoice").str(if (action == RecordAction.ReceivePurchase) "purchase_date" else "issue_date")
                action.opening -> {
                    require(form.str("opening_date") <= today)
                    today
                }
                action.quoteStatus -> today
                action.payroll -> terms.str("date")
                action.returning -> terms.str("return_date")
                action.movement -> terms.str("movement_date")
                action == RecordAction.EditPurchase -> terms.obj("after").str("purchase_date")
                action.purchase -> terms.str("purchase_date")
                action.editingDraft -> terms.obj("after").str("issue_date")
                else -> terms.str("issue_date")
            }
            if (issued > today) throw AssistantFailure("STALE_REVIEW")
            require(day <= reply.observed + 14 * 3600000L && day + 86400000L > reply.started - 12 * 3600000L)
            expired = expired || issued < today
        }
        val revision = card.require("revision").asLong()
        if (parent == null) require(revision == 1L) else {
            require(parent["operation_ref"] == card["operation_ref"] && parent["review_ref"] != card["review_ref"] &&
                parent["action_ref"] != card["action_ref"] && revision == parent.require("revision").asLong() + 1)
        }
        require(card.str("operation_ref") != card.str("review_ref"))
        if (parent != null) require(reply.started >= anchor)
        if (expired && parent == null) throw AssistantFailure("STALE_REVIEW")
        anchor = reply.observed
        received = clock()
        state = RecordState(state.actions, action, card, stale = expired, manualPrice = manualPrice, origin = state.origin, saleReselect = state.saleReselect)
    }

    // Persist only a local fingerprint of the receipt this edit replaces. A crash
    // between writes may leave two slots, and a later writer can change either.
    private fun editParent(action: RecordAction): Body {
        val prior = pending ?: return emptyMap()
        if (!action.editingDraft) return emptyMap()
        if (prior[action.version] != null) return prior.properties.filterKeys { it == "edit_parent_digest" }
        return mapOf("edit_parent_digest" to Canonical.computeDigest(prior).value)
    }

    fun save(review: Json) {
        check(review === state.card && !state.stale && state.action in state.actions)
        checkStorage()
        check(review.str("kind") == "record_review")
        state = state.copy(stale = true)
        val sent = anchor + (clock() - received).coerceAtLeast(0)
        if (sent >= instant(review.str("expires_at"))) throw AssistantFailure("STALE_REVIEW")
        val action = checkNotNull(state.action)
        val target = when {
            action.payroll -> review.payrollProof() + ("excluded_ids" to review.receiptExclusions())
            action.excludesEntities -> mapOf("excluded_ids" to review.receiptExclusions())
            action.bindsTarget -> mapOf("target_digest" to review.obj("terms").targetDigest(action))
            else -> emptyMap()
        }
        val command = recordCommand(review)
        val parentProof = if (action.posting) mapOf("draft_proof" to checkNotNull(pending)) else emptyMap()
        val proof = recordJson((command - "action_ref") + parentProof + editParent(action) + target + review.draftFingerprint(action) + review.pick("action", "expires_at") +
            mapOf("company_id" to api.company, "dispatched" to sent / 1000 * 1000))
        val prior = pending
        if (action.posting) {
            require(review.obj("terms").obj("source").str("operation_ref") !in command.values)
            store.replace(checkNotNull(prior), proof)
        } else if (action.editingDraft) {
            val source = checkNotNull(state.origin).source.str("operation_ref")
            require(source !in command.values)
            store.replace(prior?.takeIf { it[action.version] != null }, proof)
        } else store.replace(null, proof)
        receipt = null
        pending = proof
        state = RecordState(action = state.action)
        if (!action.posting && prior != null && prior[action.version] == null) records.replace(prior, null)
        resolve(api.record(Record.Confirm, command, action.profile), proof, initialConfirmation = true)
    }

    fun lookup() {
        requireRecoveryGrant(checkNotNull(state.action))
        val proof = checkNotNull(pending)
        val lookup = uuid()
        require(lookup != proof.str("review_ref"))
        state = RecordState(action = state.action)
        resolve(api.record(Record.Status, proof.event() + ("lookup_id" to lookup), checkNotNull(state.action).profile), proof, lookup)
    }

    fun cancel(review: Json) {
        requireRecoveryGrant(checkNotNull(state.action))
        check(state.card === review && attempt == null)
        val proof = pending.takeIf { receipt == null }
        if (proof == null) check(review.str("kind") == "record_review")
        else check(review.str("state") == "known_absent")
        state = state.copy(stale = true)
        val action = checkNotNull(state.action)
        val reply = api.record(Record.Cancel, review.parent() + ("request_key" to uuid()), action.profile)
        val result = reply.card
        require(review.parent() == result.parent())
        require(reply.started >= (proof?.latestObservation() ?: anchor))
        if (result.str("state") == "saved") {
            if (proof != null) return resolve(reply, proof)
            val expected = recordCommand(review, result.str("request_key"), result.str("client_event_id"))
            require(expected["payload_digest"] == result.str("payload_digest") &&
                result["review_digest"] == review["review_digest"] && result["action"] == review["action"])
            if (action.bindsTarget) result.verifyTarget(action, review.obj("terms").targetDigest(action))
            if (action.excludesEntities) result.verifyReceiptIds(action, review.receiptExclusions())
            verifySaved(reply, anchor)
            if (action.excludesEntities) {
                val recovered = recordJson((expected - "action_ref") + review.pick("action", "expires_at") +
                    mapOf("company_id" to api.company, "dispatched" to anchor / 1000 * 1000,
                        "excluded_ids" to review.receiptExclusions()) + (if (action.payroll) review.payrollProof() else emptyMap()))
                store.replace(null, recovered)
                pending = recovered
                state = RecordState(action = action)
                return resolve(reply, recovered)
            }
            if (receipt != null) {
                val proofFields = (expected - "action_ref") + review.pick("action", "expires_at") +
                    mapOf("company_id" to api.company, "dispatched" to anchor / 1000 * 1000,
                        "target_digest" to review.obj("terms").targetDigest(action))
                val old = checkNotNull(pending)
                val parent = if (action.posting) mapOf("draft_proof" to old) else editParent(action)
                val saved = recordJson(proofFields + parent)
                store.replace(old.takeIf { action.posting || it[action.version] != null }, saved)
                pending = saved
                receipt = null
                state = RecordState(action = action)
                if (!action.posting && old[action.version] == null) records.replace(old, null)
                return resolve(reply, saved)
            }
        } else if (receipt != null) {
            return returnToReceipt()
        } else if (proof != null) {
            if (action.posting) return resumeDraft(proof)
            retireProof(proof)
            pending = null
        }
        show(reply)
    }

    private fun resumeDraft(post: Json) {
        val draft = post.obj("draft_proof")
        require(draft.str("company_id") == api.company && draft.str("terminal") == "saved")
        store.replace(post, draft)
        clear()
        check(restore())
        lookup()
    }

    private fun verifySaved(reply: Reply, earliest: Long) {
        val card = reply.card
        require(instant(card.str("saved_at")) in earliest..reply.observed)
        if (state.action?.purchase == true) require(card.obj("record")["number"] === StrictJsonNull)
        if (state.action == RecordAction.Quote) require(!card.obj("record").optional("number").isNullOrBlank())
    }

    private fun resolve(reply: Reply, proof: Json, lookup: String? = null, initialConfirmation: Boolean = false) {
        val card = reply.card
        val sent = proof.require("dispatched").asLong()
        require(proof.latestObservation() <= reply.started && proof.event() == card.event() && proof["company_id"] == card["company_id"])
        check(store.read() == proof)
        val outcome = card.str("state")
        if (outcome == "saved") {
            require(proof.parent() == card.parent() && proof["review_digest"] == card["review_digest"] &&
                proof["action"] == card["action"])
            val action = checkNotNull(state.action)
            if (action.payroll) {
                card.verifyPayrollEvidence(proof, reply.lifecycle, initialConfirmation)
            }
            if (action.bindsTarget) card.verifyTarget(action, proof.str("target_digest"))
            if (action.excludesEntities) card.verifyReceiptIds(action, proof.strings("excluded_ids"))
            verifySaved(reply, sent)
        } else {
            require(instant(card.str("checked_at")) in reply.started..reply.observed)
            if (outcome == "known_absent") require(card.str("lookup_id") == lookup &&
                proof.parent() == card.parent() && proof["review_digest"] == card["review_digest"] &&
                proof["expires_at"] == card["expires_at"])
        }
        if (outcome == "cancelled" && state.action?.posting == true && proof["terminal"] == null) {
            return resumeDraft(proof)
        }
        val terminal = proof.optional("terminal")
        val fields = proof.properties.toMutableMap()
        if (terminal != null) {
            require(terminal == outcome)
            if (terminal == "saved") require(proof.str("result_digest") == Canonical.computeDigest(card).value)
        } else if (outcome == "saved" || outcome == "cancelled" ||
            (outcome == "rejected" && state.action == RecordAction.OpeningStock)) {
            fields["terminal"] = StrictJsonString(outcome)
            if (outcome == "saved") fields["result_digest"] = StrictJsonString(Canonical.computeDigest(card).value)
        }
        // Receipt time still uses dispatch. Only a fresh observation may change recovery state.
        if (state.action?.payroll == true || state.action?.employee == true) {
            fields["observed_at"] = StrictJsonNumber(reply.observed.toString(), true)
        }
        if (fields != proof.properties) {
            val updated = Json(fields)
            store.replace(proof, updated)
            pending = updated
        }
        show(reply, initialConfirmation)
    }

    private fun show(reply: Reply, initialConfirmation: Boolean = false) {
        val supported = if (state.action?.returning == true && initialConfirmation) setOf("posted")
        else if (state.action?.returning == true) setOf("posted", "void")
        else if (state.action?.opening == true || state.action?.payroll == true) setOf("posted", "reversed")
        else if (state.action?.posting == true) setOf("posted", "void")
        else if (state.action?.movement == true) setOf("posted")
        else if (reply.lifecycle == "removed" && state.action in setOf(RecordAction.Sale, RecordAction.EditSale, RecordAction.PurchaseDraft)) setOf("removed")
        else if (state.action == RecordAction.Convert) setOf("draft", "changed", "posted", "cancelled")
        else if (state.action?.quoteStatus == true) setOf("draft", "sent", "accepted", "rejected", "expired", "converted", "changed")
        else if (state.action?.purchase == true) setOf("draft", "posted", "changed", "cancelled")
        else if (state.action?.draft == true)
            setOf("draft", "changed", "converted", "posted", "cancelled", "expired", "accepted", "rejected", "sent")
        else setOf("active", "changed", "inactive")
        val lifecycle = reply.lifecycle?.takeIf { it in supported }
        val next = when (state.action) {
            RecordAction.Sale, RecordAction.EditSale -> RecordAction.CreditSale.takeIf { postingEnabled && draftsEnabled }
            RecordAction.PurchaseDraft, RecordAction.EditPurchase -> RecordAction.ReceivePurchase.takeIf { receivingEnabled && amendmentsEnabled }
            else -> null
        }
        val candidate = next?.takeIf {
            postingScope != null && lifecycle == "draft" && pending?.optional("terminal") == "saved" && pending?.optional("invoice_digest") != null &&
                reply.card.obj("record")["number"] === StrictJsonNull && it.canPostDraft(recordPermissions)
        }
        state = RecordState(action = state.action, card = reply.card, lifecycle = lifecycle, postCandidate = candidate,
            canOpenDraft = (if (state.action?.purchase == true) amendmentsEnabled && amendments != null
                else draftsEnabled && drafts != null) && pending?.optional("terminal") == "saved" &&
                DraftOrigin.actionFor(reply.card, lifecycle) != null)
    }

    private fun retireProof(proof: Json) = AssistantRecovery.serialized {
        val action = checkNotNull(state.action)
        // Posting replaces an edit in its own slot. Use the nested saved edit
        // only after a verified terminal posting, never on cancellation.
        val edit = when {
            action.editingDraft -> proof
            action.posting && proof.optional("terminal") == "saved" && store !== records -> {
                val source = if (action == RecordAction.CreditSale) RecordAction.EditSale else RecordAction.EditPurchase
                (proof["draft_proof"] as? Json)?.takeIf {
                    it.optional("action") == source.key && it.optional("terminal") == "saved" &&
                        it.optional("company_id") == api.company
                }
            }
            else -> null
        }
        if (edit != null) {
            check(store.read() == proof)
            // Keep any other receipt, including a legacy parent without an exact binding.
            val expected = edit.optional("edit_parent_digest")
            val original = if (expected != null) records.read() else null
            if (original != null && original.optional("terminal") == "saved" &&
                original.str("company_id") == api.company && original[RecordAction.from(edit.str("action")).documentType.version] != null &&
                Canonical.computeDigest(original).value == expected) {
                records.replace(original, null)
            }
        }
        store.replace(proof, null)
    }

    fun finish() {
        check(state.canFinish)
        pending?.let { retireProof(it) }
        clear()
    }
}


private fun Json.latestObservation(): Long {
    val sent = require("dispatched").asLong()
    return this["observed_at"]?.asLong()?.also { require(it >= sent) } ?: sent
}

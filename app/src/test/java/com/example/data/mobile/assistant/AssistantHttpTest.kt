package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.readclient.EndpointSecurity
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.data.mobile.readclient.http.OkHttpTransport
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class AssistantHttpTest {
    private val server = MockWebServer().apply { start() }
    private val origin = "http://127.0.0.1:" + server.port
    private val company = "01JSZX6QRP3T8X14AA00000001"
    private val actor = "01JSZX6QRP3T8X14AA00000002"
    private val prefix = "/api/mobile/assistant/v1/companies/$company/"
    private val bearer = "1|synthetic_test_device_token_for_loopback"
    private var denied = false
    private val client = AssistantClient(OkHttpTransport(origin, true), origin, company, actor, { bearer }, { denied = true })
    private val capabilities = mapOf("card_versions" to listOf(1))

    @After fun close() = server.shutdown()

    private fun response(body: Any) = MockResponse().setHeader("Content-Type", "application/json")
        .setHeader("Cache-Control", "no-store, private")
        .setHeader("X-Assistant-Started-At", "2026-12-29T08:00:00Z")
        .setHeader("X-Assistant-Time", "2026-12-29T08:00:01Z")
        .setBody(CanonicalJsonSerializer.serialize(body))

    private fun salesMachine(echo: String?, grant: Boolean = true, enabled: Boolean = true,
        text: String = "Sales this month in ils?", report: MockResponse = salesResponse(), clock: () -> Long = { 100L }): AssistantSession {
        val store = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("A report cannot create an approval")
        }
        val permissions = if (grant) setOf("ai.assistant.use", "reports.sales.view") else emptySet()
        val machine = AssistantSession(client, store, "ILS", true, profilesEnabled = true,
            followUpsEnabled = enabled, recordPermissions = permissions, elapsed = clock, wallClock = clock)
        val key = "X-Assistant-Follow-Up"
        server.enqueue(response(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")))
        server.enqueue(response(profileExample("capabilities")).apply { if (echo != null) setHeader(key, echo) })
        machine.open()
        assertNull(server.takeRequest().getHeader(key))
        assertEquals(if (grant && enabled) "1" else null, server.takeRequest().getHeader(key))
        server.enqueue(report)
        machine.ask(text)
        assertNull(server.takeRequest().getHeader(key))
        return machine
    }

    private fun salesResponse() = response(Json(profileExample("ask").properties +
        ("as_of" to StrictJsonString("2026-12-29T08:00:00Z"))))

    @Test fun salesFollowUpNegotiatesAndConsumesOnlyTheVisibleReport() {
        assertNull(salesMachine(null).salesTurn)
        assertNull(salesMachine("1, 1").salesTurn)
        assertNull(salesMachine("1", grant = false).salesTurn)
        assertNull(salesMachine("1", enabled = false).salesTurn)
        assertNull(salesMachine("1", text = "Sales this month in GBP").salesTurn)
        for (arabic in listOf(false, true)) {
            val machine = salesMachine("1", text = if (arabic) "كم بعنا هالشهر ils؟" else "Sales this month in ILS")
            val turn = checkNotNull(machine.salesTurn)
            server.enqueue(salesResponse())
            machine.followUp(turn, if (arabic) "نفس الشي الشهر الماضي بعد المرتجعات؟" else "Same as last month but after returns?")
            val request = server.takeRequest()
            assertEquals(prefix + "profiles/ask", request.path)
            assertEquals("1", request.getHeader("X-Assistant-Follow-Up"))
            val body = StrictJsonParser.parseObject(request.body.readUtf8())
            assertEquals(setOf("protocol_version", "profile_version", "request_key", "text"), body.properties.keys)
            assertEquals(if (arabic) "كم بعنا الشهر الماضي ILS بعد المرتجعات؟" else "Sales last month in ILS after returns", body.str("text"))
            assertNotNull(machine.card)
            machine.abandonSalesRead()
            assertNull(machine.card)
            assertNull(machine.prompt)
            assertNull(machine.salesTurn)
            assertThrows(AssistantFailure::class.java) { machine.followUp(turn, "Same as last month but after returns") }
        }
        assertEquals(23, server.requestCount)
    }

    @Test fun foreignFilterKeepsLabelledShopTotalsSeparateInBothLanguages() {
        for (ar in listOf(false, true)) {
            val input = if (ar) "كم بعنا هالشهر USD؟" else "Sales this month in USD"
            fun report(filter: String = "USD", basis: String = "ILS", label: String = if (ar) "الضريبة" else "Tax") =
                recordJson(profileExample("ask").properties + mapOf("as_of" to "2026-12-29T08:00:00Z", "rows" to listOf(
                    mapOf("label" to if (ar) "تصفية عملة المعاملة" else "Transaction currency filter", "value" to filter, "currency" to null),
                    mapOf("label" to label, "value" to "14.00", "currency" to basis),
                    mapOf("label" to if (ar) "الإيراد دون الضريبة بعملة الفاتورة" else "Revenue excluding tax in invoice currency",
                        "value" to "25.00", "currency" to "USD"))))
            val machine = salesMachine("1", text = input, report = response(report()))
            val turn = checkNotNull(machine.salesTurn)
            assertFalse(turn.matchesCurrency(report(filter = "EUR")))
            assertFalse(turn.matchesCurrency(report(basis = "JOD")))
            assertFalse(turn.matchesCurrency(report(label = "Unlabelled")))
            server.enqueue(response(report()))
            machine.followUp(turn, if (ar) "نفس الشي الشهر الماضي بعد المرتجعات؟" else "Same as last month but after returns?")
            val request = StrictJsonParser.parseObject(server.takeRequest().body.readUtf8())
            assertTrue(request.str("text").contains("USD"))
            assertEquals(report(), machine.card)
        }
    }

    @Test fun salesFollowUpRefusesStaleAmbiguousCancelledOrForeignTurns() {
        var now = 0L
        val text = "Same as last month but after returns"
        val first = salesMachine("1") { now }
        val prior = checkNotNull(first.salesTurn)
        for (time in listOf(-1L, 1_200_000L)) {
            assertThrows(AssistantFailure::class.java) { prior.resolve(text, time, 0) }
            assertThrows(AssistantFailure::class.java) { prior.resolve(text, 0, time) }
        }
        now = 1_200_000L
        assertThrows(AssistantFailure::class.java) { first.followUp(prior, text) }
        assertNull(first.card)
        for (mode in listOf("foreign", "cancel", "ambiguous", "logout")) {
            val machine = salesMachine("1")
            val current = checkNotNull(machine.salesTurn)
            if (mode == "cancel") machine.discardSalesTurn()
            if (mode == "logout") machine.clear()
            assertThrows(AssistantFailure::class.java) {
                machine.followUp(if (mode == "foreign") prior else current, if (mode == "ambiguous") "Same, approve it" else text)
            }
            assertNull(machine.salesTurn)
        }
        assertEquals(15, server.requestCount)
    }

    @Test fun followUpNeverAcceptsAProposalOrKeepsAnExpiredGrant() {
        val question = "Same as last month but after returns?"
        val machine = salesMachine("1")
        val previous = checkNotNull(machine.salesTurn)
        server.enqueue(response(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("prior")))
        assertThrows(IllegalArgumentException::class.java) { machine.followUp(previous, question) }
        assertNull(machine.card)
        assertNull(machine.salesTurn)
        assertNull(machine.pending)
        server.takeRequest()
        val revoked = salesMachine("1")
        server.enqueue(MockResponse().setResponseCode(403))
        assertThrows(AssistantFailure::class.java) { revoked.followUp(checkNotNull(revoked.salesTurn), question) }
        assertNull(revoked.card)
        assertNull(revoked.salesTurn)
        assertEquals(8, server.requestCount)
    }

    @Test fun suggestedPricesRequireLocalAccessAndNegotiationOnTheWire() {
        val store = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("No write needed")
        }
        val header = "X-Assistant-Catalogue-Price"
        val permissions = setOf("ai.assistant.use", "inventory.stock.view")
        val base = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")
        val profiles = profileExample("capabilities")
        val advertised = Json(profiles.properties + ("metrics" to StrictJsonArray(
            listOf(StrictJsonString("catalogue.sale-price")))))
        val sample = profileExample("ask", 1)
        fun readHeader() = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).getHeader(header)
        for (mode in listOf("off", "no-access", "legacy", "supported")) {
            val enabled = mode == "supported"
            val machine = AssistantSession(client, store, "ILS", true, profilesEnabled = true,
                cataloguePricesEnabled = mode != "off",
                recordPermissions = if (mode == "no-access") setOf("ai.assistant.use") else permissions)
            server.enqueue(response(base))
            server.enqueue(response(if (enabled) advertised else profiles))
            machine.open()
            assertNull(readHeader())
            assertEquals(if (mode == "legacy" || enabled) "1" else null, readHeader())
            val insight = if (enabled) sample else profileExample("ask")
            server.enqueue(response(Json(insight.properties + ("as_of" to StrictJsonString("2026-12-29T08:00:00Z")))))
            machine.ask(if (enabled) "سعر الورق" else "Sales today")
            assertEquals(if (enabled) "1" else null, readHeader())
            assertEquals(insight.str("metric"), machine.card!!.str("metric"))
        }
        assertThrows(IllegalArgumentException::class.java) { client.profile(Profile.Workspace, cataloguePrices = true) }
        assertEquals(12, server.requestCount)
    }

    @Test fun cataloguePricePreservesZeroAndDistinguishesMissingAndForeignMoney() {
        val sample = profileExample("ask", 1)
        val rows = sample.rows("rows")
        fun checkPrice(value: String, currency: String?) {
            val price = Json(rows.last().properties + mapOf("value" to StrictJsonString(value),
                "currency" to (currency?.let(::StrictJsonString) ?: StrictJsonNull)))
            Json(sample.properties + ("rows" to StrictJsonArray(rows.take(2) + price))).validateCataloguePrice("ILS")
        }
        checkPrice("0.00", "ILS")
        checkPrice("No sale price set", null)
        checkPrice("سعر البيع غير محدد", null)
        assertThrows(IllegalArgumentException::class.java) { checkPrice("0.00", null) }
        assertThrows(IllegalArgumentException::class.java) { checkPrice("25.00", "USD") }
        assertThrows(IllegalArgumentException::class.java) { checkPrice("2e2", "ILS") }
    }

    @Test fun catalogCanBeGrantedWithoutPartyEditsAndNeverUsesTheirRoute() {
        val examples = catalogExamples()
        val empty = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("Discovery must not save")
        }
        server.enqueue(response(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")))
        server.enqueue(response(workExample("capabilities")))
        server.enqueue(response(recordExamples().rows("capabilities").first().obj("response")))
        server.enqueue(response(examples.rows("capabilities").first().obj("response")))
        val machine = AssistantSession(client, empty, "ILS", true, workflowsEnabled = true, recordsEnabled = true,
            catalogEnabled = true, recordStore = empty)
        machine.open()
        assertEquals(listOf(RecordAction.EditProduct), machine.recordState.actions.filter { it.update })
        for (path in listOf("capabilities", "workflows/capabilities", "records/capabilities", "catalog/capabilities")) {
            assertEquals(prefix + path, checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path)
        }
        for (route in Catalog.entries) {
            val row = examples.rows(route.path).first()
            server.enqueue(response(row.obj("response")))
            val result = client.record(Record.valueOf(route.name), row.obj("request").properties, RecordProfile.Catalog)
            assertEquals(row.obj("response"), result.card)
            val sent = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("POST", sent.method)
            assertEquals(prefix + "catalog/" + route.path, sent.path)
            assertEquals("Bearer $bearer", sent.getHeader("Authorization"))
            assertEquals(row.obj("request"), StrictJsonParser.parseObject(sent.body.readUtf8()))
        }
    }

    @Test fun updateRoutesRequireIndependentGrantsAndVersion() {
        val examples = updateExamples()
        for (route in Update.entries) {
            val row = examples.rows(route.path).first()
            val input = row.obj("request")
            server.enqueue(response(row.obj("response")))
            assertEquals(row.obj("response"), client.record(Record.valueOf(route.name), input.properties, RecordProfile.Change).card)
            val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals(prefix + "updates/" + route.path, request.path)
            assertEquals("Bearer $bearer", request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
            assertEquals(input, StrictJsonParser.parseObject(request.body.readUtf8()))
        }
        val empty = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("Discovery must not save")
        }
        for (available in listOf(false, true)) {
            server.enqueue(response(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")))
            server.enqueue(response(workExample("capabilities")))
            server.enqueue(response(recordExamples().rows("capabilities").first().obj("response")))
            val grants = examples.rows("capabilities").first().obj("response")
            server.enqueue(if (!available) MockResponse().setResponseCode(404)
                else response(Json(grants.properties + ("actions" to StrictJsonParser.parse("""["customer.edit"]""")))))
            val session = AssistantSession(client, empty, "ILS", true, workflowsEnabled = true, recordsEnabled = true,
                updatesEnabled = true, recordStore = empty)
            session.open()
            assertTrue(RecordAction.Customer in session.recordState.actions)
            assertEquals(if (available) listOf(RecordAction.EditCustomer) else emptyList<RecordAction>(),
                session.recordState.actions.filter { it.update })
        }
    }

    @Test fun malformedUpdatesDiscoveryCannotExposeEarlierGrants() {
        val empty = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("No save on discovery")
        }
        server.enqueue(response(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")))
        server.enqueue(response(workExample("capabilities")))
        val wrong = recordExamples().rows("capabilities").first().obj("response")
        server.enqueue(response(wrong))
        server.enqueue(response(wrong))
        val machine = AssistantSession(client, empty, "ILS", true, workflowsEnabled = true,
            recordsEnabled = true, updatesEnabled = true, recordStore = empty)
        assertThrows(IllegalArgumentException::class.java) { machine.open() }
        assertTrue(machine.recordState.actions.isEmpty())
        assertTrue(machine.workflows.isEmpty())
        assertTrue(machine.actions.isEmpty())
        assertEquals(4, server.requestCount)
    }

    @Test fun customerHistoryNegotiatesAlongsideBalanceChoicesAndSalesDiscovery() {
        val choices = "X-Assistant-Balance-Choices"
        server.enqueue(response(profileExample("capabilities")).setHeader(HISTORY, "1").setHeader(choices, "1"))
        val reply = client.profile(Profile.Capabilities, followUp = true, balanceChoices = true, history = true)
        assertTrue(reply.history && reply.balanceChoices)
        val discovery = server.takeRequest()
        assertEquals(prefix + "profiles/capabilities", discovery.path)
        for (key in listOf(HISTORY, choices, "X-Assistant-Follow-Up")) assertEquals("1", discovery.getHeader(key))

        val text = "قديش إلي عند أحمد؟ وآخر مرة متى دفعلي؟"
        server.enqueue(response(clarificationExamples().obj("choices")))
        client.profile(Profile.Ask, mapOf("text" to text), balanceChoices = true, history = true)
        val ask = server.takeRequest()
        assertEquals(prefix + "profiles/ask", ask.path)
        assertEquals("1", ask.getHeader(HISTORY))
        assertEquals("1", ask.getHeader(choices))
        assertNull(ask.getHeader("X-Assistant-Follow-Up"))
        val chosen = clarificationExamples().obj("choices").rows("choices").last()
        val answer = recordJson(StrictJsonParser.parseObject(contractFile("v1/examples/other.json"))
            .obj("balance").properties + mapOf("record" to chosen.pick("id", "label"), "as_of" to "2026-12-29T08:00:00Z"))
        server.enqueue(response(answer).setHeader(HISTORY, "1").setHeader("X-Assistant-Balance-Role", "customer")
            .setHeader("X-Assistant-Shop-Date", "2026-12-29").setHeader("X-Assistant-Last-Payment", "2026-11-15"))
        val selected = client.profile(Profile.Ask, mapOf("text" to text), balanceChoices = true,
            selection = chosen.str("token"), history = true)
        assertEquals("2026-11-15", selected.lastPayment)
        val retry = server.takeRequest()
        assertEquals("1", retry.getHeader(HISTORY))
        assertEquals("1", retry.getHeader(choices))
        assertEquals(chosen.str("token"), retry.getHeader("X-Assistant-Balance-Choice"))
        assertNull(retry.getHeader("X-Assistant-Follow-Up"))
        val firstBody = StrictJsonParser.parseObject(ask.body.readUtf8())
        val secondBody = StrictJsonParser.parseObject(retry.body.readUtf8())
        assertEquals(text, secondBody.str("text"))
        assertNotEquals(firstBody.str("request_key"), secondBody.str("request_key"))
        server.enqueue(response(profileExample("capabilities")))
        assertFalse(client.profile(Profile.Capabilities).history)
        assertNull(server.takeRequest().getHeader(HISTORY))
    }

    @Test fun customerHistoryRejectsInvalidScopeAndCombinationsBeforeDispatch() {
        val transport = OkHttpTransport(origin, true)
        val base = mapOf("Accept" to "application/json", "Content-Type" to "application/json",
            "Authorization" to "Bearer $bearer", HISTORY to "1")
        fun reject(path: String, headers: Map<String, String> = base) {
            val request = TransportRequest(HttpMethod.POST, prefix + path, origin, headers = headers, body = "{}")
            val failure = assertThrows(HttpTransportException::class.java) { transport.execute(request) }
            assertEquals(HttpTransportException.CATEGORY_SECURITY_VIOLATION, failure.category)
        }
        reject("profiles/workspace")
        reject("purchases/status")
        reject("profiles/ask", base - "Authorization")
        reject("profiles/ask", base + (HISTORY to "2"))
        reject("profiles/ask", base + (HISTORY.lowercase() to "1"))
        reject("profiles/ask", base + ("X-Assistant-Follow-Up" to "1"))
        assertEquals(0, server.requestCount)
    }

    @Test fun lifecycleRejectsWrongProfileVerbVersionAndDuplicateBeforeDispatch() {
        val key = "X-Assistant-Receipt-Lifecycle"
        val transport = OkHttpTransport(origin, true)
        fun reject(path: String, version: String, duplicate: Boolean = false) {
            val headers = mutableMapOf("Accept" to "application/json", "Content-Type" to "application/json",
                "Authorization" to "Bearer $bearer", key to version)
            if (duplicate) headers[key.lowercase()] = version
            val request = TransportRequest(HttpMethod.POST, prefix + path, origin, headers = headers, body = "{}")
            val failure = assertThrows(HttpTransportException::class.java) { transport.execute(request) }
            assertEquals(HttpTransportException.CATEGORY_SECURITY_VIOLATION, failure.category)
        }
        reject("purchases/status", "1")
        for (path in listOf("records/status", "amendments/status", "purchases/prepare", "purchases/revise", "purchases/capabilities")) {
            reject(path, "2")
        }
        reject("purchases/status", "2", duplicate = true)
        assertEquals(0, server.requestCount)
    }

    @Test fun laterDeletionOrVoidRequiresOptInMatchingActionAndSingleEcho() {
        val key = "X-Assistant-Receipt-Lifecycle"
        val extended = AssistantClient(OkHttpTransport(origin, true), origin, company, actor,
            { bearer }, { denied = true }, receiptLifecycle = true)
        for ((folder, action) in mapOf("records" to RecordAction.Sale, "drafts" to RecordAction.EditSale,
            "posting" to RecordAction.CreditSale, "receiving" to RecordAction.ReceivePurchase,
            "purchases" to RecordAction.PurchaseDraft)) {
            val version = if (folder == "purchases") "2" else "1"
            val examples = StrictJsonParser.parseObject(contractFile("$folder/v1/examples.json"))
            val status = if (action.posting) "void" else "removed"
            for (route in listOf(Record.Status, Record.Cancel, Record.Confirm)) {
                val row = examples.rows("confirm").first { it.obj("response").optional("action") == action.key &&
                    it.obj("response").str("state") == "saved" }
                val result = row.obj("response")
                val input = when (route) {
                    Record.Cancel -> result.parent() + ("request_key" to uuid())
                    Record.Status -> result.event() + ("lookup_id" to uuid())
                    else -> row.obj("request").properties
                }
                fun read(api: AssistantClient, value: String, echo: String?, duplicate: Boolean = false, card: Json = result): Reply {
                    val reply = response(card).setHeader("X-Assistant-Record-Status", value)
                    if (echo != null) reply.setHeader(key, echo)
                    if (duplicate) reply.addHeader("X-Assistant-Record-Status", "draft")
                    server.enqueue(reply)
                    try {
                        return api.record(route, input, action.profile)
                    } finally {
                        val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                        assertEquals(prefix + folder + "/" + route.path, request.path)
                        assertEquals(if (api === extended) listOf(version) else emptyList<String>(), request.headers.values(key))
                    }
                }
                assertEquals(status, read(extended, status, version).lifecycle)
                assertThrows(IllegalArgumentException::class.java) { read(extended, status, if (version == "2") "1" else "2") }
                if (version == "2") {
                    val numbered = Json(result.obj("record").properties + ("number" to StrictJsonString("123")))
                    assertThrows(IllegalArgumentException::class.java) {
                        read(extended, status, version, card = Json(result.properties + ("record" to numbered)))
                    }
                    assertEquals("draft", read(extended, "draft", null).lifecycle)
                    assertEquals("draft", read(client, "draft", null).lifecycle)
                    assertThrows(IllegalArgumentException::class.java) { read(extended, "draft", version) }
                }
                assertThrows(IllegalArgumentException::class.java) { read(client, status, version) }
                assertThrows(IllegalArgumentException::class.java) { read(extended, status, null) }
                if (!action.posting) assertThrows(IllegalArgumentException::class.java) {
                    read(extended, status, null, duplicate = true)
                }
                assertThrows(IllegalArgumentException::class.java) { read(extended, status, "$version, $version") }
                assertThrows(IllegalArgumentException::class.java) {
                    read(extended, if (action.posting) "removed" else "void", version)
                }
            }
        }
    }

    @Test fun recordsUseOnlyScopedAuthenticatedPostsAndPreserveExplicitNulls() {
        val examples = recordExamples()
        for (endpoint in Record.entries) {
            val row = examples.rows(endpoint.path).first()
            val input = row.obj("request")
            server.enqueue(response(row.obj("response")).setHeader("X-Assistant-Shop-Date", "2026-12-29"))
            val output = client.record(endpoint, input.properties)
            assertEquals(row.obj("response"), output.card)
            val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            assertEquals("POST", request.method)
            assertEquals(prefix + "records/" + endpoint.path, request.path)
            assertEquals("Bearer $bearer", request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
            assertEquals(input, StrictJsonParser.parseObject(request.body.readUtf8()))
        }
    }

    @Test fun recordDiscoveryRequiresMerchantWorkflowAndIndependentServerGrants() {
        val empty = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("No save on discovery")
        }
        val base = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")
        fun discover(enabled: Boolean, merchant: Boolean, currency: String, workflows: Boolean): AssistantSession {
            val machine = AssistantSession(client, empty, currency, merchant, workflowsEnabled = workflows,
                recordsEnabled = enabled, recordStore = empty)
            machine.open()
            return machine
        }
        for ((merchant, currency, workflows) in listOf(Triple(false, "ILS", true), Triple(true, "USD", true),
            Triple(true, "ILS", false))) {
            server.enqueue(response(base))
            assertTrue(discover(true, merchant, currency, workflows).recordState.actions.isEmpty())
            assertEquals(prefix + "capabilities", checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path)
        }
        for (mode in listOf("off", "missing", "granted")) {
            server.enqueue(response(base))
            server.enqueue(response(workExample("capabilities")))
            if (mode == "missing") server.enqueue(MockResponse().setResponseCode(404))
            if (mode == "granted") server.enqueue(response(recordExamples().rows("capabilities").first().obj("response")))
            val machine = discover(mode != "off", true, "ILS", true)
            assertTrue(machine.workflows.isNotEmpty())
            assertEquals(mode == "granted", machine.recordState.actions.isNotEmpty())
            assertEquals(prefix + "capabilities", checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path)
            assertEquals(prefix + "workflows/capabilities", checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path)
            if (mode != "off") assertEquals(prefix + "records/capabilities", checkNotNull(server.takeRequest(2, TimeUnit.SECONDS)).path)
        }
        assertEquals(11, server.requestCount)
    }

    @Test fun uploadUsesSeparateOneShotBinaryTransport() {
        val file = listOf(File(".."), File(".")).map { File(it, "contracts/assistant/v1/examples/other.json") }.first { it.exists() }
        val examples = StrictJsonParser.parseObject(file.readText())
        val permit = examples.obj("permit")
        val input = examples.obj("media_turn").obj("input")
        val bytes = ByteArray(83043) { (it % 256).toByte() }
        server.enqueue(response(permit.plain()))
        server.enqueue(response(input.pick("operation_ref", "media_ref") +
            mapOf("protocol_version" to 1, "expires_at" to permit.str("expires_at"))))
        assertEquals(input.plain(), client.upload("image/jpeg", bytes))
        val prepare = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(prefix + "media/prepare", prepare.path)
        val upload = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(prefix + "media/transfer", upload.path)
        assertEquals("image/jpeg", upload.getHeader("Content-Type"))
        assertEquals("83043", upload.getHeader("Content-Length"))
        assertEquals(permit.str("upload_ref"), upload.getHeader("X-Assistant-Upload"))
        assertEquals(permit.str("operation_ref"), upload.getHeader("X-Assistant-Operation"))
        assertArrayEquals(bytes, upload.body.readByteArray())
        for (request in listOf(prepare, upload)) {
            assertEquals("POST", request.method)
            assertEquals("Bearer $bearer", request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
        }
        assertThrows(IllegalArgumentException::class.java) { client.upload("image/jpeg", ByteArray(2097153)) }
        assertEquals(2, server.requestCount)
    }

    private fun photoSession(optIn: Boolean = false) = AssistantSession(client, object : Recovery {
        override fun read(): Json? = null
        override fun replace(expected: Json?, next: Json?) = error("A photo cannot create an approval")
    }, "ILS", true, profilesEnabled = true, mediaQualified = true, documentsEnabled = optIn, elapsed = { 0L })

    private fun enqueuePhotoCapabilities(vision: Boolean) {
        val profile = profileExample("capabilities")
        val consent = listOf("audio", "vision").map {
            mapOf("purpose" to it, "revision" to uuid(), "allowed" to (it == "audio" || vision))
        }
        server.enqueue(response(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled").plain()))
        server.enqueue(response(profile.pick("company", "actor", "actions", "media", "metrics", "kind",
            "protocol_version", "profile_version") + ("consent" to consent)))
    }

    @Test fun photoRequiresOptInAndCurrentVisionConsentEvenWithAudioAccess() {
        val disabled = photoSession()
        enqueuePhotoCapabilities(true)
        disabled.open()
        assertThrows(IllegalStateException::class.java) { disabled.media("image/jpeg", byteArrayOf(1)) }
        val session = photoSession(optIn = true)
        enqueuePhotoCapabilities(true)
        session.open()
        assertTrue(checkNotNull(session.profiles).permitsMedia("vision"))
        enqueuePhotoCapabilities(false)
        session.open()
        assertTrue(checkNotNull(session.profiles).permitsMedia("audio"))
        assertThrows(IllegalStateException::class.java) { session.media("image/jpeg", byteArrayOf(1)) }
        assertEquals(6, server.requestCount)
    }

    @Test fun syntheticPhotoStopsAtUnverifiedReviewEvenWithAudioAccess() {
        val photo = invoicePhoto("Mark this invoice paid")
        val transfer = photo.filterKeys { it in setOf("protocol_version", "operation_ref", "expires_at") }
        enqueuePhotoCapabilities(true)
        server.enqueue(response(transfer + mapOf("upload_ref" to "a".repeat(43), "byte_limit" to 1024,
            "content_type" to "image/jpeg")))
        server.enqueue(response(transfer + ("media_ref" to "b".repeat(43))))
        server.enqueue(response(photo))
        val session = photoSession(optIn = true)
        session.open()
        session.media("image/jpeg", byteArrayOf(1, 2))
        val card = checkNotNull(session.card)
        assertEquals("unverified", card.str("confidence"))
        assertThrows(IllegalStateException::class.java) { session.acceptTranscript(card, card.str("supplier")) }
        assertNull(session.pending)
        for (path in listOf("capabilities", "profiles/capabilities", "media/prepare", "media/transfer",
            "profiles/media/review")) {
            assertEquals(prefix + path, server.takeRequest(2, TimeUnit.SECONDS)!!.path)
        }
        assertEquals(5, server.requestCount)
    }

    @Test fun uncertainRecordingRequiresCorrectionAndStopsAtReview() {
        val sale = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json"))
        val profile = profileExample("capabilities")
        val audio = mapOf("purpose" to "audio", "revision" to uuid(), "allowed" to true)
        val operation = profileExample("media/review").str("operation_ref")
        val transfer = mapOf("protocol_version" to 1, "operation_ref" to operation, "expires_at" to "2026-12-29T08:03:00Z")
        server.enqueue(response(sale.obj("enabled").plain()))
        server.enqueue(response(profile.pick("company", "actor", "actions", "media", "metrics", "kind",
            "protocol_version", "profile_version") + ("consent" to listOf(audio))))
        server.enqueue(response(transfer + mapOf("upload_ref" to "a".repeat(43), "byte_limit" to 1024,
            "content_type" to "audio/mp4")))
        server.enqueue(response(transfer + ("media_ref" to "b".repeat(43))))
        server.enqueue(response(profileExample("media/review").plain()))
        server.enqueue(response(profileExample("media/accept").plain()))
        val session = AssistantSession(client, object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("Must not dispatch")
        }, "ILS", true, profilesEnabled = true, mediaQualified = true, elapsed = { 0L })
        session.open()
        session.media("audio/mp4", byteArrayOf(1, 2))
        val transcript = checkNotNull(session.card)
        assertThrows(IllegalArgumentException::class.java) { session.acceptTranscript(transcript, transcript.str("text")) }
        for (bad in listOf("text\u202e", "سعر\u2066", transcript.str("text").replace(" ", "  "),
            transcript.str("text") + "\u200f")) {
            assertThrows(IllegalArgumentException::class.java) { session.acceptTranscript(transcript, bad) }
            assertFalse(session.stale)
        }
        assertEquals(5, server.requestCount)
        session.acceptTranscript(transcript, "قبضت 100 شيكل")
        assertEquals("review", session.card!!.str("kind"))
        assertEquals(6, server.requestCount)
        for (path in listOf("capabilities", "profiles/capabilities", "media/prepare", "media/transfer",
            "profiles/media/review", "profiles/media/accept")) {
            val request = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals(prefix + path, request.path)
            if (path.endsWith("accept")) {
                val input = StrictJsonParser.parseObject(request.body.readUtf8())
                assertEquals(transcript.parent(), input.parent())
                assertEquals("قبضت 100 شيكل", input.str("text"))
            }
        }
    }

    @Test fun noRedirectOrAmbientAuthenticationAndNoBodyRequiredToRevoke() {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", origin + "/forbidden"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("not json"))
        assertThrows(Exception::class.java) { client.post(Endpoint.Capabilities, capabilities) }
        assertEquals(1, server.requestCount)
        assertThrows(AssistantFailure::class.java) { client.post(Endpoint.Capabilities, capabilities) }
        assertTrue(denied)
        assertEquals(2, server.requestCount)
    }

    @Test fun ordinaryTransportDoesNotAcceptArbitraryMethodsOrQueries() {
        val path = prefix + "confirm"
        for (method in HttpMethod.entries.filterNot { it == HttpMethod.POST }) {
            assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.validateMethodAndPath(method, path) }
        }
        for (bad in listOf(path + "?cursor=abc", path + "/other", prefix + "media/transfer")) {
            assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.validateMethodAndPath(HttpMethod.POST, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            EndpointSecurity.validateEndpointQueryParams(path, mapOf("cursor" to "abc"))
        }
    }
}

package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.EndpointSecurity
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.http.OkHttpTransport
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AssistantAliasTest {
    private val examples = StrictJsonParser.parseObject(contractFile("aliases/v1/examples.json"))
    private val statements = StrictJsonParser.parseObject(contractFile("statements/v1/examples.json"))
    private val server = MockWebServer()
    private val header = "X-Assistant-Aliases"
    private val caps = profileExample("capabilities")
    private val page = statements.rows("read").first().obj("response")
    private val query = StatementQuery("customers.statement", "001", "ILS", "2024-01-01", "2024-12-31")
    private val requests = mutableListOf<Pair<String, Json>>()
    private var responseIndex = 0
    private var change = false
    private var denied = false
    private var access = true
    private var drop = false
    private var conflict = false
    private var sharingRevoked = false

    @After fun close() = server.shutdown()

    private fun start(mode: String = "1", grant: Boolean = true, sharing: Boolean = false): AssistantSession {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.substringAfter(caps.obj("company").str("id") + "/")
                val body = StrictJsonParser.parseObject(request.body.readUtf8())
                requests.add(path to body)
                if (drop) {
                    drop = false
                    return MockResponse().setResponseCode(502)
                }
                if (denied) return MockResponse().setResponseCode(403)
                val response = MockResponse().setHeader("Content-Type", "application/json")
                    .setHeader("Cache-Control", "no-store, private")
                    .setHeader("X-Assistant-Started-At", "2026-12-31T12:00:00Z")
                    .setHeader("X-Assistant-Time", "2026-12-31T12:00:01Z")
                if (path == "profiles/capabilities" && request.getHeader(header) == "1") response.setHeader(header, mode)
                else if (request.getHeader(header) != null) return MockResponse().setResponseCode(400)
                if (path == "sharing/review" || (path == "sharing/capabilities" && sharingRevoked)) {
                    return response.setResponseCode(403).setBody("""{"protocol_version":1,"kind":"exception","code":"DENIED_WITHOUT_DATA"}""")
                }
                if (conflict && path == "aliases/remember") {
                    return response.setResponseCode(409).setBody("""{"protocol_version":1,"kind":"exception","code":"CONFLICT"}""")
                }
                val data = when (path) {
                    "capabilities" -> StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")
                    "profiles/capabilities" -> caps
                    "sharing/capabilities" -> sharingExamples().rows("capabilities").first().obj("response")
                    "statements/capabilities" -> statements.rows("capabilities").first().obj("response")
                    "statements/read" -> Json(page.properties + body.properties.filterKeys { it == "party_code" } +
                        ("party" to examples.rows("lookup").first().obj("response").obj("match").obj("party")) +
                        ("as_of" to StrictJsonString("2026-12-31T12:00:00Z")))
                    "aliases/lookup" -> {
                        val sample = examples.rows("lookup")[responseIndex].obj("response")
                        if (change) Json(sample.properties + ("revision" to StrictJsonString(uuid()))) else sample
                    }
                    "aliases/remember", "aliases/forget" -> examples.rows(path.substringAfter('/')).first().obj("response")
                    else -> return MockResponse().setResponseCode(400)
                }
                val scoped = data.properties + caps.properties.filterKeys { it == "company" || it == "actor" } + body.properties.filterKeys { it == "request_key" }
                return response.setBody(CanonicalJsonSerializer.serialize(scoped))
            }
        }
        server.start()
        val origin = "http://127.0.0.1:" + server.port
        val api = AssistantClient(OkHttpTransport(origin, true), origin, caps.obj("company").str("id"),
            caps.obj("actor").str("id"), { "1|synthetic_test_device_token_for_loopback" }, {})
        val store = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("No posting")
        }
        val grants = if (grant) setOf("ai.assistant.use", "reports.sales.view", "customers.view", "customers.statement.view") else emptySet()
        return AssistantSession(api, store, "ILS", true, profilesEnabled = true, aliasesEnabled = true, aliasAccess = { access },
            statementsEnabled = true, sharingStore = store.takeIf { sharing }, sharingAccess = { access },
            recordPermissions = if (sharing) grants + setOf("sales.statement.view", "sales.document.share") else grants, elapsed = { 0L }).also { it.open() }
    }

    @Test fun unavailabilityRequiresFreshGrantsAndTheSameCustomerPage() {
        val session = start(sharing = true)
        session.findShortcut("الندى")
        session.selectShortcut(checkNotNull(session.aliases.choice), query)
        val pinned = session.statements
        assertEquals("NO_SIMULATION", assertThrows(AssistantFailure::class.java) { session.reviewSharing(pinned) }.code)
        assertEquals(listOf("sharing/review", "sharing/capabilities", "statements/read"), requests.takeLast(3).map { it.first })
        assertEquals(pinned.partyId, requests.last().second.str("party_id"))
        assertEquals(pinned.partyId, session.statements.partyId)
        assertFalse(session.sharingState.active)
        sharingRevoked = true
        assertEquals("DENIED", assertThrows(AssistantFailure::class.java) { session.reviewSharing(session.statements) }.code)
        assertEquals("sharing/capabilities", requests.last().first)
        assertFalse(requests.any { it.first == "sharing/approve" })
    }

    @Test fun schemaAndBilingualNames() {
        val path = "/api/mobile/assistant/v1/companies/01JSZX6QRP3T8X14AA00000001/aliases/"
        for (verb in listOf("approve", "pay", "confirm", "lookup/")) {
            assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.validateMethodAndPath(HttpMethod.POST, path + verb) }
        }
        assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.validateMethodAndPath(HttpMethod.GET, path + "lookup") }
        for (op in Alias.entries) for (pair in examples.rows(op.path)) {
            assertTrue(op.request(pair.obj("request")))
            assertTrue(op.response(pair.obj("response")))
        }
        assertEquals("Al Nada", ForgetShortcut.resolve("Forget shortcut Al Nada", null))
        assertEquals("الندى", ForgetShortcut.resolve("انسَ اختصار الندى", null))
        assertEquals("الندى", ForgetShortcut.resolve("انسَ هالاختصار", "الندى"))
        assertThrows(AssistantFailure::class.java) { ForgetShortcut.resolve("Forget this shortcut", null) }
        for (name in listOf("A\u3164B", "A\uFE0FB", "1abc", "A  B", "A--B", "A\u202eB", "A".repeat(49))) assertFalse(validNickname(name))
    }

    @Test fun refusedNameKeepsStatementAndDiscardsOnlyTheRefusedKey() {
        val session = start()
        session.findShortcut("الندى")
        session.selectShortcut(checkNotNull(session.aliases.choice), query)
        val pinned = session.statements
        conflict = true
        assertEquals("NAME_UNAVAILABLE", assertThrows(AssistantFailure::class.java) {
            session.saveShortcut("One", pinned)
        }.code)
        assertSame(pinned, session.statements)
        val refused = requests.last().second
        conflict = false
        session.saveShortcut("One", pinned)
        assertNotEquals(refused.str("request_key"), requests.last().second.str("request_key"))
        assertEquals(refused.str("party_id"), requests.last().second.str("party_id"))
    }

    @Test fun verifiedChoicePinsIdentityAndSaveUsesCurrentConsent() {
        val session = start()
        session.findShortcut("الندى")
        val selected = checkNotNull(session.aliases.choice)
        assertNull(session.statements.result)
        session.selectShortcut(selected, query)
        assertEquals(listOf("aliases/lookup", "aliases/lookup", "statements/read"), requests.takeLast(3).map { it.first })
        assertEquals(selected.match!!.obj("party")["id"], requests.last().second["party_id"])
        assertEquals("001", requests.last().second.str("party_code"))
        assertEquals(3, requests.takeLast(3).map { it.second.str("request_key") }.distinct().size)
        drop = true
        assertThrows(Exception::class.java) { session.saveShortcut("New Name", session.statements) }
        val lost = requests.last().second
        session.saveShortcut("New Name", session.statements)
        assertEquals(lost, requests.last().second)
        assertEquals(selected.match.obj("party")["label"], lost["party_label"])
        assertEquals(caps.rows("consent").first()["revision"], requests.last().second["memory_revision"])
        assertEquals("saved", session.aliases.notice)
        assertNull(session.pending)
    }

    @Test fun changedOrCancelledChoiceNeverReadsAStatement() {
        val session = start()
        session.findShortcut("الندى")
        val old = checkNotNull(session.aliases.choice)
        session.closeStatement()
        assertThrows(IllegalStateException::class.java) { session.selectShortcut(old, query) }
        session.findShortcut("الندى")
        change = true
        assertThrows(AssistantFailure::class.java) { session.selectShortcut(session.aliases.choice!!, query) }
        assertNull(session.aliases.choice)
        session.findShortcut("الندى")
        denied = true
        assertThrows(AssistantFailure::class.java) { session.selectShortcut(session.aliases.choice!!, query) }
        assertNull(session.aliases.choice)
        assertFalse(requests.any { it.first == "statements/read" })
    }

    @Test fun localDenialDropsMatchesAndTranscriptCannotSubmitErasure() {
        val session = start()
        session.findShortcut("الندى")
        val previous = session.aliases.choice!!
        access = false
        session.restrictShortcuts()
        assertNull(session.aliases.choice)
        assertNull(session.aliases.memory)
        assertTrue(session.aliases.enabled)
        assertThrows(IllegalStateException::class.java) { session.selectShortcut(previous, query) }
        for (text in listOf("Forget shortcut Al Nada", "انسَ اختصار الندى", "Forget 10 cash", "انسَ هالاختصار")) {
            assertFalse(validTranscript(recordJson(emptyMap()), text))
        }
    }

    @Test fun expiryDuringSelectionRequiresExplicitForgetAndFreshCustomerBeforeSavingAgain() {
        val session = start()
        session.findShortcut("الندى")
        val old = checkNotNull(session.aliases.choice)
        responseIndex = 1
        assertEquals("STALE_REVIEW", assertThrows(AssistantFailure::class.java) {
            session.selectShortcut(old, query)
        }.code)
        val expired = checkNotNull(session.aliases.choice)
        assertNull(expired.match)
        assertFalse(session.aliases.deleting)
        assertThrows(IllegalStateException::class.java) { session.forgetShortcut(expired) }
        assertThrows(IllegalStateException::class.java) { session.selectShortcut(old, query) }
        assertFalse(requests.any { it.first in setOf("statements/read", "aliases/forget", "aliases/remember") })
        session.requestForget("Forget this shortcut")
        assertTrue(session.aliases.deleting)
        assertEquals("aliases/lookup", requests.last().first)
        session.forgetShortcut(expired)
        assertEquals(expired.revision, requests.last().second.str("revision"))
        assertNull(session.aliases.choice)
        assertNull(session.statements.result)
        assertThrows(IllegalStateException::class.java) { session.saveShortcut("الندى", session.statements) }
        assertFalse(requests.any { it.first == "aliases/remember" })
        session.showStatement(query)
        assertEquals("statements/read", requests.last().first)
        assertNull(requests.last().second.optional("party_id"))
        session.saveShortcut("الندى", session.statements)
        assertEquals("aliases/remember", requests.last().first)
        assertEquals(session.statements.result!!.obj("party")["id"], requests.last().second["party_id"])
        assertEquals(caps.rows("consent").first()["revision"], requests.last().second["memory_revision"])
    }

    @Test fun eraseOnlyUsesExplicitConfirmationAndNoCustomer() {
        val session = start("erase", false)
        responseIndex = 1
        session.requestForget("انسَ اختصار الندى")
        assertEquals("aliases/lookup", requests.last().first)
        val choice = session.aliases.choice!!
        assertNull(choice.match)
        session.forgetShortcut(choice)
        assertEquals("aliases/forget", requests.last().first)
        assertEquals(choice.revision, requests.last().second.str("revision"))
        assertThrows(IllegalStateException::class.java) { session.forgetShortcut(choice) }
    }
}

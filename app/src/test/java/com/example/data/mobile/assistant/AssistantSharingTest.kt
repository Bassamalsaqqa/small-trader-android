package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

internal fun sharingExamples() = StrictJsonParser.parseObject(contractFile("sharing/v1/examples.json"))

class AssistantSharingTest {
    private val examples = sharingExamples()
    private val snapshot = examples.rows("review").first().obj("response")
    private val grants = ReviewFixture.grants + "sales.document.share"
    private val query = StatementQuery("customers.statement", "0001", "EUR", "2026-01-01", "2026-01-31")
    private val page = recordJson(snapshot.properties + mapOf("currency" to query.currency, "metric" to query.metric,
        "summary" to snapshot.rows("currencies").first()))
    private val selection = StatementState(metrics = listOf(query.metric), query = query, result = page, partyId = snapshot.str("party_id"))
    private var saved: Json? = null
    private var failWrite = false
    private val recovery = object : Recovery {
        override fun read() = saved
        override fun replace(expected: Json?, next: Json?) {
            if (failWrite) throw IOException("Storage unavailable")
            check(saved == expected)
            saved = next
        }
    }
    private var time = 0L
    private var access = true
    private var status = 200
    private var missingHeaders = false
    private var wrongProof = false
    private val requests = mutableListOf<String>()
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
            val action = request.path.substringAfterLast("/")
            requests += action
            val input = StrictJsonParser.parseObject(checkNotNull(request.body))
            val now = if (action == "status") "2026-02-01T09:02:00Z" else "2026-02-01T09:00:00Z"
            val headers = mapOf("Content-Type" to "application/json", "Cache-Control" to "private, no-store",
                "X-Assistant-Started-At" to now, "X-Assistant-Time" to now)
            val body = when (action) {
                "capabilities" -> examples.rows(action).first().obj("response")
                "review" -> {
                    assertEquals("0001", input.str("party_code"))
                    assertEquals("synthetic_whatsapp", input.str("channel"))
                    assertEquals("all_currencies", input.str("scope"))
                    assertNull(input["approved"])
                    recordJson(snapshot.properties + input.properties)
                }
                "approve" -> {
                    assertTrue(input.require("approved").asBoolean())
                    assertEquals(checkNotNull(saved).properties, input.properties - "approved")
                    throw IOException("Dropped reply")
                }
                "status" -> {
                    assertEquals(saved, input)
                    assertNull(input["approved"])
                    if (status != 200) recordJson(mapOf("protocol_version" to 1, "kind" to "exception",
                        "code" to if (status == 404) "NOT_FOUND" else "DENIED_WITHOUT_DATA"))
                    else recordJson(examples.rows("approve").first().obj("response").properties + input.properties +
                        ("request_key" to if (wrongProof) uuid() else input.str("request_key")))
                }
                else -> error("Unexpected operation")
            }
            return TransportResponse(status, if (missingHeaders) emptyMap() else headers, CanonicalJsonSerializer.serialize(body))
        }
    }
    private fun machine(permissions: Set<String> = grants) = StatementSharing(
        AssistantClient(transport, "https://example.invalid", snapshot.obj("company").str("id"),
            snapshot.obj("actor").str("id"), { "fixture" }, {}), recovery, permissions, { time }, { access })

    @Test fun bothLanguagesAndEveryClosedExchangeMatchTheContract() {
        for (endpoint in Sharing.entries) {
            for (exchange in examples.rows(endpoint.path)) {
                val request = exchange.obj("request")
                val response = exchange.obj("response")
                assertTrue(endpoint.request(request))
                assertTrue(endpoint.response(response))
                assertFalse(endpoint.request(recordJson(request.properties + ("recipient" to "other"))))
                if (endpoint == Sharing.Review) {
                    val now = instant("2026-02-01T09:00:00Z")
                    Reply(response, now, now).verifySnapshot(request, recordJson(response.properties + ("currency" to "EUR")))
                }
            }
        }
    }

    @Test fun failedRediscoveryCannotRetainSharing() {
        val flow = machine()
        flow.discover()
        assertTrue(flow.state.available)
        missingHeaders = true
        flow.discover()
        assertFalse(flow.state.available)
        missingHeaders = false
        flow.discover()
        status = 404
        assertThrows(AssistantFailure::class.java) { flow.discover() }
        assertFalse(flow.state.available)
    }

    @Test fun failedStopPersistenceCannotReenableApprovalOrSend() {
        val flow = machine()
        flow.discover()
        flow.review(selection)
        val review = checkNotNull(flow.state.review)
        failWrite = true
        assertThrows(IOException::class.java) { flow.stop(review) }
        assertTrue(flow.state.pending)
        assertNull(flow.state.review)
        assertThrows(IllegalStateException::class.java) { flow.approve(review) }
        assertEquals(listOf("capabilities", "review"), requests)
        failWrite = false
        flow.reconcile()
        assertEquals(listOf("capabilities", "review", "status"), requests)
    }

    @Test fun cancellationUsesStatusOnlyAndNeverRestoresApprovalAfterFailure() {
        val flow = machine()
        flow.discover()
        flow.review(selection)
        val review = checkNotNull(flow.state.review)
        status = 404
        assertThrows(AssistantFailure::class.java) { flow.stop(review) }
        assertTrue(flow.state.pending)
        assertNull(flow.state.review)
        assertThrows(IllegalStateException::class.java) { flow.approve(review) }
        assertEquals(listOf("capabilities", "review", "status"), requests)
        assertNotNull(saved)
    }

    @Test fun scopeExpiryAndRevokedAccessBlockApproval() {
        for (grant in grants) {
            val restricted = machine(grants - grant)
            restricted.discover()
            assertThrows(IllegalStateException::class.java) { restricted.review(selection) }
        }
        val flow = machine()
        flow.discover()
        flow.review(selection)
        val review = checkNotNull(flow.state.review)
        assertThrows(IllegalStateException::class.java) { flow.approve(snapshot) }
        access = false
        assertThrows(IllegalStateException::class.java) { flow.approve(review) }
        access = true
        time = flow.state.deadline
        assertThrows(AssistantFailure::class.java) { flow.approve(review) }
        assertNull(saved)
        assertFalse("approve" in requests)
    }

    @Test fun uncertainProofSurvivesDenialMissingAndMismatchedRepliesAcrossRestart() {
        val flow = machine()
        flow.discover()
        flow.review(selection)
        val review = checkNotNull(flow.state.review)
        assertThrows(IOException::class.java) { flow.approve(review) }
        val proof = checkNotNull(saved)
        assertTrue(Sharing.Status.request(proof))
        assertNull(proof["recipient"])
        assertNull(proof["currencies"])
        assertThrows(IllegalStateException::class.java) { flow.approve(review) }
        for (grant in grants) {
            val restricted = machine(grants - grant)
            assertFalse(restricted.restore())
            assertThrows(IllegalStateException::class.java) { restricted.reconcile() }
            assertEquals(proof, saved)
        }
        assertFalse("status" in requests)
        val restored = machine()
        assertTrue(restored.restore())
        for (code in listOf(404, 403, 200)) {
            status = code
            wrongProof = true
            assertThrows(Exception::class.java) { restored.reconcile() }
            assertEquals(proof, saved)
            assertTrue(restored.state.pending)
        }
        wrongProof = false
        restored.reconcile()
        assertEquals("simulated", restored.state.receipt?.str("state"))
        assertEquals(1, requests.count { it == "approve" })
        restored.finish()
        assertNull(saved)
    }

    @Test fun rejectsOverflowUnsortedScopesAndInvalidAmountsWithoutRounding() {
        val now = instant("2026-02-01T09:00:00Z")
        val request = examples.rows("review").first().obj("request")
        val ledgers = snapshot.rows("currencies")
        val first = ledgers.first()
        for (bad in listOf(ledgers.reversed(), ledgers + first, listOf(ledgers.last()),
            listOf(recordJson(first.properties + ("closing" to "-0.08"))),
            listOf(recordJson(first.properties + ("rows" to List(101) { first.rows("rows").first() }))))) {
            assertThrows(IllegalArgumentException::class.java) {
                Reply(recordJson(snapshot.properties + ("currencies" to bad)), now, now).verifySnapshot(request, page)
            }
        }
    }
}

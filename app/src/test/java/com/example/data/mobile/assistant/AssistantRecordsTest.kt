package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

internal fun recordExamples() = StrictJsonParser.parseObject(contractFile("records/v1/examples.json"))

class AssistantRecordsTest {
    private val examples = recordExamples()
    private fun example(verb: String, index: Int = 0) = examples.rows(verb)[index].obj("response")
    private val company = example("capabilities").obj("company").str("id")
    private val actor = example("capabilities").obj("actor").str("id")
    private var evidence: Json? = null
    private val recovery = object : Recovery {
        override fun read() = evidence
        override fun replace(expected: Json?, next: Json?) {
            check(expected == evidence)
            evidence = next
        }
    }
    private val calls = mutableListOf<String>()
    private var index = 0
    private val revisions = mutableListOf<Json>()
    private var loseRevision = false
    private var status: Json? = null
    private var lateSave: Json? = null
    private var shopDate = "2026-12-29"
    private var lifecycle = "changed"
    private var elapsed = 0L
    private var checked = "09:03:00"
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
            val verb = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/records/")
            calls += verb
            val body = StrictJsonParser.parseObject(checkNotNull(request.body))
            assertTrue(Record.entries.single { it.path == verb }.request(body))
            val response = when (verb) {
                "capabilities" -> example(verb)
                "revise" -> {
                    revisions += body
                    if (loseRevision) throw IOException()
                    example(verb, index)
                }
                "confirm" -> {
                    val saved = checkNotNull(evidence)
                    assertEquals(saved.event(), body.event())
                    assertEquals(saved.parent(), body.parent())
                    assertEquals(setOf("operation_ref", "review_ref", "revision", "protocol_version", "record_version",
                        "request_key", "client_event_id", "payload_digest", "review_digest", "action",
                        "expires_at", "dispatched", "company_id"), saved.properties.keys)
                    throw IOException("Dropped response")
                }
                "status" -> {
                    assertEquals(checkNotNull(evidence).event(), body.event())
                    val result = status ?: example("confirm", index)
                    Json(result.properties + body.properties.filterKeys { it in result.properties })
                }
                "cancel" -> lateSave ?: Json(example("cancel").properties + body.properties.filterKeys { it in example("cancel").properties })
                else -> example(verb, index)
            }
            val time = if (verb == "status" || verb == "cancel") checked else "09:01:00"
            val clock = "2026-12-29T" + time + "Z"
            return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                "X-Assistant-Started-At" to clock, "X-Assistant-Time" to clock, "X-Assistant-Shop-Date" to shopDate,
                "X-Assistant-Record-Status" to lifecycle), CanonicalJsonSerializer.serialize(response))
        }
    }
    private fun api() = AssistantClient(transport, "https://example.invalid", company, actor, { "synthetic" }, {})
    private fun session() = RecordSession(api(), recovery) { elapsed }

    private fun reviewed(): RecordSession {
        val session = session()
        session.discover()
        val action = RecordAction.from(example("prepare", index).str("action"))
        session.prepare(action, examples.rows("prepare")[index].obj("request").obj("form"))
        val old = checkNotNull(session.state.card)
        session.prepare(action, examples.rows("revise")[index].obj("request").obj("form"), old)
        assertThrows(IllegalStateException::class.java) { session.save(old) }
        return session
    }

    @Test fun bilingualExchangesAreClosedAndDigestsMatch() {
        for (endpoint in Record.entries) for (row in examples.rows(endpoint.path)) {
            for ((key, rule) in listOf("request" to endpoint.request, "response" to endpoint.response)) {
                val value = row.obj(key)
                assertTrue(endpoint.path, rule(value))
                assertFalse(rule(Json(value.properties + ("post" to StrictJsonBoolean(true)))))
                assertFalse(rule(Json(value.properties - "record_version")))
            }
        }
        for ((i, row) in examples.rows("confirm").withIndex()) {
            val command = row.obj("request")
            assertEquals(command, recordJson(recordCommand(example("revise", i), command.str("request_key"),
                command.str("client_event_id"))))
        }
    }

    @Test fun lostSaveSurvivesRollbackForAllActionsWithoutReplaying() {
        for (i in examples.rows("prepare").indices) {
            calls.clear()
            index = i
            val session = reviewed()
            assertEquals(listOf("capabilities", "prepare", "revise"), calls)
            assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
            val ordinary = object : Recovery {
                override fun read(): Json? = null
                override fun replace(expected: Json?, next: Json?) = error("Wrong recovery namespace")
            }
            val restarted = AssistantSession(api(), ordinary, "ILS", false, enabled = false, recordStore = recovery)
            restarted.open()
            assertTrue(restarted.recordState.actions.isEmpty())
            restarted.records.lookup()
            assertEquals(example("confirm", i).obj("record"), restarted.recordState.card!!.obj("record"))
            assertEquals("changed", restarted.recordState.lifecycle)
            assertEquals(listOf("capabilities", "prepare", "revise", "confirm", "status"), calls)
            restarted.finishRecord()
            assertNull(evidence)
        }
    }

    @Test fun unknownAndMismatchedResponsesStayLockedUntilExactCancellation() {
        val session = reviewed()
        assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
        status = example("confirm", 1)
        assertThrows(IllegalArgumentException::class.java) { session.lookup() }
        status = example("status", 1)
        session.lookup()
        assertThrows(IllegalStateException::class.java) { session.finish() }
        status = example("status", 3)
        session.lookup()
        assertNotNull(evidence)
        session.cancel(checkNotNull(session.state.card))
        assertEquals("cancelled", session.state.card!!.str("state"))
        assertNull(evidence)
        assertEquals(1, calls.count { it == "confirm" })
    }

    @Test fun interruptedRevisionReplaysOnlyTheSameNonPostingRequest() {
        val session = session()
        session.discover()
        session.prepare(RecordAction.Customer, examples.rows("prepare").first().obj("request").obj("form"))
        val parent = checkNotNull(session.state.card)
        loseRevision = true
        assertThrows(IOException::class.java) {
            session.prepare(RecordAction.Customer, examples.rows("revise").first().obj("request").obj("form"), parent)
        }
        assertTrue(session.state.revisionLost)
        assertThrows(IllegalStateException::class.java) { session.save(parent) }
        assertThrows(IllegalStateException::class.java) { session.cancel(parent) }
        loseRevision = false
        session.recoverRevision()
        assertEquals(2, revisions.size)
        assertEquals(revisions.first(), revisions.last())
        assertEquals(example("revise"), session.state.card)
        assertNull(evidence)
    }

    @Test fun cancellationRemainsTerminalWhenTheCheckTimestampAdvances() {
        val session = reviewed()
        assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
        status = example("status", 2)
        session.lookup()
        assertEquals("cancelled", evidence!!.str("terminal"))
        assertNull(evidence!!["result_digest"])
        val restored = this.session()
        assertTrue(restored.restore())
        status = example("status", 1)
        assertThrows(IllegalArgumentException::class.java) { restored.lookup() }
        checked = "09:04:00"
        status = Json(example("status", 2).properties + ("checked_at" to StrictJsonString("2026-12-29T09:04:00Z")))
        restored.lookup()
        restored.finish()
        assertNull(evidence)
    }

    @Test fun originalSaveCannotBeReplacedByDifferentEvidenceOrLifecycle() {
        val session = reviewed()
        assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
        lifecycle = "posted"
        session.lookup()
        assertNull(session.state.lifecycle)
        val original = checkNotNull(session.state.card)
        val restarted = this.session()
        assertTrue(restarted.restore())
        status = Json(original.properties + ("record" to example("confirm", 1).obj("record")))
        assertThrows(IllegalArgumentException::class.java) { restarted.lookup() }
        status = original
        lifecycle = "inactive"
        restarted.lookup()
        assertEquals(original, restarted.state.card)
        assertEquals("inactive", restarted.state.lifecycle)
    }

    @Test fun revisedPriceOrQuantityCannotSilentlyChangeAnUneditedSelector() {
        for (i in listOf(2, 3, 4, 7, 8, 9)) {
            val old = example("prepare", i)
            val next = example("revise", i)
            val action = RecordAction.from(next.str("action"))
            val terms = next.obj("terms")
            val refs = if (action.draft) listOfNotNull(terms.obj("customer"), terms["warehouse"] as? Json,
                terms.rows("lines").first().obj("product"), terms.rows("lines").first().obj("unit"))
                else listOf(terms.obj("unit"))
            for (ref in refs) {
                val swapped = StrictJsonParser.parseObject(CanonicalJsonSerializer.serialize(next)
                    .replace(ref.str("id"), "01JSZX6QRP3T8X14AA00000099"))
                assertThrows(IllegalArgumentException::class.java) { swapped.verifyRecordIdentities(old, action) }
            }
        }
    }

    @Test fun cancellationRaceRequiresExactParentAndMatchingCommandDigest() {
        val session = reviewed()
        val review = checkNotNull(session.state.card)
        val original = example("confirm")
        lateSave = example("confirm", 1)
        assertThrows(IllegalArgumentException::class.java) { session.cancel(review) }
        lateSave = Json(original.properties + ("request_key" to StrictJsonString(uuid())))
        assertThrows(IllegalArgumentException::class.java) { session.cancel(review) }
        lateSave = original
        session.cancel(review)
        assertEquals(original, session.state.card)
        assertFalse("confirm" in calls)
        session.finish()
    }

    @Test fun expiredOrWrongDateCannotSaveAndTamperedTotalsFailEvenWithNewDigest() {
        index = 8
        shopDate = "2026-12-28"
        assertThrows(AssistantFailure::class.java) { reviewed() }
        shopDate = "2026-12-29"
        val session = reviewed()
        val card = checkNotNull(session.state.card)
        val terms = Json(card.obj("terms").properties + ("total" to StrictJsonString("900.00")))
        val commitment = Json(mapOf("action" to card.require("action"), "terms" to terms))
        val altered = Json(card.properties + ("terms" to terms) +
            ("review_digest" to StrictJsonString(CanonicalJsonSerializer.computeDigest(commitment).value)))
        assertThrows(IllegalArgumentException::class.java) {
            altered.verifyRecord(RecordAction.Quote, terms.obj("form"), shopDate)
        }
        elapsed = 300_000
        assertThrows(AssistantFailure::class.java) { session.save(card) }
        assertNull(evidence)
        assertFalse("confirm" in calls)
    }
}

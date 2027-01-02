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
        override fun read(): Json? {
            if (readFails) throw IOException()
            return evidence
        }
        override fun replace(expected: Json?, next: Json?) {
            check(expected == evidence)
            evidence = next
        }
    }
    private val calls = mutableListOf<String>()
    private var index = 0
    private val revisions = mutableListOf<Json>()
    private var readFails = false
    private var loseRevision = false
    private var status: Json? = null
    private var lateSave: Json? = null
    private var shopDate = "2026-12-29"
    private var lifecycle = "changed"
    private var elapsed = 0L
    private var reviewTime = "09:01:00"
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
                    val review = example("revise", index)
                    val invoiceFields = if (review.str("action") == "sale.draft") {
                        assertEquals(CanonicalJsonSerializer.computeDigest(review.obj("terms")).value, saved.str("invoice_digest"))
                        setOf("invoice_digest")
                    } else emptySet()
                    assertEquals(setOf("operation_ref", "review_ref", "revision", "protocol_version", "record_version",
                        "request_key", "client_event_id", "payload_digest", "review_digest", "action",
                        "expires_at", "dispatched", "company_id") + invoiceFields, saved.properties.keys)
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
            val time = if (verb == "status" || verb == "cancel") checked else reviewTime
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

    @Test fun lostSaveKeepsItsProofThroughStorageFailure() {
        val session = reviewed()
        assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
        val proof = checkNotNull(evidence)
        readFails = true
        assertThrows(IOException::class.java) { session.lookup() }
        assertThrows(IllegalStateException::class.java) { session.leaveRevision() }
        assertSame(proof, evidence)
        readFails = false
        session.lookup()
        assertEquals("saved", session.state.card!!.str("state"))
        assertEquals(1, calls.count { it == "confirm" })
    }

    @Test fun leavingAnUnconfirmedRevisionCannotSendOrReviveTheParent() {
        val session = session()
        session.discover()
        session.prepare(RecordAction.Customer, examples.rows("prepare").first().obj("request").obj("form"))
        val parent = checkNotNull(session.state.card)
        loseRevision = true
        assertThrows(IOException::class.java) {
            session.prepare(RecordAction.Customer, examples.rows("revise").first().obj("request").obj("form"), parent)
        }
        assertThrows(IOException::class.java) { session.recoverRevision() }
        session.leaveRevision()
        assertTrue(RecordAction.Customer in session.state.actions)
        assertNull(session.state.action)
        assertNull(session.state.card)
        assertThrows(IllegalStateException::class.java) { session.save(parent) }
        assertThrows(IllegalStateException::class.java) { session.recoverRevision() }
        assertEquals(listOf("capabilities", "prepare", "revise", "revise"), calls)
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

    @Test fun productSkuRequiredAndManualPriceNeedsExplicitPermissionBeforeDispatch() {
        val worker = session()
        worker.discover()
        val product = examples.rows("prepare")[2].obj("request").obj("form")
        for (invalid in listOf(StrictJsonNull, StrictJsonString("  "))) {
            assertThrows(IllegalArgumentException::class.java) {
                worker.prepare(RecordAction.Product, Json(product.properties + ("sku" to invalid)))
            }
        }
        for (i in listOf(3, 4)) {
            val input = examples.rows("prepare")[i].obj("request")
            val form = input.obj("form")
            val line = Json(form.rows("lines").single().properties + ("unit_price" to StrictJsonString("2.50")))
            val manual = Json(form.properties + ("lines" to StrictJsonArray(listOf(line))))
            assertThrows(IllegalStateException::class.java) {
                worker.prepare(RecordAction.from(input.str("action")), manual)
            }
        }
        assertEquals(listOf("capabilities"), calls)
    }

    @Test fun matchingManualPriceRequiresExactManualBasis() {
        val review = example("prepare", 3)
        val original = review.obj("terms")
        fun withLine(value: Json, line: Json) = Json(value.properties + ("lines" to StrictJsonArray(listOf(line))))
        val form = original.obj("form")
        val line = original.rows("lines").single()
        val input = withLine(form, Json(form.rows("lines").single().properties + ("unit_price" to line.require("unit_price"))))
        fun result(basis: String): Json {
            val updated = withLine(original, Json(line.properties + ("basis" to StrictJsonString(basis))))
            val terms = Json(updated.properties + ("form" to input))
            val digest = CanonicalJsonSerializer.computeDigest(Json(mapOf("action" to review.require("action"), "terms" to terms)))
            return Json(review.properties + ("terms" to terms) + ("review_digest" to StrictJsonString(digest.value)))
        }
        result("manual").verifyRecord(RecordAction.Quote, input)
        assertThrows(IllegalArgumentException::class.java) {
            result("catalogue").verifyRecord(RecordAction.Quote, input)
        }
    }

    @Test fun recoveredDraftFromYesterdayCanOnlyBeEditedOrCancelled() {
        index = 3
        val worker = session()
        worker.discover()
        worker.prepare(RecordAction.Quote, examples.rows("prepare")[index].obj("request").obj("form"))
        val first = checkNotNull(worker.state.card)
        loseRevision = true
        val form = examples.rows("revise")[index].obj("request").obj("form")
        assertThrows(IOException::class.java) { worker.prepare(RecordAction.Quote, form, first) }
        loseRevision = false
        reviewTime = "10:01:00"
        checked = "10:02:00"
        shopDate = "2026-12-30"
        worker.recoverRevision()
        val successor = checkNotNull(worker.state.card)
        assertEquals(example("revise", index), successor)
        assertTrue(worker.state.stale)
        assertFalse(worker.state.revisionLost)
        assertThrows(IllegalStateException::class.java) { worker.save(successor) }
        worker.cancel(successor)
        assertEquals("cancelled", worker.state.card!!.str("state"))
        assertFalse("confirm" in calls)
        assertNull(evidence)
    }

    @Test fun vendorCodeNormalizationCannotReplaceNonAsciiLetters() {
        val review = example("prepare", 1)
        val terms = review.obj("terms")
        fun code(value: String) = Json(terms.properties + ("code" to StrictJsonString(value)))
        review.verifyRecord(RecordAction.Vendor, code("v-01"))
        val expanded = code("SS-01")
        val digest = CanonicalJsonSerializer.computeDigest(Json(mapOf("action" to review.require("action"), "terms" to expanded)))
        val altered = Json(review.properties + ("terms" to expanded) + ("review_digest" to StrictJsonString(digest.value)))
        assertThrows(IllegalArgumentException::class.java) {
            altered.verifyRecord(RecordAction.Vendor, code("ß-01"))
        }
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
            altered.verifyRecord(RecordAction.Quote, terms.obj("form"))
        }
        elapsed = 300_000
        assertThrows(AssistantFailure::class.java) { session.save(card) }
        assertNull(evidence)
        assertFalse("confirm" in calls)
    }
}

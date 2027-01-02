package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.readclient.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

internal fun workExample(verb: String, index: Int = 0, side: String = "response") =
    StrictJsonParser.parseObject(contractFile("workflows/v1/examples.json")).rows(verb)[index].obj(side)

internal fun Json.formForTest(): MoneyForm {
    val terms = obj("terms")
    return MoneyForm(moneyAction(), terms.str("amount"), terms.obj("account").str("label"),
        terms.obj("counterparty").str("label"), terms.rows("allocations").singleOrNull()?.str("label").orEmpty())
}

internal fun shortExamples() = StrictJsonParser.parseObject(
    checkNotNull(AssistantWorkflowTest::class.java.getResourceAsStream("/assistant/cash-short-v1.json"))
        .bufferedReader().use { it.readText() }
)

class AssistantWorkflowTest {
    private val base = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")
    private val company = base.obj("company").str("id")
    private val actor = base.obj("actor").str("id")
    private val calls = mutableListOf<String>()
    private var refusePreparation = false
    private var shortRow: Json? = null
    private var saved: Json? = null
    private var index = 0
    private var headers = emptyMap<String, String>()
    private var drop = false
    private var absent = false
    private var change: (String, Json) -> Json = { _, card -> card }
    private var discovery: TransportResponse? = null
    private val revisions = mutableListOf<Json>()
    private val commands = mutableListOf<Json>()
    private val store = object : Recovery {
        override fun read() = saved
        override fun replace(expected: Json?, next: Json?) {
            check(expected == saved)
            saved = next
        }
    }
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
            val path = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/")
            calls += path
            if (path == "workflows/capabilities") discovery?.let { return it }
            val input = StrictJsonParser.parseObject(checkNotNull(request.body))
            val verb = path.removePrefix("workflows/")
            val card = if (path == "capabilities") base else {
                assertEquals("workflows/$verb", path)
                assertTrue(Workflow.entries.single { it.path == verb }.request(input))
                when (verb) {
                    "confirm", "status" -> {
                        assertEquals(checkNotNull(saved).event(), input.event())
                        if (verb == "confirm") {
                            commands += input
                            if (drop) throw IOException()
                        }
                        val reply = if (verb == "status" && absent) workExample("status") else workExample("confirm", index)
                        Json(reply.properties + input.properties.filterKeys { it in reply.properties })
                    }
                    "revise" -> workExample("revise").also { revisions += input }
                    "prepare" -> if (refusePreparation) {
                        return TransportResponse(422, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store"),
                            """{"protocol_version":1,"kind":"exception","code":"CANNOT_PREPARE"}""")
                    } else shortRow?.let {
                        assertEquals(it.obj("request").str("text"), input.str("text"))
                        it.obj("response")
                    } ?: workExample("prepare", index)
                    else -> workExample(verb)
                }
            }
            val time = when (verb) {
                "status" -> "08:02:05"
                "confirm" -> "08:02:00"
                else -> "08:01:00"
            }
            val clock = "2026-12-29T" + time + "Z"
            return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                "X-Assistant-Started-At" to clock, "X-Assistant-Time" to clock) + headers,
                CanonicalJsonSerializer.serialize(change(path, card)))
        }
    }

    private fun session(on: Boolean = true, merchant: Boolean = true) = AssistantSession(
        AssistantClient(transport, "https://example.invalid", company, actor, { "synthetic" }, {}),
        store, "ILS", merchant, enabled = on, workflowsEnabled = on, elapsed = { 0L })

    private fun prepare(): AssistantSession {
        val session = session()
        session.open()
        session.prepareWork(workExample("prepare", index).formForTest(), false)
        if (index == 0) {
            val old = checkNotNull(session.card)
            session.prepareWork(workExample("revise").formForTest(), false, old)
            assertThrows(IllegalStateException::class.java) { session.confirm(old) }
        }
        return session
    }

    @Test fun shortStatementsUseOnlyPrepareAndBindResolvedNamesBeforeAnyApproval() {
        val fixture = shortExamples()
        headers = mapOf("X-Assistant-Shop-Date" to fixture.str("shop_date"))
        for (row in fixture.rows("prepare")) {
            shortRow = row
            val session = session()
            session.open()
            val before = calls.size
            val statement = checkNotNull(ShortCashStatement.parse(row.obj("request").str("text")))
            session.prepareShort(statement)
            assertEquals(listOf("workflows/prepare"), calls.drop(before))
            assertEquals(row.obj("response"), session.card)
            assertEquals(row.obj("response").formForTest(), session.form)
            assertEquals(statement.text, session.prompt)
            assertNull(saved)
            assertTrue(commands.isEmpty())
        }
    }

    @Test fun ambiguousAccountOrCategoryCannotFallBackToAnotherWorkflow() {
        refusePreparation = true
        for (row in shortExamples().rows("prepare")) {
            val session = session()
            session.open()
            val before = calls.size
            val statement = checkNotNull(ShortCashStatement.parse(row.obj("request").str("text")))
            val failure = assertThrows(AssistantFailure::class.java) { session.prepareShort(statement) }
            assertEquals("CANNOT_PREPARE", failure.code)
            assertEquals(listOf("workflows/prepare"), calls.drop(before))
            assertNull(session.card)
            assertNull(saved)
        }
    }

    @Test fun shortAmountsStayEditableWithinTheNamedFormLimit() {
        for (amount in listOf("999999999999.99", "1000000000000.00")) {
            val accepted = amount == "999999999999.99"
            val form = MoneyForm(MoneyAction.Transfer, amount, "Cash", "Bank")
            assertEquals(accepted, form.instruction(false) != null)
            assertEquals(accepted, ShortCashStatement.parse("Move $amount from cash to bank") != null)
        }
    }

    @Test fun shortStatementsRejectExtraInstructionsAndMalformedAmounts() {
        for (text in shortExamples().strings("rejected_text") + listOf(
            "Paid 0 for delivery from cash", "Move 020 from cash to bank",
            "Paid 1.2.3 for delivery from cash", "Paid 5 for delivery from cash\n",
            "Paid 50 from the till", "Move 2 from bank to cash", "Paid 5 for delivery from cash yesterday"
        )) assertNull(text, ShortCashStatement.parse(text))
    }

    @Test fun shortReviewNeedsGrantExactDateAmountActionDirectionCurrencyAndDescription() {
        val row = shortExamples().rows("prepare").first()
        shortRow = row
        val statement = checkNotNull(ShortCashStatement.parse(row.obj("request").str("text")))
        val staff = session(merchant = false)
        staff.open()
        assertThrows(IllegalStateException::class.java) { staff.prepareShort(statement) }
        assertFalse("workflows/prepare" in calls)
        val session = session()
        session.open()
        for (day in listOf(null, "2026-12-28")) {
            headers = day?.let { mapOf("X-Assistant-Shop-Date" to it) }.orEmpty()
            assertThrows(AssistantFailure::class.java) { session.prepareShort(statement) }
        }
        headers = mapOf("X-Assistant-Shop-Date" to "2026-12-29")
        for ((field, value) in listOf("amount" to "201.00", "currency" to "USD", "direction" to "out",
            "description" to "External transfer")) {
            change = { _, card ->
                val terms = Json(card.obj("terms").properties + (field to StrictJsonString(value)))
                val commitment = Json(mapOf("action" to card.require("action"), "terms" to terms))
                Json(card.properties + ("terms" to terms) +
                    ("review_digest" to StrictJsonString(CanonicalJsonSerializer.computeDigest(commitment).value)))
            }
            assertThrows(IllegalArgumentException::class.java) { session.prepareShort(statement) }
            assertNull(session.card)
        }
        change = { _, _ -> shortExamples().rows("prepare").last().obj("response") }
        assertThrows(IllegalArgumentException::class.java) { session.prepareShort(statement) }
        assertNull(session.card)
        assertNull(saved)
    }

    @Test fun examplesAreClosedAndConfirmationDigestsMatchForAllFourActions() {
        val fixtures = StrictJsonParser.parseObject(contractFile("workflows/v1/examples.json"))
        assertEquals(fixtures.properties.keys, Workflow.entries.map { it.path }.toSet())
        for (verb in Workflow.entries) for (row in fixtures.rows(verb.path)) {
            for ((name, rule) in listOf("request" to verb.request, "response" to verb.response)) {
                val message = row.obj(name)
                assertTrue(name, rule(message))
                assertFalse(rule(Json(message.properties + ("extra" to StrictJsonString("bad")))))
                assertFalse(rule(Json(message.properties - "workflow_version")))
            }
        }
        for (i in 0..3) {
            val review = if (i == 0) workExample("revise") else workExample("prepare", i)
            val expected = workExample("confirm", i, "request")
            val command = confirmation(review, expected.str("request_key"), expected.str("client_event_id"))
            assertEquals(expected, StrictJsonParser.parseObject(CanonicalJsonSerializer.serialize(command)))
            review.verifyWork(MoneyAction.entries[i])
        }
    }

    @Test fun everyLostReplyReopensOnlyOriginalStatusEvenAfterRollback() {
        drop = true
        for (i in 0..3) {
            index = i
            val first = prepare()
            assertEquals(i, commands.size)
            val review = checkNotNull(first.card)
            assertThrows(IOException::class.java) { first.confirm(review) }
            assertNull(saved!!["terms"])
            assertNull(saved!!["action_ref"])
            assertTrue(saved!!.workflow)
            val reopened = session(on = false)
            calls.clear()
            reopened.open()
            reopened.lookup()
            assertEquals(listOf("workflows/status"), calls)
            assertNull(reopened.documentStatus)
            assertEquals(review.obj("terms"), reopened.card!!.obj("terms"))
            assertEquals(i + 1, commands.size)
            reopened.done()
            assertNull(saved)
        }
    }

    @Test fun onlyVerifiedAbsenceCanRetryTheIdenticalConfirmation() {
        val session = prepare()
        val review = checkNotNull(session.card)
        drop = true
        assertThrows(IOException::class.java) { session.confirm(review) }
        assertThrows(IllegalStateException::class.java) { session.retry(review) }
        absent = true
        session.lookup()
        assertEquals(1, commands.size)
        drop = false
        session.retry(checkNotNull(session.retryReview))
        assertEquals(commands.first(), commands.last())
        assertEquals(2, commands.size)
        assertEquals("work_receipt", session.card!!.str("kind"))
    }

    @Test fun todayUsesExactShopDateWhenProvidedEvenWithinPossibleUtcOffsets() {
        val session = session()
        session.open()
        index = 2
        val form = workExample("prepare", index).formForTest()
        headers = mapOf("x-assistant-shop-date" to "2026-12-28")
        assertEquals("STALE_REVIEW", assertThrows(AssistantFailure::class.java) {
            session.prepareWork(form, true)
        }.code)
        assertNull(session.card)
        assertTrue(commands.isEmpty())
        headers = mapOf("X-Assistant-Shop-Date" to "2026-12-29")
        session.prepareWork(form, true)
        assertEquals("2026-12-29", session.card!!.obj("terms").str("date"))
    }

    @Test fun laterReversalDoesNotChangeTheOriginalReceiptOrAllowAnotherDispatch() {
        val first = prepare()
        headers = mapOf("X-Assistant-Document-Status" to "posted")
        first.confirm(first.card!!)
        assertEquals(DocumentStatus.Posted, first.documentStatus)
        val proof = checkNotNull(saved)
        val reopened = session(on = false)
        reopened.open()
        headers = mapOf("X-Assistant-Document-Status" to "posted, reversed")
        assertThrows(IllegalArgumentException::class.java) { reopened.lookup() }
        assertEquals(proof, saved)
        headers = mapOf("X-Assistant-Shop-Date" to "2026-12-30", "x-assistant-document-status" to "reversed")
        reopened.lookup()
        assertEquals(DocumentStatus.Reversed, reopened.documentStatus)
        assertEquals(first.card, reopened.card)
        assertEquals("committed", reopened.card!!.str("state"))
        assertEquals(proof, saved)
        assertNull(reopened.retryReview)
        assertThrows(IllegalStateException::class.java) { reopened.retry(reopened.card!!) }
        assertEquals(1, commands.size)
        reopened.done()
        assertNull(reopened.documentStatus)
    }

    @Test fun mismatchedBeneficiaryAndOtherActionCannotReachApproval() {
        val session = session()
        session.open()
        val input = workExample("prepare").formForTest()
        for (invalid in listOf(input.copy(party = "Another customer"), input.copy(account = "Other"),
            input.copy(amount = "50.01"), input.copy(action = MoneyAction.Pay), input.copy(invoice = "INV-1032"))) {
            assertThrows(IllegalArgumentException::class.java) { session.prepareWork(invalid, false) }
            assertNull(session.card)
        }
        assertTrue(commands.isEmpty())
        assertNull(saved)
    }

    @Test fun changedReceiptAndUnavailableGrantsNeverStartAnotherCommand() {
        val first = prepare()
        change = { path, card -> if (path == "workflows/confirm")
            Json(card.properties + ("terms" to workExample("prepare").obj("terms"))) else card }
        assertThrows(IllegalArgumentException::class.java) { first.confirm(first.card!!) }
        val evidence = saved
        assertNotNull(evidence)
        val next = session()
        next.open()
        assertThrows(IllegalStateException::class.java) { next.prepareWork(workExample("prepare").formForTest(), true) }
        assertEquals(evidence, saved)
        assertEquals(1, commands.size)
    }

    @Test fun recoverLostRevisionWithoutApprovingOrChangingTheRequestKey() {
        val session = session()
        session.open()
        session.prepareWork(workExample("prepare").formForTest(), false)
        val before = session.card!!
        change = { path, card -> if (path == "workflows/revise" && revisions.size == 1) throw IOException() else card }
        assertThrows(IOException::class.java) { session.prepareWork(workExample("revise").formForTest(), false, before) }
        assertTrue(session.revisionLost)
        assertThrows(IllegalStateException::class.java) { session.confirm(before) }
        assertThrows(IllegalStateException::class.java) { session.cancel(before) }
        session.recoverRevision()
        assertEquals(2, revisions.size)
        assertEquals(revisions.first(), revisions.last())
        assertFalse(session.revisionLost)
        assertEquals(workExample("revise"), session.card)
        assertTrue(commands.isEmpty())
    }

    @Test fun lostReplacementAfterAbsenceRequiresMatchingRetiredEventOnReopen() {
        val original = prepare()
        drop = true
        assertThrows(IOException::class.java) { original.confirm(original.card!!) }
        val evidence = checkNotNull(saved)
        absent = true
        original.lookup()
        change = { path, card -> if (path == "workflows/revise") throw IOException() else card }
        assertThrows(IOException::class.java) {
            original.prepareWork(workExample("revise").formForTest(), false, original.card)
        }
        assertTrue(original.revisionLost)
        val reopened = session(on = false)
        reopened.open()
        fun status(card: Json, state: String) = Json(card.properties.filterKeys {
            it !in setOf("review_ref", "revision", "review_digest", "expires_at", "lookup_id")
        } + ("state" to StrictJsonString(state)))
        change = { _, card -> status(card, "unknown") }
        reopened.lookup()
        assertThrows(IllegalStateException::class.java) { reopened.done() }
        change = { _, card -> Json(status(card, "cancelled").properties + ("request_key" to StrictJsonString(uuid()))) }
        assertThrows(IllegalArgumentException::class.java) { reopened.lookup() }
        assertEquals(evidence, saved)
        change = { _, card -> status(card, "cancelled") }
        reopened.lookup()
        assertEquals("cancelled", saved!!.str("terminal"))
        assertNull(reopened.retryReview)
        assertEquals(1, commands.size)
        reopened.done()
        assertNull(saved)
    }

    @Test fun retiredUnsentDraftCanBeDismissedWithoutCallingCancelOrClearingEvidence() {
        val session = prepare()
        val old = checkNotNull(session.card)
        assertThrows(IllegalStateException::class.java) { session.dismissStaleWork(old) }
        change = { path, card -> if (path == "workflows/revise") throw AssistantFailure("STALE_REVIEW") else card }
        assertThrows(AssistantFailure::class.java) { session.prepareWork(old.formForTest(), false, old) }
        assertTrue(session.stale)
        calls.clear()
        saved = old
        assertThrows(IllegalStateException::class.java) { session.dismissStaleWork(old) }
        assertEquals(old, saved)
        saved = null
        session.dismissStaleWork(old)
        assertNull(session.card)
        assertNull(session.form)
        assertEquals(listOf("capabilities", "workflows/capabilities"), calls)
        assertTrue(commands.isEmpty())
    }

    @Test fun platformStopDuringDiscoverySupersedesBaseGrantsWhileProxyOutagesDoNot() {
        val session = session()
        for (code in listOf(404, 429, 503)) {
            discovery = TransportResponse(code, emptyMap(), "")
            session.open()
            assertTrue("sale.cash.partial" in session.actions && session.workflows.isEmpty())
        }
        discovery = TransportResponse(503, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store"),
            """{"protocol_version":1,"kind":"exception","code":"STOPPED"}""")
        assertEquals("STOPPED", assertThrows(AssistantFailure::class.java) { session.open() }.code)
        assertTrue(session.actions.isEmpty() && session.workflows.isEmpty())
    }

    @Test fun workflowOutageKeepsBaseGrantsButIdentityFailuresDoNot() {
        val session = session()
        change = { path, card -> if (path == "workflows/capabilities") throw IOException() else card }
        session.open()
        assertTrue(session.workflows.isEmpty())
        assertTrue("record.balance" in session.actions && "sale.cash.partial" in session.actions)
        change = { path, card -> if (path == "workflows/capabilities") throw AssistantFailure("DENIED") else card }
        assertThrows(AssistantFailure::class.java) { session.open() }
        assertTrue(session.actions.isEmpty())
    }

    @Test fun invoiceAllocationMustBeExactAndWithinThePriorOutstanding() {
        val review = workExample("prepare")
        val terms = review.obj("terms")
        val form = review.formForTest().copy(invoice = "INV-1032")
        fun withAllocation(outstanding: String, invalidNull: Boolean = false): Json {
            val line = Json(terms.obj("counterparty").properties + mapOf(
                "label" to StrictJsonString(form.invoice), "amount" to terms.require("amount"),
                "outstanding" to StrictJsonString(outstanding)))
            val allocated = Json(terms.properties + mapOf("allocations" to StrictJsonArray(listOf(line)),
                "unallocated" to if (invalidNull) StrictJsonNull else StrictJsonString("0.00")))
            val digest = CanonicalJsonSerializer.computeDigest(mapOf("action" to review.str("action"), "terms" to allocated))
            return Json(review.properties + mapOf("terms" to allocated, "review_digest" to StrictJsonString(digest.value)))
        }
        form.verify(withAllocation("50.00"))
        assertThrows(IllegalArgumentException::class.java) { form.verify(withAllocation("50.00", invalidNull = true)) }
        assertThrows(IllegalArgumentException::class.java) { form.verify(withAllocation("49.99")) }
        assertThrows(IllegalArgumentException::class.java) { form.copy(invoice = "OTHER").verify(withAllocation("80.00")) }
    }

    @Test fun staffCannotPrepareAndArabicInputRequiresExplicitQuotedNames() {
        val session = session(merchant = false)
        session.open()
        val form = MoneyForm(MoneyAction.Receive, "50.00", "الصندوق - ILS", "الندى", "INV-1032")
        assertEquals("قبضت 50.00 شيكل نقدا من العميل \"الندى\" في \"الصندوق - ILS\" اليوم لفاتورة \"INV-1032\"", form.instruction(true))
        assertNull(form.copy(party = "A\"B").instruction(false))
        assertNull(form.copy(amount = "0.00").instruction(true))
        assertThrows(IllegalStateException::class.java) { session.prepareWork(form, true) }
        assertEquals(listOf("capabilities"), calls)
    }
}

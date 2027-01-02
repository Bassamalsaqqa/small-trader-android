package com.example.data.mobile.assistant

import com.example.data.ProductSearch
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import com.example.ui.assistant.normalizeAmount
import com.example.ui.assistant.partialPayment
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException

class AssistantSessionTest {
    private val sale = StrictJsonParser.parseObject(
        listOf(File(".."), File(".")).map { File(it, "contracts/assistant/v1/examples/sale.json") }.first { it.exists() }.readText()
    )
    private val enabled = sale.obj("enabled")
    private val company = enabled.obj("company").str("id")
    private val actor = enabled.obj("actor").str("id")
    private var headers = mapOf("Content-Type" to "application/json", "Cache-Control" to "private, no-store",
        "X-Assistant-Started-At" to "2026-12-29T08:02:00Z", "X-Assistant-Time" to "2026-12-29T08:02:00Z")
    private val calls = mutableListOf<String>()
    private var bearer = "first-session"
    private var saved: Json? = null
    private val recovery = object : Recovery {
        override fun read() = saved
        override fun replace(expected: Json?, next: Json?) {
            check(saved == expected)
            saved = next
        }
    }
    private var reply: (String, Json) -> Json = { path, _ ->
        when (path) {
            "capabilities" -> enabled
            "turn" -> sale.obj("prior")
            "revise" -> sale.obj("revised")
            "confirm" -> throw IOException()
            "status" -> Json(sale.obj("receipt").properties + checkNotNull(saved).properties.filterKeys {
                it in listOf("request_key", "client_event_id", "payload_digest")
            })
            else -> error("Unexpected dispatch")
        }
    }
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
            assertEquals("Bearer $bearer", request.headers["Authorization"])
            val path = request.path.substringAfterLast('/')
            assertEquals("/api/mobile/assistant/v1/companies/$company/$path", request.path)
            assertTrue(request.queryParams.isEmpty())
            calls += path
            val command = StrictJsonParser.parseObject(checkNotNull(request.body))
            if (path == "confirm" || path == "status") assertEquals(checkNotNull(saved).event(), command.event())
            return TransportResponse(200, headers, CanonicalJsonSerializer.serialize(reply(path, command).plain()))
        }
    }
    private fun session(write: Boolean = true, enabled: Boolean = true, clock: () -> Long = { 0L }) = AssistantSession(
        AssistantClient(transport, "https://example.invalid", company, actor, { bearer }, {}),
        recovery, "ILS", write, enabled = enabled, elapsed = clock
    )
    private fun AssistantSession.prepare() {
        open()
        turn(sale.obj("turn").obj("input").pick("text", "kind"))
    }

    @Test fun expiryRequiresRenewalAndSeparateApprovalEvenWithIdenticalTerms() {
        var elapsed = 0L
        val machine = session(clock = { elapsed })
        machine.prepare()
        val prior = machine.card!!
        elapsed = 180_000L
        assertEquals("STALE_REVIEW", assertThrows(AssistantFailure::class.java) { machine.confirm(prior) }.code)
        assertTrue(machine.stale)
        assertNull(saved)
        headers = headers + mapOf("X-Assistant-Started-At" to "2026-12-29T08:05:00Z",
            "X-Assistant-Time" to "2026-12-29T08:05:00Z")
        val original = reply
        reply = { path, body ->
            if (path == "revise") {
                assertEquals("refresh", body.obj("change").str("kind"))
                Json(prior.properties + sale.obj("revised").properties.filterKeys {
                    it in setOf("action_ref", "review_ref", "revision", "expires_at")
                })
            } else original(path, body)
        }
        machine.revise(prior, mapOf("kind" to "refresh"))
        assertFalse(machine.stale)
        assertEquals(prior.obj("terms"), machine.card!!.obj("terms"))
        assertThrows(IllegalStateException::class.java) { machine.confirm(prior) }
        assertEquals(listOf("capabilities", "turn", "capabilities", "revise"), calls)
        assertNull(saved)

        val renewed = checkNotNull(machine.card)
        assertNotEquals(prior.parent(), renewed.parent())
        reply = { path, command ->
            assertEquals("confirm", path)
            assertEquals(renewed.parent(), command.parent())
            assertEquals(renewed["action_ref"], command["action_ref"])
            assertEquals(renewed["review_digest"], command["review_digest"])
            Json(sale.obj("receipt").properties + command.properties.filterKeys {
                it in setOf("request_key", "client_event_id", "payload_digest", "review_digest")
            } + renewed.obj("terms").properties.filterKeys {
                it in setOf("total", "cash_received", "due")
            } + ("posted_at" to StrictJsonString("2026-12-29T08:05:00Z")))
        }
        machine.confirm(renewed)
        val receipt = checkNotNull(machine.card)
        assertEquals("committed", receipt.str("state"))
        assertEquals(renewed.obj("terms").amounts(), receipt.amounts())
        assertEquals("committed", checkNotNull(saved).str("terminal"))
        assertThrows(IllegalStateException::class.java) { machine.confirm(renewed) }
        assertEquals(1, calls.count { it == "confirm" })
    }

    @Test fun ordinarySearchIsIndependentOfAssistantState() {
        val products = List(1000) { i ->
            Product("syn_$i", "ورق $i", "Paper $i", ProductCategory.ROASTERY, "8800000000$i",
                "12.75".toBigDecimal(), unitAr = "رزمة", unitEn = "ream", stockCount = 10, accentHex = 0xFF255FD6L)
        }
        val modes = listOf("disabled", "idle", "active")
        val target = products.last()
        val queries = listOf(target.barcode, "Paper 999", "ورق ٩٩٩")
        val measure = System.getenv("ASSISTANT_SEARCH_TIMING") == "1"
        // Rotate order to distribute JVM warmup and collection across all three modes.
        repeat(if (measure) 36 else 1) { round ->
            modes.indices.forEach { offset ->
                val mode = modes[(round + offset) % modes.size]
                calls.clear()
                val start = System.nanoTime()
                val machine = session(enabled = mode != "disabled")
                machine.open()
                if (mode == "active") {
                    machine.turn(sale.obj("turn").obj("input").pick("text", "kind"))
                    machine.revise(machine.card!!, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
                    assertEquals("168.00", machine.card!!.obj("terms").str("total"))
                }
                val setup = System.nanoTime() - start
                val review = machine.card
                val before = calls.toList()
                assertEquals(when (mode) { "disabled" -> 0; "idle" -> 1; else -> 3 }, before.size)
                val search = System.nanoTime()
                val results = queries.map { ProductSearch.search(products, it).first() }
                val duration = System.nanoTime() - search
                assertTrue(results.all { it == target })
                assertEquals(before, calls)
                assertSame(review, machine.card)
                assertNull(saved)
                if (measure && round >= 6) println("ASSISTANT_SEARCH_NS $mode $setup $duration")
            }
        }
    }

    @Test fun acknowledgingOrdinaryReceiptReopensSeparatePendingRecordDuringRollback() {
        val initial = session()
        initial.prepare()
        initial.revise(initial.card!!, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
        assertThrows(IOException::class.java) { initial.confirm(initial.card!!) }
        val records = object : Recovery {
            override fun read() = recordExamples().rows("confirm").first().obj("response")
            override fun replace(expected: Json?, next: Json?) = error("Must not discard pending record")
        }
        val reopened = AssistantSession(AssistantClient(transport, "https://example.invalid", company, actor,
            { bearer }, {}), recovery, "ILS", false, enabled = false, recordStore = records)
        reopened.open()
        assertNull(reopened.recordState.action)
        reopened.lookup()
        reopened.done()
        assertEquals(RecordAction.Customer, reopened.recordState.action)
        assertTrue(reopened.recordState.actions.isEmpty())
        assertEquals("status", calls.last())
    }

    @Test fun editedSaleLostReplyReopensWithOnlyOriginalStatus() {
        val machine = session()
        machine.prepare()
        val first = machine.card!!
        assertEquals("172.00", first.obj("terms").str("total"))
        machine.revise(first, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
        val second = machine.card!!
        assertEquals("168.00", second.obj("terms").str("total"))
        assertEquals("100.00", second.obj("terms").str("cash_received"))
        assertEquals("68.00", second.obj("terms").str("due"))
        assertThrows(IllegalStateException::class.java) { machine.confirm(first) }
        assertThrows(IOException::class.java) { machine.confirm(second) }
        assertThrows(IllegalStateException::class.java) { machine.confirm(second) }
        assertNull(saved!!["action_ref"])
        bearer = "reauthorized-same-device"
        val reopened = session()
        reopened.open()
        reopened.lookup()
        assertEquals("EX-2099", reopened.card!!.str("invoice_number"))
        assertEquals("CASH-0086", reopened.card!!.str("payment_receipt_number"))
        assertEquals(listOf("capabilities", "turn", "revise", "confirm", "status"), calls)
    }

    @Test fun collectionReversalKeepsOriginalSaleAmountsAndNeverOffersAnotherConfirmation() {
        val initial = session()
        initial.prepare()
        initial.revise(initial.card!!, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
        assertThrows(IOException::class.java) { initial.confirm(initial.card!!) }
        headers = headers + ("X-Assistant-Document-Status" to "posted")
        initial.lookup()
        assertEquals(DocumentStatus.Posted, initial.documentStatus)
        val original = checkNotNull(saved)
        val restored = session()
        restored.open()
        headers = headers + ("X-Assistant-Document-Status" to "reversed")
        restored.lookup()
        assertEquals(DocumentStatus.Reversed, restored.documentStatus)
        assertEquals(initial.card, restored.card)
        assertEquals("committed", restored.card!!.str("state"))
        assertEquals("100.00", restored.card!!.str("cash_received"))
        assertEquals("68.00", restored.card!!.str("due"))
        assertEquals(original, saved)
        assertNull(restored.retryReview)
        assertThrows(IllegalStateException::class.java) { restored.retry(restored.card!!) }
        assertEquals(1, calls.count { it == "confirm" })
    }

    @Test fun exactConfirmationMatchesAccount() {
        val confirm = sale.obj("confirm")
        val body = confirmation(sale.obj("revised"), confirm.str("request_key"), confirm.str("client_event_id"))
        assertEquals(CanonicalJsonSerializer.serialize(confirm.plain()), CanonicalJsonSerializer.serialize(body))
    }

    @Test fun disallowUnknownFieldsForeignScopeAndReadOnlyPosting() {
        val card = sale.obj("prior")
        assertFalse(AssistantSchema.Review(Json(card.properties + ("new" to StrictJsonBoolean(true)))))
        assertThrows(IllegalArgumentException::class.java) { session(false).prepare() }
        reply = { _, _ -> Json(enabled.properties + ("actor" to enabled.obj("company"))) }
        assertThrows(IllegalArgumentException::class.java) { session().open() }
        assertFalse("confirm" in calls)
    }

    @Test fun malformedReceiptsAndStaleAbsenceStayUnresolved() {
        val original = evidence(sale.obj("revised"), sale.obj("confirm").properties.mapValues { it.value.plain() },
            instant("2026-12-29T08:01:59Z"))
        val now = instant("2026-12-29T08:02:06Z")
        val lookup = sale.obj("lookup").str("lookup_id")
        val receipt = sale.obj("receipt")
        for ((key, value) in mapOf("total" to "172.00", "company_id" to actor, "payment_id" to receipt.str("invoice_id"),
            "posted_at" to "2026-12-29T08:01:58Z", "payload_digest" to receipt.str("review_digest"))) {
            val bad = Json(receipt.properties + (key to StrictJsonString(value)))
            assertThrows(IllegalArgumentException::class.java) { Reply(bad, now, now).outcome(original, lookup) }
        }
        val absent = sale.obj("absent")
        assertThrows(IllegalArgumentException::class.java) { Reply(absent, now, now).outcome(original, lookup) }
        assertThrows(IllegalArgumentException::class.java) { Reply(absent, now - 2000, now).outcome(original, uuid()) }
        assertEquals(absent, Reply(absent, now - 2000, now).outcome(original, lookup))
    }

    @Test fun exactArabicAndPersianInputWithoutRounding() {
        assertEquals("100.00", partialPayment("١٠٠٫٠٠", "168.00"))
        for (bad in listOf("٠", "١٦٨", "168.01", "167.999")) assertNull(partialPayment(bad, "168.00"))
        assertEquals("100.00", normalizeAmount("١٠٠٫٠", false))
        assertEquals("2.000001", normalizeAmount("۲٫۰۰۰۰۰۱", true))
        for (bad in listOf("1.001", "1,00", "-1", "1e2")) assertNull(normalizeAmount(bad, false))
    }

    @Test fun refreshNeverResolvesAnUnselectedChoice() {
        val choice = StrictJsonParser.parseObject(
            listOf(File(".."), File(".")).map { File(it, "contracts/assistant/v1/examples/other.json") }.first { it.exists() }.readText()
        ).obj("choice")
        val ordinary = reply
        reply = { path, input ->
            if (path == "turn") Json(choice.properties + sale.obj("prior").properties.filterKeys {
                it in listOf("operation_ref", "review_ref", "revision")
            }) else ordinary(path, input)
        }
        val machine = session()
        machine.prepare()
        val parent = machine.card!!
        assertThrows(IllegalArgumentException::class.java) { machine.revise(parent, mapOf("kind" to "refresh")) }
        assertTrue(machine.stale)
        assertSame(parent, machine.card)
        assertFalse("confirm" in calls)
    }

    @Test fun cancellationRaceKeepsVerifiedReceiptEvenAfterRestartWithAssistantOff() {
        val ordinary = reply
        reply = { path, input -> if (path == "cancel") sale.obj("receipt") else ordinary(path, input) }
        val machine = session()
        machine.prepare()
        machine.revise(machine.card!!, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
        machine.cancel(machine.card!!)
        assertEquals("committed", saved!!.str("terminal"))
        assertEquals("EX-2099", machine.card!!.str("invoice_number"))
        val restarted = AssistantSession(AssistantClient(transport, "https://example.invalid", company, actor,
            { bearer }, {}), recovery, "ILS", false, enabled = false)
        calls.clear()
        restarted.open()
        assertNull(restarted.card)
        assertTrue(calls.isEmpty())
        reply = { _, _ -> Json(sale.obj("rejected").properties + ("checked_at" to StrictJsonString("2026-12-29T08:02:00Z"))) }
        assertThrows(IllegalArgumentException::class.java) { restarted.lookup() }
        assertEquals("committed", saved!!.str("terminal"))
        reply = ordinary
        restarted.lookup()
        assertEquals("CASH-0086", restarted.card!!.str("payment_receipt_number"))
        restarted.done()
        assertEquals(listOf("status", "status"), calls)
        assertNull(saved)
    }

    @Test fun provenAbsenceOnlyAllowsDeliberateIdenticalRetry() {
        val ordinary = reply
        var first: Json? = null
        reply = { path, input ->
            when (path) {
                "confirm" -> {
                    if (first == null) { first = input; throw IOException() }
                    assertEquals(first, input)
                    ordinary("status", input)
                }
                "status" -> Json(sale.obj("absent").properties + input.properties +
                    ("checked_at" to StrictJsonString("2026-12-29T08:02:00Z")))
                else -> ordinary(path, input)
            }
        }
        val machine = session()
        machine.prepare()
        machine.revise(machine.card!!, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
        val review = machine.card!!
        assertThrows(IOException::class.java) { machine.confirm(review) }
        assertThrows(IllegalStateException::class.java) { machine.retry(review) }
        machine.lookup()
        assertEquals(1, calls.count { it == "confirm" })
        machine.retry(machine.retryReview!!)
        assertEquals(2, calls.count { it == "confirm" })
        assertEquals("committed", machine.card!!.str("state"))
    }

    @Test fun mismatchedCancellationReceiptCannotSeedRecovery() {
        val ordinary = reply
        reply = { path, input ->
            if (path == "cancel") Json(sale.obj("receipt").properties +
                ("payload_digest" to sale.obj("stale_confirm").require("payload_digest")))
            else ordinary(path, input)
        }
        val machine = session()
        machine.prepare()
        machine.revise(machine.card!!, sale.obj("edit").obj("change").pick("kind", "choice_ref"))
        assertThrows(IllegalArgumentException::class.java) { machine.cancel(machine.card!!) }
        assertNull(saved)
        assertTrue(machine.stale)
    }
}

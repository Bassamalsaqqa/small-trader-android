package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import com.example.ui.assistant.normalizeAmount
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
    private val headers = mapOf("Content-Type" to "application/json", "Cache-Control" to "private, no-store",
        "X-Assistant-Started-At" to "2026-12-29T08:02:00Z", "X-Assistant-Time" to "2026-12-29T08:02:00Z")
    private val calls = mutableListOf<String>()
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
            val path = request.path.substringAfterLast('/')
            assertEquals("/api/mobile/assistant/v1/companies/$company/$path", request.path)
            assertTrue(request.queryParams.isEmpty())
            calls += path
            val command = StrictJsonParser.parseObject(checkNotNull(request.body))
            if (path == "confirm" || path == "status") assertEquals(checkNotNull(saved).event(), command.event())
            return TransportResponse(200, headers, CanonicalJsonSerializer.serialize(reply(path, command).plain()))
        }
    }
    private fun session(write: Boolean = true) = AssistantSession(
        AssistantClient(transport, "https://example.invalid", company, actor, { "synthetic" }, {}),
        recovery, "ILS", write, { 0L }
    )
    private fun AssistantSession.prepare() {
        open()
        turn(sale.obj("turn").obj("input").pick("text", "kind"))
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
        val reopened = session()
        reopened.open()
        reopened.lookup()
        assertEquals("EX-2099", reopened.card!!.str("invoice_number"))
        assertEquals("CASH-0086", reopened.card!!.str("payment_receipt_number"))
        assertEquals(listOf("capabilities", "turn", "revise", "confirm", "status"), calls)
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
        assertEquals("100.00", normalizeAmount("١٠٠٫٠", false))
        assertEquals("2.000001", normalizeAmount("۲٫۰۰۰۰۰۱", true))
        for (bad in listOf("1.001", "1,00", "-1", "1e2")) assertNull(normalizeAmount(bad, false))
    }
}

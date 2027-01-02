package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import org.junit.Assert.*
import org.junit.Test

class CustomerHistoryTest {
    private val question = "قديش إلي عند أحمد؟ وآخر مرة متى دفعلي؟"
    private val enabled = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled")
    private val choices = clarificationExamples().obj("choices")
    private val chosen = choices.rows("choices").last()
    private val scope = enabled.pick("company", "actor")
    private val now = "2026-12-29T08:02:00Z"
    private var tick = 0L
    private var revision: Long? = 3L
    private var payment: String? = "2026-11-15"
    private var shopDay: String? = "2026-12-29"
    private var role = "customer"
    private var code: String? = chosen.str("code")
    private var ambiguous = false
    private var wrongName = false
    private var echo = true
    private var offerChoices = true
    private val calls = mutableListOf<TransportRequest>()
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            calls += request
            val body = StrictJsonParser.parseObject(checkNotNull(request.body))
            val headers = mutableMapOf("Content-Type" to "application/json", "Cache-Control" to "private, no-store",
                "X-Assistant-Started-At" to now, "X-Assistant-Time" to now)
            val reply = when {
                request.path.endsWith("/profiles/capabilities") -> {
                    if (offerChoices) headers["X-Assistant-Balance-Choices"] = "1"
                    if (echo) headers[HISTORY] = "1"
                    profileExample("capabilities")
                }
                request.path.endsWith("/statements/capabilities") -> {
                    headers["X-Assistant-Shop-Date"] = "2026-12-29"
                    recordJson(StrictJsonParser.parseObject(contractFile("statements/v1/examples.json"))
                        .rows("capabilities").first().obj("response").properties + scope)
                }
                request.path.endsWith("/profiles/ask") -> {
                    assertEquals(question, body.str("text"))
                    assertNull(request.headers["X-Assistant-Follow-Up"])
                    assertNull(body["context_ref"])
                    if (ambiguous && request.headers["X-Assistant-Balance-Choice"] == null) choices
                    else {
                        headers[HISTORY] = "1"
                        headers["X-Assistant-Balance-Role"] = role
                        shopDay?.let { headers["X-Assistant-Shop-Date"] = it }
                        payment?.let { headers["X-Assistant-Last-Payment"] = it }
                        code?.let { headers["X-Assistant-Customer-Code"] = it }
                        recordJson(StrictJsonParser.parseObject(contractFile("v1/examples/other.json"))
                            .obj("balance").properties + mapOf("record" to chosen.pick("id", "label"), "as_of" to now))
                    }
                }
                request.path.endsWith("/statements/read") -> {
                    assertEquals(chosen.str("id"), body.str("party_id"))
                    assertEquals(code, body.str("party_code"))
                    assertEquals("ILS", body.str("currency"))
                    assertEquals("2026-11-01", body.str("from"))
                    assertEquals("2026-11-30", body.str("to"))
                    val party = chosen.pick("id", "label")
                    recordJson(body.properties - "party_id" + scope + mapOf("kind" to "statement", "as_of" to now,
                        "timezone" to "Asia/Hebron", "total" to 0, "summary" to StrictJsonNull, "rows" to emptyList<String>(),
                        "party" to if (wrongName) party + ("label" to "Other customer") else party))
                }
                request.path.endsWith("/capabilities") -> enabled
                else -> error("No other request is permitted")
            }
            return TransportResponse(200, headers, CanonicalJsonSerializer.serialize(reply))
        }
    }
    private fun session(permissions: Set<String> = historyPermissions + "customers.statement.view"): AssistantSession {
        val api = AssistantClient(transport, "https://example.invalid", enabled.obj("company").str("id"),
            enabled.obj("actor").str("id"), { "fixture" }, {})
        return AssistantSession(api, object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("Unexpected mutation")
        }, "ILS", true, profilesEnabled = true, balanceChoicesEnabled = true, statementsEnabled = true,
            recordPermissions = permissions, balanceAccess = { revision }, elapsed = { tick }).also { it.open() }
    }

    @Test fun palestinianArabicHistoryBindsChoiceAndRefreshesCalendarWithoutSending() {
        ambiguous = true
        val s = session()
        s.ask(question)
        val options = checkNotNull(s.balanceList)
        s.chooseBalance(options, options.options.last())
        val asks = calls.filter { it.path.endsWith("/ask") }
        assertEquals(2, asks.size)
        assertTrue(asks.all { it.headers[HISTORY] == "1" })
        assertNotEquals(asks.first().body, asks.last().body)
        assertEquals(chosen.str("token"), asks.last().headers["X-Assistant-Balance-Choice"])
        val turn = checkNotNull(s.history)
        assertEquals(payment, turn.payment)
        s.previousCustomerMonth(turn)
        assertEquals(chosen.str("id"), s.statements.partyId)
        assertNotNull(s.statements.result)
        assertTrue(turn.current(turn.deadline - 1, revision))
        assertFalse(turn.current(turn.deadline, revision))
        assertFalse(turn.current(tick, null))
        assertTrue(calls.takeLast(2).first().path.endsWith("/statements/capabilities"))
        assertNull(s.history)
        assertThrows(IllegalStateException::class.java) { s.previousCustomerMonth(turn) }
    }

    @Test fun noDateIsNotNoneAndOnlyAnAuthorizedCustomerCanBind() {
        payment = null
        assertThrows(IllegalArgumentException::class.java) { session().ask(question) }
        payment = "2026-02-29"
        assertThrows(IllegalArgumentException::class.java) { session().ask(question) }
        payment = "2026-12-30"
        assertThrows(IllegalArgumentException::class.java) { session().ask(question) }
        payment = "none"
        shopDay = null
        assertThrows(IllegalArgumentException::class.java) { session().ask(question) }
        shopDay = "2026-12-29"
        role = "vendor"
        assertThrows(IllegalArgumentException::class.java) { session().ask(question) }
        role = "customer"
        code = "%00"
        val s = session()
        s.ask(question)
        assertEquals("none", s.history?.payment)
        s.previousCustomerMonth(checkNotNull(s.history))
        assertEquals("", s.statements.query?.code)
        assertNull(s.statements.partyId)
        assertFalse(calls.any { it.path.endsWith("/read") })
    }

    @Test fun historyWithoutChoicesAcceptsOnlyADirectCustomerAnswer() {
        offerChoices = false
        val s = session()
        s.ask(question)
        assertEquals(payment, s.history?.payment)
        assertEquals("1", calls.last().headers[HISTORY])
        assertNull(calls.last().headers["X-Assistant-Balance-Choices"])
    }

    @Test fun legacyAndRestrictedClientsIgnoreUnsolicitedHistory() {
        session(historyPermissions - "money.receipt.view").apply { ask(question); assertNull(history) }
        assertFalse(calls.any { HISTORY in it.headers })
        echo = false
        session().apply { ask(question); assertNull(history) }
        assertNull(calls.last().headers[HISTORY])
    }

    @Test fun changedDirectoryExpiredHiddenOrRenamedCustomerCannotContinue() {
        val s = session()
        s.ask(question)
        revision = 4L
        assertThrows(AssistantFailure::class.java) { s.previousCustomerMonth(checkNotNull(s.history)) }
        s.ask(question)
        tick += HISTORY_DURATION
        assertThrows(AssistantFailure::class.java) { s.previousCustomerMonth(checkNotNull(s.history)) }
        s.ask(question)
        val old = checkNotNull(s.history)
        s.abandonSalesRead()
        assertThrows(IllegalStateException::class.java) { s.previousCustomerMonth(old) }
        wrongName = true
        s.ask(question)
        assertThrows(IllegalArgumentException::class.java) { s.previousCustomerMonth(checkNotNull(s.history)) }
        assertNull(s.statements.result)
    }

    @Test fun explicitCorrectionNeverInheritsThePreviousCustomer() {
        val s = session()
        s.ask(question)
        s.previousCustomerMonth(checkNotNull(s.history), changeCustomer = true)
        assertNull(s.statements.partyId)
        assertEquals("", s.statements.query?.code)
        assertEquals(HistoryAction.STATEMENT, historyAction("طيب ابعتله كشف الشهر الماضي."))
        assertEquals(HistoryAction.CORRECT, historyAction("لا استنى، قصدي أحمد تبع المكتبة."))
        assertEquals(HistoryAction.READ_ONLY, historyAction("خلص بس ورجيني الكشف بدون ما تبعته."))
        assertNull(historyAction("أرسل الآن"))
        assertEquals("2024-02-29", previousStatement("2024-03-10", "C", "ILS").to)
        assertEquals("2025-12-01", previousStatement("2026-01-01", "C", "ILS").from)
        assertEquals("%20", customerCode("%2520"))
        assertNull(customerCode("%EF%BB%BF"))
    }
}

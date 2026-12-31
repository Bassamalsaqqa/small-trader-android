package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.http.OkHttpTransport
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.TimeUnit

internal fun clarificationExamples() = StrictJsonParser.parseObject(contractFile("clarifications/v1/examples.json"))

class AssistantClarificationTest {
    private val examples = clarificationExamples()
    private val sale = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json"))
    private val enabled = sale.obj("enabled")
    private val question = examples.obj("ask").str("text")
    private val server = MockWebServer().apply { start() }
    private val origin = "http://127.0.0.1:" + server.port
    private val api = AssistantClient(OkHttpTransport(origin, true), origin, enabled.obj("company").str("id"),
        enabled.obj("actor").str("id"), { "1|synthetic_test_device_token_for_loopback" }, {})
    private var now = 0L
    private val grants = setOf("ai.assistant.use", "customers.view", "reports.sales.view", "vendors.view",
        "vendors.statement.view", "reports.purchases.view", "purchasing.cost.view", "ai.sales.use", "sales.invoice.view",
        "sales.invoice.create", "sales.invoice.edit_draft", "sales.invoice.post", "sales.invoice.change_price")
    private class Memory : Recovery {
        var saved: Json? = null
        override fun read() = saved
        override fun replace(expected: Json?, next: Json?) {
            check(saved == expected)
            saved = next
        }
    }
    private val cash = Memory()
    private val records = Memory()
    private val draft = Memory()
    private fun response(card: Json) = MockResponse().setHeader("Content-Type", "application/json")
        .setHeader("Cache-Control", "private, no-store")
        .setHeader("X-Assistant-Started-At", "2026-12-29T08:02:00Z")
        .setHeader("X-Assistant-Time", "2026-12-29T08:02:00Z").setBody(Canonical.serialize(card))
    private fun take() = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
    @After fun close() = server.shutdown()

    private fun balance(echo: String = "1", permissions: Set<String> = grants, access: (String) -> Long? = { 0L }): AssistantSession {
        server.enqueue(response(enabled))
        server.enqueue(response(profileExample("capabilities")).setHeader("X-Assistant-Balance-Choices", echo))
        return AssistantSession(api, cash, "ILS", true, profilesEnabled = true, balanceChoicesEnabled = true,
            recordPermissions = permissions, balanceAccess = access, elapsed = { now }).also { it.open() }
    }

    private fun answer(choice: Json) = recordJson(StrictJsonParser.parseObject(contractFile("v1/examples/other.json"))
        .obj("balance").properties + mapOf("record" to choice.pick("id", "label"), "as_of" to "2026-12-29T08:02:00Z"))

    @Test fun deliberateSelectionRepeatsOnlyTheSameQuestionWithFreshKey() {
        val session = balance()
        val card = examples.obj("choices")
        server.enqueue(response(card))
        session.ask(question)
        val list = checkNotNull(session.balanceList)
        assertNull(session.card)
        assertEquals(3, server.requestCount)
        val chosen = card.rows("choices").last()
        server.enqueue(response(answer(chosen)))
        session.chooseBalance(list, list.options.last())
        assertEquals(chosen.str("id"), session.card!!.obj("record").str("id"))
        assertEquals(list.role, session.balanceRole)
        session.abandonSalesRead()
        assertNull(session.balanceRole)
        assertNull(session.card)
        assertNull(session.prompt)
        assertNull(session.balanceList)
        assertThrows(IllegalStateException::class.java) { session.chooseBalance(list, list.options.last()) }
        assertNull(take().getHeader("X-Assistant-Balance-Choices"))
        assertEquals("1", take().getHeader("X-Assistant-Balance-Choices"))
        val first = take()
        val next = take()
        val keys = listOf(first, next).map {
            assertTrue(it.path!!.endsWith("/profiles/ask"))
            assertEquals("1", it.getHeader("X-Assistant-Balance-Choices"))
            assertNull(it.getHeader("X-Assistant-Follow-Up"))
            val body = StrictJsonParser.parseObject(it.body.readUtf8())
            assertEquals(question, body.str("text"))
            body.str("request_key")
        }
        assertNotEquals(keys.first(), keys.last())
        assertNull(first.getHeader("X-Assistant-Balance-Choice"))
        assertEquals(chosen.str("token"), next.getHeader("X-Assistant-Balance-Choice"))
    }

    @Test fun noFallbackAfterExpiryCancellationWrongIdentityOrRepeatedChoices() {
        val choices = examples.obj("choices")
        for (mode in listOf("expired", "cancelled", "wrong", "repeat")) {
            val session = balance()
            server.enqueue(response(choices))
            session.ask(question)
            val list = checkNotNull(session.balanceList)
            val count = server.requestCount
            when (mode) {
                "expired" -> now += 300_000
                "cancelled" -> session.discardBalanceList()
                "wrong" -> server.enqueue(response(answer(choices.rows("choices").last())))
                else -> server.enqueue(response(choices))
            }
            assertThrows(Exception::class.java) { session.chooseBalance(list, list.options.first()) }
            assertNull(session.card)
            assertNull(session.balanceList)
            assertEquals(count + if (mode in listOf("expired", "cancelled")) 0 else 1, server.requestCount)
        }
    }

    @Test fun directAndSelectedBalancesKeepOnlyTheirOwnDirectoryInBothLanguages() {
        val row = examples.obj("choices").rows("choices").first()
        val result = answer(row)
        for ((role, questions) in mapOf("customer" to listOf("Balance for customer Ahmad", "كم رصيد الزبون أحمد"),
            "vendor" to listOf("Balance for supplier Ahmad", "كم رصيد المورد أحمد"))) {
            val access = if (role == "customer") BalanceAccess(2, null) else BalanceAccess(null, 2)
            for (text in questions) for (selected in listOf(false, true)) {
                val session = balance { if (it == role) 2L else null }
                val reply = response(result)
                if (!selected) reply.setHeader("X-Assistant-Balance-Role", role)
                server.enqueue(reply)
                if (selected) session.turn(mapOf("kind" to "text", "text" to text), row.str("id"), role)
                else session.ask(text)
                assertEquals(result, session.card)
                assertEquals(role, session.balanceRole)
                assertNull(session.checkBalanceAccess(access, access))
                assertEquals(result, session.card)
                val changed = if (selected) BalanceAccess(null, null) else BalanceAccess(3, 3)
                assertEquals("RESELECT_BALANCE", session.checkBalanceAccess(access, changed))
                assertNull(session.card)
                assertNull(session.balanceRole)
            }
        }
    }

    @Test fun unverifiedOrConflictingRoleCannotBypassDirectoryChecks() {
        val row = examples.obj("choices").rows("choices").first()
        val result = answer(row)
        val input = mapOf("kind" to "text", "text" to question)
        for (role in listOf("vendor", "customer, vendor", "unknown")) {
            val session = balance()
            server.enqueue(response(result).setHeader("X-Assistant-Balance-Role", role))
            assertThrows(IllegalArgumentException::class.java) { session.turn(input, row.str("id"), "customer") }
            assertNull(session.card)
        }
        val session = balance()
        server.enqueue(response(result))
        session.ask(question)
        assertNull(session.balanceRole)
        assertEquals("SELECT_BALANCE_RECORD", session.checkBalanceAccess(BalanceAccess(1, null), BalanceAccess(1, null)))
        assertNull(session.card)
        server.enqueue(response(result))
        assertThrows(IllegalArgumentException::class.java) {
            session.turn(input, examples.obj("choices").rows("choices").last().str("id"), "customer")
        }
        assertNull(session.card)
    }

    @Test fun selectedRoleSurvivesUnrelatedRevocationOnly() {
        val initial = BalanceAccess(1, 2)
        assertTrue(initial.permits("customer", BalanceAccess(1, null)))
        assertTrue(initial.permits("vendor", BalanceAccess(null, 2)))
        assertFalse(initial.permits("customer", BalanceAccess(null, 2)))
        assertFalse(initial.permits("vendor", BalanceAccess(1, 3)))
        assertFalse(initial.permits(null, BalanceAccess(null, 2)))
    }

    @Test fun changedDirectoryBlocksPendingSelectionAndDiscardsInFlightAnswer() {
        val choices = examples.obj("choices")
        for (during in listOf(false, true)) {
            var revision: Long? = 1L
            var calls = 0
            val session = balance { role ->
                if (role == "customer" && during && ++calls == 4) revision = 2L
                revision
            }
            server.enqueue(response(choices))
            session.ask(question)
            val list = checkNotNull(session.balanceList)
            val count = server.requestCount
            if (during) server.enqueue(response(answer(choices.rows("choices").first()))) else revision = null
            assertEquals("RESELECT_BALANCE", assertThrows(AssistantFailure::class.java) {
                session.chooseBalance(list, list.options.first())
            }.code)
            assertEquals(count + if (during) 1 else 0, server.requestCount)
            assertNull(session.card)
            assertNull(session.balanceList)
        }
    }

    @Test fun onlyVerifiedChoiceRefusalAllowsNewDiscovery() {
        for ((status, scoped) in listOf(403 to true, 401 to false, 403 to false)) {
            val machine = balance()
            server.enqueue(response(examples.obj("choices")))
            machine.ask(question)
            val list = checkNotNull(machine.balanceList)
            val denial = recordJson(mapOf("protocol_version" to 1, "kind" to "exception", "code" to "DENIED_WITHOUT_DATA"))
            server.enqueue((if (scoped) response(denial) else MockResponse()).setResponseCode(status))
            assertEquals(if (scoped) "RESELECT_BALANCE" else "DENIED", assertThrows(AssistantFailure::class.java) {
                machine.chooseBalance(list, list.options.first())
            }.code)
            assertNull(machine.card)
            assertNull(machine.balanceList)
        }
    }

    @Test fun locallyExpiredSwitchRequiresRefreshWithoutSending() {
        val session = partial()
        now += 86_400_000L
        val count = server.requestCount
        assertEquals("STALE_REVIEW", assertThrows(AssistantFailure::class.java) {
            session.switchToCredit(checkNotNull(session.card))
        }.code)
        assertTrue(session.stale)
        assertFalse(session.canSwitch)
        assertFalse(session.uncertainSwitch)
        assertEquals(count, server.requestCount)
    }

    @Test fun missingEchoOrMissingRoleGrantCannotDisplayChoices() {
        for (session in listOf(balance("0"), balance(permissions = grants - "customers.view"))) {
            server.enqueue(response(examples.obj("choices")))
            assertThrows(IllegalArgumentException::class.java) { session.ask(question) }
            assertNull(session.balanceList)
            assertNull(session.card)
        }
    }

    private fun partial(echo: String = "1"): AssistantSession {
        server.enqueue(response(enabled).setHeader("X-Assistant-Sale-Handoff", echo))
        server.enqueue(response(StrictJsonParser.parseObject(contractFile("workflows/v1/examples.json"))
            .rows("capabilities").first().obj("response")))
        server.enqueue(response(recordExamples().rows("capabilities").first().obj("response")))
        server.enqueue(response(sale.obj("revised")))
        val machine = AssistantSession(api, cash, "ILS", true, workflowsEnabled = true, recordsEnabled = true,
            draftsEnabled = true, recordStore = records, draftStore = draft, postingEnabled = true,
            postingScope = PostingScope("walk-in", "warehouse", "MAIN"), recordPermissions = grants,
            recordPricePermission = true, handoffEnabled = true, elapsed = { now })
        machine.open()
        machine.turn(sale.obj("turn").obj("input").pick("kind", "text"))
        assertEquals("1", take().getHeader("X-Assistant-Sale-Handoff"))
        repeat(3) { assertNull(take().getHeader("X-Assistant-Sale-Handoff")) }
        return machine
    }

    @Test fun lostSwitchRetriesIdenticallyAndStopsAtAnUnsavedDraft() {
        val machine = partial()
        val original = checkNotNull(machine.card)
        assertTrue(machine.canSwitch)
        server.enqueue(MockResponse().setResponseCode(503))
        assertThrows(Exception::class.java) { machine.switchToCredit(original) }
        assertTrue(machine.uncertainSwitch)
        assertThrows(IllegalStateException::class.java) { machine.confirm(original) }
        assertThrows(IllegalStateException::class.java) { machine.cancel(original) }
        assertThrows(IllegalStateException::class.java) { machine.revise(original, mapOf("kind" to "refresh")) }
        server.enqueue(response(examples.obj("draft")).setHeader("X-Assistant-Shop-Date", "2026-12-29"))
        machine.switchToCredit(original)
        val requests = List(2) {
            val call = take()
            assertTrue(call.path!!.endsWith("/sale-handoff"))
            assertEquals("1", call.getHeader("X-Assistant-Sale-Handoff"))
            StrictJsonParser.parseObject(call.body.readUtf8())
        }
        assertEquals(requests.first(), requests.last())
        assertEquals(original.str("review_digest"), requests.first().str("review_digest"))
        assertEquals(original.parent(), requests.first().parent())
        assertEquals(6, server.requestCount)
        assertNull(machine.card)
        assertFalse(machine.uncertainSwitch)
        assertEquals(examples.obj("draft"), machine.recordState.card)
        assertThrows(IllegalStateException::class.java) { machine.confirm(original) }
        assertNull(cash.saved)
        assertNull(records.saved)
        assertNull(draft.saved)
    }

    @Test fun competingCashApprovalShowsOnlyItsOriginalReceipt() {
        val machine = partial()
        server.enqueue(response(sale.obj("receipt")).setHeader("X-Assistant-Document-Status", "posted"))
        machine.switchToCredit(checkNotNull(machine.card))
        assertEquals(sale.obj("receipt"), machine.card)
        assertEquals(DocumentStatus.Posted, machine.documentStatus)
        assertNull(machine.recordState.card)
        assertEquals(5, server.requestCount)
    }

    @Test fun noSwitchWithoutEchoAndNoSilentlyRepricedBasket() {
        val disabled = partial("0")
        assertFalse(disabled.canSwitch)
        assertThrows(IllegalStateException::class.java) { disabled.switchToCredit(checkNotNull(disabled.card)) }
        val source = sale.obj("revised")
        val review = examples.obj("draft")
        val terms = review.obj("terms")
        val lines = terms.rows("lines")
        val wrongUnit = recordJson(lines.first().properties + ("unit" to lines.last().obj("unit")))
        for (changed in listOf(recordJson(terms.properties + ("total" to "169.00")),
            recordJson(terms.properties + ("lines" to lines.reversed())),
            recordJson(terms.properties + ("customer" to terms.obj("warehouse"))),
            recordJson(terms.properties + ("lines" to (listOf(wrongUnit) + lines.drop(1)))))) {
            assertThrows(IllegalArgumentException::class.java) {
                recordJson(review.properties + ("terms" to changed)).verifyHandoff(source)
            }
        }
    }
}

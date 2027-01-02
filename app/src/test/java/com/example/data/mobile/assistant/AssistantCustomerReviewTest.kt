package com.example.data.mobile.assistant

import com.example.data.mobile.assistant.ReviewFixture.entries
import com.example.data.mobile.assistant.ReviewFixture.grants
import com.example.data.mobile.assistant.ReviewFixture.id
import com.example.data.mobile.assistant.ReviewFixture.page
import com.example.data.mobile.assistant.ReviewFixture.query
import com.example.data.mobile.assistant.ReviewFixture.response
import com.example.data.mobile.assistant.ReviewFixture.state
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.merchantread.*
import java.math.BigDecimal.ZERO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

internal object ReviewFixture {
    val page = StrictJsonParser.parseObject(contractFile("statements/v1/examples.json")).rows("read").first().obj("response")
    val id = page.obj("party").str("id")
    val query = StatementQuery("customers.statement", "C-001", "ILS", "2024-01-01", "2024-12-31")
    val state = StatementState(metrics = listOf(query.metric), query = query, result = page, partyId = id)
    val grants = setOf("ai.assistant.use", "customers.view", "customers.statement.view", "reports.sales.view", "sales.statement.view")
    val entries = page.rows("rows").map {
        CustomerStatementEntry(it.str("date"), it.str("type"), it.str("number"), null, "", it.dec("debit"), it.dec("credit"), it.dec("balance"))
    } + CustomerStatementEntry("2024-12-31", "payment", "DOC-006", null, "", "0.00".toBigDecimal(), "5.00".toBigDecimal(), "-9.75".toBigDecimal())

    fun response(customer: String = id, from: String? = query.from, to: String? = query.to,
                         currency: String = "ILS", name: String = "Sample Customer", rows: List<CustomerStatementEntry> = entries): CustomerStatementResponse {
        val totals = page.obj("summary")
        val ledger = CustomerStatementCurrencySummary(currency, totals.dec("opening"), totals.dec("closing"),
            totals.dec("debits"), totals.dec("credits"), rows, CustomerStatementAging(ZERO, ZERO, ZERO, ZERO, ZERO, ZERO))
        return CustomerStatementResponse(ServerUlid.parse(customer), name, from, to, mapOf(currency to ledger))
    }

    fun jodState() = state.copy(currency = "JOD", query = query.copy(currency = "JOD"),
        result = recordJson(page.properties + ("currency" to "JOD")))

    fun jodWire(rows: List<CustomerStatementEntry> = jodEntries(), totals: Json = page.obj("summary")): CustomerStatementResponse {
        fun amount(field: String) = totals.dec(field).setScale(3).toPlainString()
        val amounts = listOf("current", "days_1_30", "days_31_60", "days_61_90", "days_90_plus", "total")
        val ledger = mapOf("currency" to "JOD", "opening_balance" to amount("opening"), "closing_balance" to amount("closing"),
            "total_debits" to amount("debits"), "total_credits" to amount("credits"), "aging" to amounts.associateWith { "0.000" },
            "entries" to rows.map { row ->
                mapOf("number" to row.number, "date" to row.date, "type" to row.type, "description" to row.description,
                    "reference" to row.reference, "debit" to row.debit.toPlainString(), "credit" to row.credit.toPlainString(),
                    "balance" to row.balance.toPlainString())
            })
        return CustomerStatementResponse.fromStrictJson(recordJson(mapOf("customer_id" to id, "customer_name" to page.obj("party").str("label"),
            "from_date" to query.from, "to_date" to query.to, "currencies" to mapOf("JOD" to ledger))))
    }

    fun jodEntries() = entries.map { it.copy(debit = it.debit.setScale(3), credit = it.credit.setScale(3), balance = it.balance.setScale(3)) }

    fun multipleCurrencies(): CustomerStatementResponse {
        val ils = response()
        val usd = response(currency = "USD", rows = listOf(entries.first().copy(number = "USD-ONLY")))
        return CustomerStatementResponse(ils.customerId, ils.customerName, ils.fromDate, ils.toDate, usd.currencies + ils.currencies)
    }
}

class AssistantCustomerReviewTest {
    @Test fun exactThreePlaceJodPaymentMatchesTwoPlaceSummary() = runBlocking {
        val original = ReviewFixture.jodEntries()
        val payment = "12.750".toBigDecimal()
        val rows = original.dropLast(1) + original.last().copy(credit = payment, balance = "-17.500".toBigDecimal())
        val totals = page.obj("summary")
        val summary = recordJson(totals.properties + mapOf("closing" to "-17.50",
            "credits" to (totals.dec("credits") + "7.75".toBigDecimal()).toPlainString()))
        val selected = ReviewFixture.jodState()
        val state = selected.copy(result = recordJson(selected.result!!.properties + ("summary" to summary)))
        val review = state.readCustomerReview { _, _, _ -> Result.success(ReviewFixture.jodWire(rows, summary)) }
        assertEquals(payment, review.ledger.entries.last().credit)
    }

    @Test fun jodRequiresAnExactAmountEvenWhenLedgerBalances() {
        val rows = ReviewFixture.jodEntries()
        val state = ReviewFixture.jodState()
        val value = runBlocking { state.readCustomerReview { _, _, _ -> Result.success(ReviewFixture.jodWire(rows)) } }
        assertEquals(rows, value.ledger.entries)
        val fraction = "0.001".toBigDecimal()
        val bad = rows.dropLast(2) + rows[4].copy(credit = rows[4].credit - fraction, balance = rows[4].balance + fraction) +
            rows.last().copy(credit = rows.last().credit + fraction)
        assertThrows(ArithmeticException::class.java) {
            runBlocking { state.readCustomerReview { _, _, _ -> Result.success(ReviewFixture.jodWire(bad)) } }
        }
    }

    @Test fun needsBothSetsOfGrantsAndAnActiveCustomerPage() {
        assertTrue(state.canReviewCustomer(grants))
        grants.forEach { assertFalse(state.canReviewCustomer(grants - it)) }
        assertFalse(state.reset().canReviewCustomer(grants))
        assertFalse(state.copy(metrics = emptyList()).canReviewCustomer(grants))
        assertFalse(state.copy(query = query.copy(metric = "vendors.statement")).canReviewCustomer(grants))
    }

    @Test fun usesExactCustomerAndPeriodForTheWholeLedger() = runBlocking {
        val result = state.readCustomerReview { customer, from, to ->
            assertEquals(listOf(id, query.from, query.to), listOf(customer, from, to))
            Result.success(ReviewFixture.multipleCurrencies())
        }
        assertEquals("ILS", result.ledger.currency)
        assertEquals("DOC-006", result.ledger.entries.last().number)
    }

    @Test fun refusesScopeChangesStalePagesAndIncorrectRunningBalances() {
        for (bad in listOf(response(customer = page.obj("actor").str("id")), response(from = null), response(to = null),
            response(currency = "USD"), response(name = "Customer\u202eX"),
            response(rows = entries.dropLast(1) + entries.last().copy(number = "INV-\u202e990")),
            response(rows = entries.dropLast(1) + entries.last().copy(type = "salary_payment")),
            response(rows = entries.dropLast(1)),
            response(rows = entries + entries.last().copy(number = "POST-REVIEW")),
            response(rows = listOf(entries.first().copy(number = "OTHER")) + entries.drop(1)),
            response(rows = entries.dropLast(1) + entries.last().copy(balance = ZERO)),
            response(rows = entries.dropLast(1) + entries.last().copy(date = "2025-01-01")))) {
            assertThrows(RuntimeException::class.java) { runBlocking { state.readCustomerReview { _, _, _ -> Result.success(bad) } } }
        }
    }
}

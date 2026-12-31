package com.example.data.mobile.assistant

import com.example.data.mobile.merchantread.CustomerStatementCurrencySummary
import com.example.data.mobile.merchantread.CustomerStatementResponse
import java.math.BigDecimal

private val customerEntries = setOf("invoice", "return", "payment", "opening_balance", "reversal", "payment_reversal", "currency_allocation")

private fun BigDecimal.statementAmount() = scale() in 0..3 &&
    setScale(2, java.math.RoundingMode.UNNECESSARY).precision() <= 16

internal class ReviewedStatement(val name: String, val ledger: CustomerStatementCurrencySummary)

internal fun StatementState.canReviewCustomer(grants: Set<String>): Boolean =
    query?.metric == "customers.statement" && query.metric in metrics && query.metric in statementMetrics(grants) &&
        "sales.statement.view" in grants && result?.get("summary") is Json && partyId != null

// The ordinary merchant endpoint returns all currencies. Retain only the requested ledger,
// and require a new Assistant read if the page or period totals changed during handoff.
internal suspend fun StatementState.readCustomerReview(
    read: suspend (String, String, String) -> Result<CustomerStatementResponse>
): ReviewedStatement {
    val selection = checkNotNull(query)
    val page = checkNotNull(result)
    val id = checkNotNull(partyId)
    check(selection.metric == "customers.statement" && page.str("metric") == selection.metric)
    check(page.obj("party").str("id") == id && page.str("party_code") == selection.code)
    check(page.str("currency") == selection.currency && page.str("from") == selection.from && page.str("to") == selection.to)
    val totals = page.obj("summary")
    val response = read(id, selection.from, selection.to).getOrThrow()
    check(response.customerId.value == id && response.fromDate == selection.from && response.toDate == selection.to)
    check(response.customerName.reportText(200))
    val ledger = response.currencies.getValue(selection.currency)
    check(listOf(ledger.openingBalance, ledger.closingBalance, ledger.totalDebits, ledger.totalCredits).all { it.statementAmount() })
    check(ledger.currency == selection.currency && ledger.entries.size == page.require("total").asInt())
    check(ledger.openingBalance.compareTo(totals.dec("opening")) == 0 && ledger.closingBalance.compareTo(totals.dec("closing")) == 0)
    check(ledger.totalDebits.compareTo(totals.dec("debits")) == 0 && ledger.totalCredits.compareTo(totals.dec("credits")) == 0)
    var date = selection.from
    var debit = BigDecimal.ZERO
    var credit = BigDecimal.ZERO
    for (entry in ledger.entries) {
        check(entry.type in customerEntries && entry.number.reportText(120))
        check(entry.debit.statementAmount() && entry.debit.signum() >= 0 &&
            entry.credit.statementAmount() && entry.credit.signum() >= 0 && entry.balance.statementAmount())
        check(entry.date in date..selection.to)
        date = entry.date
        debit += entry.debit
        credit += entry.credit
        check(entry.balance.compareTo(ledger.openingBalance + debit - credit) == 0)
    }
    check(debit.compareTo(ledger.totalDebits) == 0 && credit.compareTo(ledger.totalCredits) == 0)
    check(ledger.closingBalance.compareTo(ledger.openingBalance + debit - credit) == 0)
    val offset = (page.require("page").asInt() - 1) * 5
    page.rows("rows").forEachIndexed { index, row ->
        val entry = ledger.entries[offset + index]
        check(entry.date == row.str("date") && entry.number == row.str("number") && entry.type == row.str("type"))
        check(entry.debit.compareTo(row.dec("debit")) == 0 && entry.credit.compareTo(row.dec("credit")) == 0 &&
            entry.balance.compareTo(row.dec("balance")) == 0)
    }
    return ReviewedStatement(response.customerName, ledger)
}

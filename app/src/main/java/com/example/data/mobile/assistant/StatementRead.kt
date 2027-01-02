package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonNull
import java.math.BigDecimal
import java.util.Currency
import java.util.TimeZone

internal fun statementMetrics(grants: Set<String>): List<String> = buildList {
    if ("ai.assistant.use" !in grants) return@buildList
    if (grants.containsAll(listOf("reports.sales.view", "customers.view", "customers.statement.view"))) add("customers.statement")
    if (grants.containsAll(listOf("reports.purchases.view", "vendors.view", "vendors.statement.view", "purchasing.cost.view"))) add("vendors.statement")
}

internal data class StatementQuery(val metric: String, val code: String, val currency: String, val from: String, val to: String) {
    fun request(page: Int, party: String?, key: String): Body {
        require(code == code.trim() && (page == 1 || party != null))
        Currency.getInstance(currency)
        require(businessDay(to) - businessDay(from) in 0L until 366L * DAY)
        val staff = metric == PAYROLL_STATEMENT
        if (staff) require(code.reportText(32))
        return mapOf((if (staff) "staff_report_version" else "statement_version") to 1, "request_key" to key, "metric" to metric, "party_code" to code,
            "party_id" to (party ?: StrictJsonNull), "currency" to currency, "from" to from, "to" to to, "page" to page)
    }
}

private const val DAY = 86400000L
// Business dates may predate the supported range of authentication timestamps.
internal fun businessDay(value: String): Long {
    require(value.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
    val (year, month, date) = value.split('-').map(String::toInt)
    require(year > 0)
    return java.util.GregorianCalendar(TimeZone.getTimeZone("UTC"), java.util.Locale.ROOT).apply {
        gregorianChange = java.util.Date(Long.MIN_VALUE)
        isLenient = false
        clear()
        set(year, month - 1, date)
    }.timeInMillis
}

internal fun Json.verifyStatement(request: Json, started: Long, observed: Long) {
    require(Statement.Read.request(request) && Statement.Read.response(this))
    for (field in request.properties.keys - "party_id") require(this[field] == request[field])
    val party = obj("party").str("id")
    require(setOf(party, obj("company").str("id"), obj("actor").str("id")).size == 3)
    request.optional("party_id")?.let { require(it == party) }
    val time = instant(str("as_of"))
    require(time in started..observed)
    val zone = str("timezone")
    require(zone in TimeZone.getAvailableIDs())
    val local = time + TimeZone.getTimeZone(zone).getOffset(time)
    require(businessDay(str("to")) <= local)
    val rows = rows("rows")
    val total = require("total").asInt()
    val offset = (require("page").asInt() - 1) * 5
    require(rows.size == (total - offset).coerceIn(0, 5))
    if (this["summary"] === StrictJsonNull) {
        require(total == 0 && rows.isEmpty())
        return
    }
    val summary = obj("summary")
    val customer = str("metric") == "customers.statement"
    fun delta(debit: BigDecimal, credit: BigDecimal) = if (customer) debit - credit else credit - debit
    val closing = summary.dec("closing")
    require(closing == summary.dec("opening") + delta(summary.dec("debits"), summary.dec("credits")))
    var balance = summary.dec("opening").takeIf { offset == 0 }
    var previous = businessDay(str("from"))
    for (row in rows) {
        val date = businessDay(row.str("date"))
        require(date in previous..businessDay(str("to")) && row.str("number") == row.str("number").trim())
        previous = date
        balance?.let { require(it + delta(row.dec("debit"), row.dec("credit")) == row.dec("balance")) }
        balance = row.dec("balance")
    }
    if (offset + rows.size == total && balance != null) require(balance == closing)
    for (field in listOf("debit", "credit")) {
        val sum = rows.fold(BigDecimal.ZERO) { acc, row -> acc + row.dec(field) }
        val full = summary.dec(field + "s")
        require(if (rows.size == total) sum.compareTo(full) == 0 else sum <= full)
    }
}

internal data class StatementState(
    val currency: String = "",
    val metrics: List<String> = emptyList(),
    val query: StatementQuery? = null,
    val result: Json? = null,
    val partyId: String? = null,
    val employeeLabel: String? = null,
    val staffScope: Json? = null,
    val search: Json? = null,
    val history: CustomerHistory? = null
) {
    fun begin(next: StatementQuery, page: Int): StatementState {
        val prior = result?.takeIf { query == next }
        if (page != 1) check(prior != null && kotlin.math.abs(prior.require("page").asInt() - page) == 1)
        val keep = query == next || (next.metric == PAYROLL_STATEMENT && query?.metric == next.metric && query.code == next.code)
        return copy(query = next, result = null, history = history.takeIf { keep }, partyId = partyId.takeIf { keep },
            employeeLabel = employeeLabel.takeIf { keep }, search = null)
    }

    fun reset() = StatementState(currency, metrics, staffScope = staffScope)
}

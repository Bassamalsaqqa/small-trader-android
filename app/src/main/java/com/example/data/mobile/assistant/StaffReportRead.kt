package com.example.data.mobile.assistant

import java.util.TimeZone

internal const val PAYROLL_STATEMENT = "payroll.statement"

internal fun canReadPayroll(grants: Set<String>) = grants.containsAll(
    listOf("ai.assistant.use", "employees.view", "payroll.salary.view", "reports.payroll.view")
)

internal fun String.reportText(limit: Int, minimum: Int = 1) =
    codePointCount(0, length) in minimum..limit && isNotBlank() && trim() == this &&
        !forbiddenIdentityCharacters.containsMatchIn(this)

private fun compareCodes(left: String, right: String): Int {
    var index = 0
    while (index < left.length && index < right.length) {
        val point = left.codePointAt(index)
        val difference = point.compareTo(right.codePointAt(index))
        if (difference != 0) return difference
        index += Character.charCount(point)
    }
    return left.length.compareTo(right.length)
}

internal fun Json.verifyStaffScope(discovery: Json) {
    require(discovery.strings("metrics") == listOf(PAYROLL_STATEMENT))
    require(this["company"] == discovery["company"] && this["actor"] == discovery["actor"])
}

internal fun Json.verifyStaffSearch(query: String, key: String) {
    require(StaffReport.Search.response(this) && query.reportText(64, 2))
    require(str("request_key") == key && str("query") == query)
    val ids = mutableSetOf(obj("company").str("id"), obj("actor").str("id"))
    require(ids.size == 2)
    val matches = rows("matches")
    for (match in matches) {
        val code = match.str("code")
        val name = match.str("label")
        require(ids.add(match.str("id")) && code.reportText(32) && name.reportText(255))
        require(code.startsWith(query) || name.startsWith(query))
    }
    for ((a, b) in matches.zipWithNext()) {
        require(compareCodes(a.str("code"), b.str("code")) < 0)
    }
}

internal fun Reply.verifyPayrollPage(request: Json, label: String?) = with(card) {
    require(StaffReport.Read.request(request) && StaffReport.Read.response(this))
    for (key in request.properties.keys - "party_id") require(this[key] == request[key])
    val employee = obj("party")
    val id = employee.str("id")
    require(setOf(id, obj("actor").str("id"), obj("company").str("id")).size == 3)
    require(str("party_code").reportText(32) && employee.str("label").reportText(255))
    request.optional("party_id")?.let { require(it == id) }
    if (label != null) require(employee.str("label") == label)
    val time = instant(str("as_of"))
    require(time in started..observed && str("timezone") in TimeZone.getAvailableIDs())
    val zone = TimeZone.getTimeZone(str("timezone"))
    val local = time + zone.getOffset(time)
    val today = businessDay(requireNotNull(shopDate))
    require(local in today until today + 86400000L && businessDay(str("to")) <= today)
    val total = require("total").asInt()
    val page = require("page").asInt()
    val rows = rows("rows")
    require(rows.size == (total - (page - 1) * 5).coerceIn(0, 5) && (page == 1 || rows.isNotEmpty()))
    var previous = businessDay(str("from"))
    for (row in rows) {
        val day = businessDay(row.str("date"))
        require(day in previous..businessDay(str("to")) && row.str("number").reportText(120))
        previous = day
        val type = row.str("type")
        val sign = row.dec("amount").signum()
        require(if (sign == 0) type.startsWith("salary_entry") else (sign < 0) == type.endsWith("_reversal"))
    }
}

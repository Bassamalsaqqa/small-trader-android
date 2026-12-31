package com.example.data.mobile.assistant

import org.junit.Assert.*

internal fun verifyStaffPair(
    api: AssistantClient, handoff: Json, trade: List<Json>,
    submit: (RecordAction, Json, Json?) -> Json
) {
    val day = handoff.str("shop_date")
    val cash = handoff.str("payroll_cash")
    val code = "00427"
    val staff = submit(RecordAction.EmployeeCreate, recordJson(mapOf("code" to code, "name" to "Test Clerk",
        "phone" to "00500", "job_title" to null, "hire_date" to day)), null)
    val employee = submit(RecordAction.EmployeeEdit, recordJson(mapOf("code" to code,
        "changes" to mapOf("phone" to null, "name" to "نور مثال"))), null)
    assertEquals(staff, employee)
    fun post(action: RecordAction, fields: Body) = submit(action, recordJson(fields + ("employee_code" to code)), null).str("number")
    val advance = post(RecordAction.Advance, mapOf("account" to cash, "amount" to "20.15"))
    val salary = post(RecordAction.SalaryEntry, mapOf("period_start" to day, "period_end" to day, "base_salary" to "100.12",
        "bonus" to "0.00", "deduction" to "0.00", "advance_number" to advance, "advance_amount" to "10.01"))
    val payment = post(RecordAction.SalaryPayment, mapOf("account" to cash, "salary_number" to salary, "amount" to "40.02"))
    val discovery = api.staffReport(StaffReport.Capabilities).card
    val key = uuid()
    val search = api.staffReport(StaffReport.Search, mapOf("query" to "نور", "request_key" to key)).card
    search.verifyStaffScope(discovery)
    search.verifyStaffSearch("نور", key)
    val match = search.rows("matches").single()
    assertEquals(code, match.str("code"))
    assertEquals(staff.str("id"), match.str("id"))
    fun page(index: Int, owed: String, remaining: String, total: Int): List<Json> {
        val request = StatementQuery(PAYROLL_STATEMENT, code, "ILS", day, day).request(index, match.str("id"), uuid())
        val result = api.staffReport(StaffReport.Read, request)
        result.card.verifyStaffScope(discovery)
        result.verifyPayrollPage(recordJson(request + ("protocol_version" to 1)), match.str("label"))
        assertEquals(total, result.card.require("total").asInt())
        assertEquals(owed, result.card.obj("summary").str("salary_outstanding"))
        assertEquals(remaining, result.card.obj("summary").str("advance_outstanding"))
        return result.card.rows("rows")
    }
    val originals = listOf(Triple("employee_advance", advance, "20.15"), Triple("salary_entry", salary, "90.11"),
        Triple("salary_payment", payment, "40.02"))
    fun entries(rows: List<Json>) = rows.map { Triple(it.str("type"), it.str("number"), it.str("amount")) }.sortedBy { it.first }
    assertEquals(originals, entries(page(1, "50.09", "10.14", 3)))
    for ((action, number) in listOf(RecordAction.ReversePayment to payment,
        RecordAction.ReverseEntry to salary, RecordAction.ReverseAdvance to advance)) {
        val original = mapOf("number" to number, "reason" to "Synthetic correction")
        val inverse = submit(action, recordJson(original), recordJson(original + ("reason" to "Duplicate entry")))
        assertEquals(number, inverse.str("number"))
    }
    val history = page(1, "0.00", "0.00", 6) + page(2, "0.00", "0.00", 6)
    val inverseRows = originals.map { (type, number, amount) -> Triple(type + "_reversal", number, "-" + amount) }
    assertEquals((originals + inverseRows).sortedBy { it.first }, entries(history))
    val metrics = api.statement(Statement.Capabilities).card.strings("metrics")
    for ((index, metric) in listOf("customers.statement", "vendors.statement").withIndex()) {
        assertTrue(metric in metrics)
        val record = trade[index].obj("record")
        val request = StatementQuery(metric, record.str("number"), "ILS", day, day).request(1, record.str("id"), uuid())
        val result = api.statement(Statement.Read, request)
        result.card.verifyStatement(recordJson(request + ("protocol_version" to 1)), result.started, result.observed)
        assertTrue(result.card.rows("rows").any { it.str("type") == "opening_balance" })
    }
}

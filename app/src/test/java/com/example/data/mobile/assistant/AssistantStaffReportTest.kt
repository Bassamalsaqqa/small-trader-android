package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class AssistantStaffReportTest {
    private val data = StrictJsonParser.parseObject(contractFile("staff_reports/v1/examples.json"))

    @Test fun privateReportsRequireEveryGrantAndExplicitMatch() {
        val permissions = setOf("ai.assistant.use", "employees.view", "payroll.salary.view", "reports.payroll.view")
        assertTrue(canReadPayroll(permissions))
        permissions.forEach { assertFalse(canReadPayroll(permissions - it)) }
        for (pair in data.rows("search")) {
            val request = pair.obj("request")
            val result = pair.obj("response")
            assertTrue(StaffReport.Search.request(request))
            result.verifyStaffSearch(request.str("query"), request.str("request_key"))
            assertThrows(IllegalArgumentException::class.java) { result.verifyStaffSearch(request.str("query"), uuid()) }
        }
    }

    @Test fun namedScopeAndUniqueEmployeeCodesAreRequired() {
        val scope = data.rows("capabilities").first().obj("response")
        val card = data.rows("search").first().obj("response")
        card.verifyStaffScope(scope)
        for (key in listOf("company", "actor")) {
            val renamed = Json(card.obj(key).properties + ("label" to StrictJsonString("Changed")))
            assertThrows(IllegalArgumentException::class.java) {
                Json(card.properties + (key to renamed)).verifyStaffScope(scope)
            }
        }
        val rows = card.rows("matches").toMutableList()
        rows[1] = Json(rows[1].properties + ("code" to rows[0].require("code")))
        val ambiguous = Json(card.properties + ("matches" to StrictJsonArray(rows)))
        assertThrows(IllegalArgumentException::class.java) {
            ambiguous.verifyStaffSearch(card.str("query"), card.str("request_key"))
        }
    }

    @Test fun pagesBindEmployeeEvenWhenDatesChangeAfterAFailedLookup() {
        for (pair in data.rows("read")) {
            val request = pair.obj("request")
            val page = pair.obj("response")
            val time = instant(page.str("as_of"))
            val reply = Reply(page, time, time, shopDate = "2025-02-01")
            val party = page.obj("party")
            reply.verifyPayrollPage(request, party.str("label"))
            assertThrows(IllegalArgumentException::class.java) { reply.verifyPayrollPage(request, "Changed") }
            val query = StatementQuery(PAYROLL_STATEMENT, page.str("party_code"), page.str("currency"), page.str("from"), page.str("to"))
            val rebuilt = query.request(page.require("page").asInt(), request.optional("party_id"), request.str("request_key"))
            assertEquals(request, recordJson(rebuilt + ("protocol_version" to 1)))
            val state = StatementState(query = query, partyId = party.str("id"), employeeLabel = party.str("label"), result = page)
            val retry = state.begin(query.copy(from = "2025-01-02"), 1)
            assertNull(retry.result)
            assertEquals(state.partyId, retry.partyId)
            assertEquals(state.employeeLabel, retry.employeeLabel)
            assertNull(retry.reset().employeeLabel)
        }
    }
}

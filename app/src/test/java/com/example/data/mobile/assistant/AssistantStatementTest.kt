package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class AssistantStatementTest {
    private val samples = StrictJsonParser.parseObject(contractFile("statements/v1/examples.json"))

    @Test fun everyPageVerifiesIndependentlyAndPinsItsParty() {
        for (pair in samples.rows("capabilities")) {
            assertTrue(Statement.Capabilities.request(pair.obj("request")))
            assertTrue(Statement.Capabilities.response(pair.obj("response")))
        }
        for (pair in samples.rows("read")) {
            val request = pair.obj("request")
            val page = pair.obj("response")
            val time = instant(page.str("as_of"))
            page.verifyStatement(request, time, time)
            val query = StatementQuery(page.str("metric"), page.str("party_code"), page.str("currency"), page.str("from"), page.str("to"))
            val recreated = query.request(page.require("page").asInt(), request.optional("party_id"), request.str("request_key"))
            assertEquals(request, recordJson(recreated + ("protocol_version" to 1)))
            val wrong = Json(request.properties + ("party_id" to page.obj("actor").require("id")))
            assertThrows(IllegalArgumentException::class.java) { page.verifyStatement(wrong, time, time) }
            assertThrows(IllegalArgumentException::class.java) { page.verifyStatement(request, time + 1000, time + 1000) }
            if (page.require("page").asInt() > 1) {
                assertFalse(Statement.Read.request(Json(request.properties + ("party_id" to StrictJsonNull))))
                assertThrows(IllegalArgumentException::class.java) { query.request(2, null, uuid()) }
            }
            if (page.rows("rows").isNotEmpty()) {
                assertFalse(Statement.Read.response(Json(page.properties + ("summary" to StrictJsonNull))))
                val summary = page.obj("summary")
                val bogus = Json(summary.properties + ("closing" to StrictJsonString("99999999999999.99")))
                assertThrows(IllegalArgumentException::class.java) {
                    Json(page.properties + ("summary" to bogus)).verifyStatement(request, time, time)
                }
            }
        }
    }

    @Test fun vendorRequiresCostViewAndCustomerPermissionIsIndependent() {
        val grants = setOf("ai.assistant.use", "vendors.view", "reports.purchases.view", "vendors.statement.view",
            "purchasing.cost.view", "reports.sales.view", "customers.view", "customers.statement.view")
        assertEquals(listOf("customers.statement"), statementMetrics(grants - "purchasing.cost.view"))
        assertEquals(listOf("vendors.statement"), statementMetrics(grants - "customers.view"))
        assertTrue(statementMetrics(grants - "ai.assistant.use").isEmpty())
    }
}

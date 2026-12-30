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

    @Test fun failedPageRetainsPartyPinUntilQueryChangeOrExplicitReset() {
        val first = samples.rows("read").first().obj("response")
        val query = StatementQuery(first.str("metric"), first.str("party_code"), first.str("currency"), first.str("from"), first.str("to"))
        val party = first.obj("party").str("id")
        val prior = StatementState(query = query, partyId = party, result = first)
        val failed = prior.begin(query, 2)
        assertNull(failed.result)
        val retry = failed.begin(query.copy(), 1)
        val request = recordJson(query.request(1, retry.partyId, first.str("request_key")) + ("protocol_version" to 1))
        assertEquals(party, request.str("party_id"))
        val reassigned = Json(first.obj("party").properties + ("id" to StrictJsonString("01J00000000000000000000009")))
        val time = instant(first.str("as_of"))
        assertThrows(IllegalArgumentException::class.java) {
            Json(first.properties + ("party" to reassigned)).verifyStatement(request, time, time)
        }
        assertNull(retry.reset().partyId)
        assertNull(retry.begin(query.copy(code = "new"), 1).partyId)
    }

    @Test fun vendorRequiresCostViewAndCustomerPermissionIsIndependent() {
        val grants = setOf("ai.assistant.use", "vendors.view", "reports.purchases.view", "vendors.statement.view",
            "purchasing.cost.view", "reports.sales.view", "customers.view", "customers.statement.view")
        assertEquals(listOf("customers.statement"), statementMetrics(grants - "purchasing.cost.view"))
        assertEquals(listOf("vendors.statement"), statementMetrics(grants - "customers.view"))
        assertTrue(statementMetrics(grants - "ai.assistant.use").isEmpty())
    }
}

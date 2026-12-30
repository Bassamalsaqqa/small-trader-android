package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class AssistantExtensionTest {
    private fun examples(folder: String) = StrictJsonParser.parseObject(contractFile("$folder/v1/examples.json"))

    @Test fun independentProfilesEnforceEveryVerbAndVersion() {
        fun checkRoute(folder: String, path: String, request: Rule, response: Rule) {
            for (row in examples(folder).rows(path)) {
                val input = row.obj("request")
                val output = row.obj("response")
                assertTrue("$folder/$path request", request(input))
                assertTrue("$folder/$path response", response(output))
                assertFalse(request(Json(input.properties + ("record_version" to input.require("protocol_version")))))
                assertFalse(response(Json(output.properties + ("update_version" to input.require("protocol_version")))))
            }
        }
        Directory.entries.forEach { checkRoute("directories", it.path, it.request, it.response) }
        Quote.entries.forEach { checkRoute("quotes", it.path, it.request, it.response) }
        Purchase.entries.forEach { checkRoute("purchases", it.path, it.request, it.response) }
    }

    @Test fun unitPrecisionTransitReservationAndSupplierNumberAreStrict() {
        fun replace(row: Json, key: String, value: Any): Json {
            val input = row.obj("request")
            val form = Json(input.obj("form").properties + (key to recordJson(mapOf(key to value)).require(key)))
            return Json(input.properties + ("form" to form))
        }
        val directory = examples("directories").rows("prepare")
        assertFalse(Directory.Prepare.request(replace(directory.first(), "allows_fraction", false)))
        assertFalse(Directory.Prepare.request(replace(directory[2], "code", "wh-Transit")))
        val purchase = examples("purchases").rows("prepare").first()
        assertFalse(Purchase.Prepare.request(replace(purchase, "vendor_invoice_number", "0")))
        assertTrue(Purchase.Prepare.request(replace(purchase, "vendor_invoice_number", "00042")))
        val terms = purchase.obj("response").obj("terms")
        terms.verifyDraftValues(RecordAction.PurchaseDraft, terms.obj("form"))
        assertEquals("53.00", terms.str("total"))
        val altered = Json(terms.properties + ("total" to StrictJsonString("53.01")))
        assertThrows(IllegalArgumentException::class.java) {
            altered.verifyDraftValues(RecordAction.PurchaseDraft, terms.obj("form"))
        }
    }

    @Test fun quotedTermsCannotChangeTransitionOrIgnoreShopDate() {
        val terms = examples("quotes").rows("prepare").first().obj("response").obj("terms")
        terms.verifyQuote(RecordAction.MarkSent, terms.obj("form"))
        assertThrows(IllegalArgumentException::class.java) { terms.verifyQuote(RecordAction.Accept, terms.obj("form")) }
        assertThrows(AssistantFailure::class.java) { terms.verifyQuoteDate(RecordAction.MarkSent, "2026-12-28") }
        assertThrows(AssistantFailure::class.java) { terms.verifyQuoteDate(RecordAction.MarkSent, "2027-01-16") }
    }
}

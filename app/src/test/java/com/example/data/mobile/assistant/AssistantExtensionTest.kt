package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class AssistantExtensionTest {
    private fun examples(folder: String) = StrictJsonParser.parseObject(contractFile("$folder/v1/examples.json"))

    @Test fun openingIdentifiersPreserveLeadingZerosAndRejectInvisibleReferences() {
        val request = examples("openings").rows("prepare").first().obj("request")
        val form = request.obj("form")
        val original = examples("openings").rows("prepare")[0].obj("response")
        val another = examples("openings").rows("prepare")[1].obj("response")
        assertThrows(IllegalArgumentException::class.java) {
            another.verifyRecordIdentities(original, RecordAction.CustomerOpening)
        }
        assertEquals("00412", form.str("party_code"))
        assertTrue(form.validOpeningForm())
        for (suffix in listOf("\u180B", "\uFE0F", "\uDB40\uDD00", "e\u0301")) {
            val changed = Json(form.properties + ("original_reference" to StrictJsonString("ref" + suffix)))
            assertFalse(changed.validOpeningForm())
        }
    }

    @Test fun existingLotCannotChangeNumberUnderTheSameIdentity() {
        val rows = examples("corrections")
        val old = rows.rows("prepare")[1].obj("response").obj("terms")
        val revised = rows.rows("revise")[1].obj("response").obj("terms")
        val number = StrictJsonString("00043")
        val form = Json(revised.obj("form").properties + ("lot_number" to number))
        val lot = Json(revised.obj("lot").properties + ("number" to number))
        assertNotNull(lot.optional("id"))
        val changed = Json(revised.properties + mapOf("form" to form, "lot" to lot))
        changed.verifyCorrection(RecordAction.Increase, form)
        assertThrows(IllegalArgumentException::class.java) {
            changed.checkCorrectionRevision(old, RecordAction.Increase)
        }
    }

    @Test fun correctionRevisionsPreservePriorStockAndLotFacts() {
        val rows = examples("corrections")
        for ((i, row) in rows.rows("prepare").withIndex()) {
            val response = row.obj("response")
            val action = RecordAction.from(response.str("action"))
            val old = response.obj("terms")
            val revised = rows.rows("revise")[i].obj("response").obj("terms")
            old.verifyCorrection(action, row.obj("request").obj("form"))
            revised.verifyCorrection(action, revised.obj("form"))
            revised.checkCorrectionRevision(old, action)
            val wrong = Json(revised.properties + ("warehouse_after" to StrictJsonString("999.000000")))
            assertThrows(IllegalArgumentException::class.java) { wrong.checkCorrectionRevision(old, action) }
            if (old["lot"] is Json) {
                val altered = Json(old.properties + ("lot_after" to StrictJsonString("999.000000")))
                assertThrows(IllegalArgumentException::class.java) { altered.verifyCorrection(action, old.obj("form")) }
            }
        }
    }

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
        Posting.entries.forEach { checkRoute("posting", it.path, it.request, it.response) }
        Receiving.entries.forEach { checkRoute("receiving", it.path, it.request, it.response) }
        Opening.entries.forEach { checkRoute("openings", it.path, it.request, it.response) }
        Correction.entries.forEach { checkRoute("corrections", it.path, it.request, it.response) }
        Inventory.entries.forEach { checkRoute("inventory", it.path, it.request, it.response) }
        Amendment.entries.forEach { checkRoute("amendments", it.path, it.request, it.response) }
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

    @Test fun revisionMustPreserveEachRetainedWarehouseAndUnit() {
        val samples = examples("inventory")
        val original = samples.rows("prepare").first().obj("response").obj("terms")
        val revised = samples.rows("revise").first().obj("response").obj("terms")
        revised.checkTransferRevision(original)
        val redistributed = Json(revised.properties + mapOf(
            "source_after" to StrictJsonString("85.000000"), "destination_after" to StrictJsonString("47.000000")))
        redistributed.verifyTransfer(redistributed.obj("form"))
        assertThrows(IllegalArgumentException::class.java) { redistributed.checkTransferRevision(original) }

        val other = samples.rows("revise")[1].obj("response").obj("terms")
        val fields = other.obj("form").properties + ("unit_code" to original.obj("form").require("unit_code"))
        val remapped = Json(other.properties + ("form" to Json(fields)))
        assertThrows(IllegalArgumentException::class.java) { remapped.checkTransferRevision(original) }
    }

    @Test fun inventoryRequiresExactConversionsAndTwoDistinctMovementIdentities() {
        val samples = examples("inventory")
        for ((i, example) in samples.rows("revise").withIndex()) {
            val review = example.obj("response")
            val terms = review.obj("terms")
            val input = terms.obj("form")
            terms.verifyTransfer(input)
            val altered = Json(terms.properties + ("quantity_base" to StrictJsonString("0.000000")))
            assertThrows(IllegalArgumentException::class.java) { altered.verifyTransfer(input) }
            val result = samples.rows("confirm")[i].obj("response")
            val excluded = review.receiptExclusions()
            result.verifyReceiptIds(RecordAction.Transfer, excluded)
            val record = result.obj("record")
            val entities = listOf(review.obj("company"), review.obj("actor")) +
                listOf("product", "source", "destination", "unit", "base_unit").map { terms.obj(it) } +
                listOfNotNull(terms["lot"] as? Json)
            for (key in listOf("id", "incoming_id")) {
                for (entity in entities + record) {
                    val id = if (entity === record) record.require(if (key == "id") "incoming_id" else "id") else entity.require("id")
                    val wrong = Json(record.properties + (key to id))
                    assertThrows(IllegalArgumentException::class.java) {
                        Json(result.properties + ("record" to wrong)).verifyReceiptIds(RecordAction.Transfer, excluded)
                    }
                }
            }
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

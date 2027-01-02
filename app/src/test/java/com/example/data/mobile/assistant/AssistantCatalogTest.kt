package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

internal fun catalogExamples() = StrictJsonParser.parseObject(contractFile("catalog/v1/examples.json"))

class AssistantCatalogTest {
    private val examples = catalogExamples()

    @Test fun catalogUsesItsOwnDiscriminatorAndRequiresAnIdentifiableProduct() {
        for (route in Catalog.entries) for (row in examples.rows(route.path)) {
            val request = row.obj("request")
            val response = row.obj("response")
            assertTrue(route.request(request))
            assertTrue(route.response(response))
            assertFalse(route.request(Json(request.properties + ("update_version" to request.require("catalog_version")))))
            assertFalse(route.response(Json(response.properties - "catalog_version")))
            assertFalse(Update.valueOf(route.name).request(request))
        }
        val review = examples.rows("prepare").first().obj("response")
        val terms = review.obj("terms")
        val unnamed = Json(terms.obj("before").properties + mapOf("name_en" to StrictJsonNull, "name_ar" to StrictJsonNull))
        val malformed = Json(terms.properties + ("before" to unnamed))
        assertFalse(Catalog.Prepare.response(Json(review.properties + ("terms" to malformed))))
        val input = examples.rows("prepare").first().obj("request")
        val empty = Json(input.obj("form").properties + ("changes" to Json(emptyMap())))
        assertFalse(Catalog.Prepare.request(Json(input.properties + ("form" to empty))))
    }

    @Test fun zeroPriceIsNotMissingAndLeadingZeroesBindTheReceipt() {
        val action = RecordAction.EditProduct
        assertEquals("0.00", examples.rows("prepare")[1].obj("response").obj("terms").obj("after").str("sale_price"))
        for ((i, save) in examples.rows("confirm").withIndex()) {
            val first = examples.rows("prepare")[i]
            val edit = examples.rows("revise")[i]
            val review = edit.obj("response")
            first.obj("response").verifyRecord(action, first.obj("request").obj("form"))
            review.verifyRecord(action, edit.obj("request").obj("form"))
            review.verifyRecordIdentities(first.obj("response"), action)
            val request = save.obj("request")
            assertEquals(request, recordJson(recordCommand(review, request.str("request_key"), request.str("client_event_id"))))
            val digest = review.obj("terms").targetDigest(action)
            val result = save.obj("response")
            result.verifyTarget(action, digest)
            val original = result.obj("record")
            val wrong = Json(original.properties + ("number" to StrictJsonString(original.str("number").trimStart('0'))))
            assertThrows(IllegalArgumentException::class.java) {
                Json(result.properties + ("record" to wrong)).verifyTarget(action, digest)
            }
        }
    }
}

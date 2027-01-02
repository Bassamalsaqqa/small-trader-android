package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class AssistantDraftOriginTest {
    @Test fun allOpensRequireOriginalIdentityAndCurrentDraft() = verify("drafts", Draft.Open.request)
    @Test fun amendmentsRequireTheOriginalSupplierAndDate() = verify("amendments", Amendment.Open.request)

    @Test fun omittedWarehouseCannotSilentlyUndoPreviousExplicitChange() {
        val examples = StrictJsonParser.parseObject(contractFile("amendments/v1/examples.json"))
        val opened = examples.rows("open").first().obj("response")
        val source = opened.obj("source")
        val receipt = recordJson(mapOf("company_id" to opened.str("company_id"), "state" to "saved",
            "operation_ref" to source.str("operation_ref"), "record" to Json(source.properties - "operation_ref"),
            "action" to "purchase.draft"))
        val day = opened.obj("terms").str("purchase_date")
        val now = instant(day + "T09:00:00Z")
        val origin = DraftOrigin.verified(receipt, "draft", Reply(opened, now, now, shopDate = day), false)
        val previous = examples.rows("prepare").first().obj("response")
        val review = examples.rows("revise").first().obj("response")
        val terms = review.obj("terms")
        val after = terms.obj("after")
        val proposed = Json(after.obj("form").properties + ("warehouse" to StrictJsonNull))
        val reverted = Json(after.properties + mapOf("form" to proposed, "warehouse" to origin.before.obj("warehouse")))
        val modified = Json(terms.properties + ("after" to reverted))
        val hash = CanonicalJsonSerializer.computeDigest(mapOf("action" to origin.action, "terms" to modified))
        val updated = Json(review.properties + mapOf("terms" to modified, "review_digest" to StrictJsonString(hash.value)))
        origin.verifyReview(updated, proposed, null)
        assertThrows(IllegalArgumentException::class.java) { origin.verifyReview(updated, proposed, previous) }
    }

    private fun verify(profile: String, request: Rule) {
        val samples = StrictJsonParser.parseObject(contractFile("$profile/v1/examples.json"))
        for ((i, row) in samples.rows("open").withIndex()) {
            val input = row.obj("request")
            assertTrue(request(input))
            assertFalse(request(Json(input.properties + ("request_key" to input.require("source")))))
            val opened = row.obj("response")
            val source = opened.obj("source")
            val day = opened.obj("terms").str(if (profile == "amendments") "purchase_date" else "issue_date")
            val time = instant(day + "T09:00:00Z")
            val reply = Reply(opened, time, time, shopDate = day)
            val receipt = recordJson(mapOf("company_id" to opened.str("company_id"), "state" to "saved",
                "operation_ref" to source.str("operation_ref"), "record" to Json(source.properties - "operation_ref"),
                "action" to opened.str("action").replace(".edit", ".draft")))
            assertNull(DraftOrigin.actionFor(receipt, null))
            assertNull(DraftOrigin.actionFor(receipt, "changed"))
            assertNull(DraftOrigin.actionFor(Json(receipt.properties + ("action" to StrictJsonString("quotation.convert"))), "draft"))
            val origin = DraftOrigin.verified(receipt, "draft", reply, true)
            val wrong = Json(receipt.properties + ("operation_ref" to StrictJsonString(uuid())))
            assertThrows(IllegalArgumentException::class.java) { DraftOrigin.verified(wrong, "draft", reply, true) }
            var previous: Json? = null
            for (verb in listOf("prepare", "revise")) {
                val pair = samples.rows(verb)[i]
                val review = pair.obj("response")
                val form = pair.obj("request").obj("form")
                assertEquals(source["operation_ref"], form["source"])
                origin.verifyReview(review, form.obj("proposed"), previous)
                previous = review
            }
            val result = samples.rows("confirm")[i].obj("response")
            assertEquals(origin.targetDigest(), CanonicalJsonSerializer.computeDigest(result.obj("record")).value)
            assertEquals(origin.action, DraftOrigin.actionFor(result, "draft"))
        }
    }
}

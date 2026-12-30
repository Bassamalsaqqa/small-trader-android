package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import org.junit.Assert.*
import org.junit.Test

class AssistantDraftOriginTest {
    private val samples = StrictJsonParser.parseObject(contractFile("drafts/v1/examples.json"))

    @Test fun allOpensRequireOriginalIdentityAndCurrentDraft() {
        for ((i, row) in samples.rows("open").withIndex()) {
            val input = row.obj("request")
            assertTrue(Draft.Open.request(input))
            assertFalse(Draft.Open.request(Json(input.properties + ("request_key" to input.require("source")))))
            val opened = row.obj("response")
            val source = opened.obj("source")
            val day = opened.obj("terms").str("issue_date")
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

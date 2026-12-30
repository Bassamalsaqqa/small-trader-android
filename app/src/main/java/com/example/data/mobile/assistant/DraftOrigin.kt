package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonNull

/** Only constructed from a scoped committed receipt and a subsequent explicit open. */
internal class DraftOrigin private constructor(
    val action: String, val source: Json, val before: Json, private val manualPrice: Boolean
) {
    private val type = if (action == "sale.edit") RecordAction.Sale else RecordAction.Quote

    companion object {
        fun actionFor(receipt: Json, lifecycle: String?): String? {
            if (lifecycle != "draft" || receipt.optional("state") != "saved") return null
            return when (receipt.optional("action")) {
                "sale.draft", "sale.edit" -> "sale.edit"
                "quotation.draft", "quotation.edit" -> "quotation.edit"
                else -> null
            }
        }

        fun verified(receipt: Json, lifecycle: String?, reply: Reply, manualPrice: Boolean): DraftOrigin {
            val action = checkNotNull(actionFor(receipt, lifecycle))
            val opened = reply.card
            require(Draft.Open.response(opened) && opened.str("action") == action)
            require(opened.str("company_id") == receipt.str("company_id"))
            val source = opened.obj("source")
            require(source["operation_ref"] == receipt["operation_ref"])
            require(Json(source.properties - "operation_ref") == receipt.obj("record"))
            val before = opened.obj("terms")
            val day = before.str("issue_date")
            require(day == reply.shopDate)
            val midnight = instant(day + "T00:00:00Z")
            require(midnight <= reply.observed + 14 * 3600000L && midnight + 86400000L > reply.started - 12 * 3600000L)
            return DraftOrigin(action, source, before, manualPrice).also {
                it.checkForm(before.obj("form"))
                before.verifyDraftValues(it.type, before.obj("form"))
                verifyDraftBindings(listOf(before), it.type)
            }
        }
    }

    fun checkForm(proposed: Json) {
        if (!manualPrice && proposed.rows("lines").any { it["unit_price"] !== StrictJsonNull }) {
            throw AssistantFailure("PRICE_PERMISSION_REQUIRED")
        }
        if (type == RecordAction.Sale) require(before.obj("form")["document_locale"] == proposed["document_locale"])
    }

    fun verifyReview(review: Json, proposed: Json, previous: Json?) {
        checkForm(proposed)
        require(review.str("action") == action)
        val terms = review.obj("terms")
        require(terms.obj("source") == source && terms.obj("before") == before)
        val digest = Canonical.computeDigest(Json(review.properties.filterKeys { it == "action" || it == "terms" }))
        require(review.str("review_digest") == digest.value)
        require(review["operation_ref"] != source["operation_ref"] && review["review_ref"] != source["operation_ref"])
        val after = terms.obj("after")
        require(after != before && after["issue_date"] == before["issue_date"])
        require(after.obj("customer")["id"] == before.obj("customer")["id"])
        after.verifyDraftValues(type, proposed)
        val snapshots = listOfNotNull(before, previous?.obj("terms")?.obj("after"), after)
        verifyDraftBindings(snapshots, type)
        val taxes = mutableMapOf<String, Json>()
        for (document in snapshots) for (line in document.rows("lines")) {
            val tax = line["tax"] as? Json ?: continue
            require(taxes.getOrPut(tax.str("code")) { tax } == tax)
        }
    }

    fun targetDigest() = Canonical.computeDigest(Json(source.properties - "operation_ref")).value
}

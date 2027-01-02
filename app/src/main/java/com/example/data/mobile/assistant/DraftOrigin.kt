package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonNull

/** Only constructed from a scoped committed receipt and a subsequent explicit open. */
internal class DraftOrigin private constructor(
    val action: String, val source: Json, val before: Json, private val manualPrice: Boolean
) {
    private val type = RecordAction.from(action).documentType

    companion object {
        fun actionFor(receipt: Json, lifecycle: String?): String? {
            if (lifecycle != "draft" || receipt.optional("state") != "saved") return null
            return when (receipt.optional("action")) {
                "purchase.draft", "purchase.edit" -> "purchase.edit"
                "sale.draft", "sale.edit" -> "sale.edit"
                "quotation.draft", "quotation.edit" -> "quotation.edit"
                else -> null
            }
        }

        fun verified(receipt: Json, lifecycle: String?, reply: Reply, manualPrice: Boolean): DraftOrigin {
            val action = checkNotNull(actionFor(receipt, lifecycle))
            val opened = reply.card
            val rule = if (action == "purchase.edit") Amendment.Open.response else Draft.Open.response
            require(rule(opened) && opened.str("action") == action)
            require(opened.str("company_id") == receipt.str("company_id"))
            val source = opened.obj("source")
            require(source["operation_ref"] == receipt["operation_ref"])
            require(Json(source.properties - "operation_ref") == receipt.obj("record"))
            val before = opened.obj("terms")
            val day = before.str(if (action == "purchase.edit") "purchase_date" else "issue_date")
            require(day == reply.shopDate)
            val midnight = instant(day + "T00:00:00Z")
            require(midnight <= reply.observed + 14 * 3600000L && midnight + 86400000L > reply.started - 12 * 3600000L)
            return DraftOrigin(action, source, before, manualPrice).also {
                it.checkForm(before.obj("form"))
                before.verifyDraftValues(it.type, before.obj("form"))
                verifyDraftBindings(listOf(before), it.type, pinnedSale = true)
            }
        }
    }

    fun checkForm(proposed: Json) {
        if (!type.purchase && !manualPrice && proposed.rows("lines").any { it["unit_price"] !== StrictJsonNull }) {
            throw AssistantFailure("PRICE_PERMISSION_REQUIRED")
        }
        if (type == RecordAction.Sale || type.purchase) require(before.obj("form")["document_locale"] == proposed["document_locale"])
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
        val date = if (type.purchase) "purchase_date" else "issue_date"
        val party = if (type.purchase) "vendor" else "customer"
        require(after != before && after[date] == before[date])
        require(after.obj(party)["id"] == before.obj(party)["id"])
        val prior = previous?.obj("terms")?.obj("after")
        if (type.purchase) {
            if (proposed.optional("warehouse") == null) {
                val resolved = after.obj("warehouse")["id"]
                require(before.obj("warehouse")["id"] == resolved)
                if (prior != null) require(prior.obj("warehouse")["id"] == resolved)
            }
            require(before.purchaseIntent() != after.purchaseIntent())
        }
        after.verifyDraftValues(type, proposed)
        val snapshots = listOfNotNull(before, prior, after)
        verifyDraftBindings(snapshots, type, pinnedSale = true)
        val taxes = mutableMapOf<String, Json>()
        for (document in snapshots) for (line in document.rows("lines")) {
            val tax = line["tax"] as? Json ?: continue
            require(taxes.getOrPut(tax.str("code")) { tax } == tax)
        }
    }

    fun targetDigest() = Canonical.computeDigest(Json(source.properties - "operation_ref")).value
}

// Compare resolved intent so aliases and insignificant quantity zeros cannot manufacture a change.
private fun Json.purchaseIntent(): List<Any?> {
    val form = obj("form")
    val lines = rows("lines").zip(form.rows("lines")).map { (line, input) ->
        listOf(line.obj("product").str("id"), line.obj("unit").str("id"),
            line.dec("quantity").stripTrailingZeros(), line.str("unit_cost"), input.optional("tax_code"))
    }
    return listOf(obj("warehouse").str("id"), form.str("vendor_invoice_number"), form.optional("due_date"), lines)
}

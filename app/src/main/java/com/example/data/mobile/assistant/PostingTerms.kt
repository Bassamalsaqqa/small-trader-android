package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonNull

internal fun RecordAction.canPostDraft(grants: Set<String>): Boolean {
    val required = when (this) {
        RecordAction.CreditSale -> listOf("ai.sales.use", "customers.view", "sales.invoice.view",
            "sales.invoice.create", "sales.invoice.edit_draft", "sales.invoice.post")
        RecordAction.ReceivePurchase -> listOf("ai.purchases.use", "vendors.view", "purchasing.purchase.view",
            "purchasing.cost.view", "purchasing.purchase.create", "purchasing.purchase.edit_draft", "purchasing.purchase.post")
        else -> return false
    }
    return "ai.assistant.use" in grants && grants.containsAll(required)
}

internal fun Json.verifyPosting(action: RecordAction, input: Json) {
    val receiving = action == RecordAction.ReceivePurchase
    require(obj("source")["operation_ref"] == input["source"])
    require(obj("source")["number"] === StrictJsonNull)
    val invoice = obj("invoice")
    val type = if (receiving) RecordAction.PurchaseDraft else RecordAction.Sale
    invoice.verifyDraftValues(type, invoice.obj("form"))
    verifyDraftBindings(listOf(invoice), type)
    require(str("paid") == "0.00" && str("amount_due") == invoice.str("total"))
    if (receiving) {
        require(str("settlement") == "unpaid" && input.require("received_in_full").asBoolean() &&
            require("received_in_full").asBoolean())
        require(!invoice.obj("form").optional("warehouse").equals("WH-TRANSIT", true))
    } else {
        require(str("settlement") == "deferred" && dec("amount_due").signum() > 0)
        require(("no_due_date" in strings("warnings")) == (invoice.obj("form")["due_date"] === StrictJsonNull))
    }
}

// Bind later posting to the exact approved draft without retaining its commercial details.
internal fun Json.draftFingerprint(action: RecordAction): Body {
    if (action.documentType !in listOf(RecordAction.Sale, RecordAction.PurchaseDraft)) return emptyMap()
    val terms = obj("terms")
    val invoice = if (action.editingDraft) terms.obj("after") else terms
    return mapOf("invoice_digest" to Canonical.computeDigest(invoice).value)
}

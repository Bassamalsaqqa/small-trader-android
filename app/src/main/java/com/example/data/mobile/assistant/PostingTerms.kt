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
    val id = obj("source").str("id")
    val party = invoice.obj(if (receiving) "vendor" else "customer")
    require(id != party.str("id") && id != invoice.obj("warehouse").str("id"))
    require(invoice.rows("lines").none { it.obj("product").str("id") == id || it.obj("unit").str("id") == id })
    val type = if (receiving) RecordAction.PurchaseDraft else RecordAction.Sale
    invoice.verifyDraftValues(type, invoice.obj("form"))
    verifyDraftBindings(listOf(invoice), type, pinnedSale = true)
    require(str("paid") == "0.00" && str("amount_due") == invoice.str("total"))
    if (receiving) {
        require(str("settlement") == "unpaid" && input.require("received_in_full").asBoolean() &&
            require("received_in_full").asBoolean())
    } else {
        require(party.str("label").trim().lowercase() !in setOf("walk-in", "walk-in customer", "عميل نقدي عابر", "زبون عابر"))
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

internal class PostingScope(private val walkIn: String, private val warehouse: String, private val code: String) {
    fun verify(invoice: Json, receiving: Boolean) {
        if (!receiving) require(invoice.obj("customer").str("id") != walkIn)
        val resolved = invoice.obj("warehouse").str("id")
        // Sales and purchasing resolve their own defaults. The approved invoice digest binds that choice.
        require(!invoice.obj("form").optional("warehouse").equals("WH-TRANSIT", true))
        if (resolved == warehouse) require(!code.equals("WH-TRANSIT", true))
    }
}

package com.example.data.mobile.assistant

import java.text.Normalizer

internal fun RecordAction.canReturn(grants: Set<String>, purchases: Boolean): Boolean {
    if (!grants.containsAll(listOf("ai.assistant.use", "inventory.stock.view"))) return false
    return when (this) {
        RecordAction.SaleReturn -> grants.containsAll(listOf("sales.return.create", "sales.return.post",
            "sales.invoice.view", "customers.view", "sales.return.view"))
        RecordAction.PurchaseReturn -> purchases && grants.containsAll(listOf("vendors.view", "purchasing.purchase.view",
            "purchasing.cost.view", "purchasing.return.view", "purchasing.return.manage", "ai.purchases.use"))
        else -> false
    }
}

private val unsafeText = Regex("[\\p{C}\\p{Zl}\\p{Zp}<>]")
internal fun String.safeReturnText() = isNotBlank() && trim() == this && !unsafeText.containsMatchIn(this) &&
    Normalizer.isNormalized(this, Normalizer.Form.NFC)

internal val RecordAction.sourceKey get() = if (this == RecordAction.SaleReturn) "invoice" else "purchase"
internal val RecordAction.counterpartyKey get() = if (this == RecordAction.SaleReturn) "customer" else "vendor"
internal val RecordAction.originalQuantity get() = if (this == RecordAction.SaleReturn) "sold" else "purchased"

internal fun Json.returnIds(action: RecordAction): List<String> {
    val terms = obj("terms")
    return listOf(obj("company").str("id"), obj("actor").str("id"), terms.str("line_id")) +
        listOf(action.sourceKey, action.counterpartyKey, "product", "warehouse").map { terms.obj(it).str("id") }
}

internal fun Json.verifyReturn(action: RecordAction, input: Json) {
    require(returnIds(action).distinct().size == 7)
    val terms = obj("terms")
    val source = terms.obj(action.sourceKey)
    require(source["number"] == input[action.sourceKey + "_number"])
    require(instant(source.str("date") + "T00:00:00Z") <= instant(terms.str("return_date") + "T00:00:00Z"))
    require(terms.obj("form") == input && input.properties.keys.all { input.str(it).safeReturnText() })
    require(listOf(obj("company"), obj("actor"), terms.obj(action.counterpartyKey), terms.obj("product"),
        terms.obj("warehouse")).all { it.str("label").safeReturnText() } && terms.str("unit_label").safeReturnText())
    with(terms) {
        require(str("currency") == "ILS" && str("disposition") == if (action == RecordAction.SaleReturn) "restock" else "supplier_return")
        require(dec(action.originalQuantity) - dec("returned") - input.dec("quantity") == dec("remaining"))
        require(dec("discount") <= dec("subtotal") && dec("subtotal") - dec("discount") + dec("tax") == dec("total"))
        require(dec("outstanding_before") - dec("total") == dec("outstanding_after"))
    }
}

internal fun Json.verifyReturnRevision(old: Json) {
    val form = obj("form")
    val prior = old.obj("form")
    require(form["sku"] == prior["sku"] && form != prior)
    val mutable = if (form.dec("quantity").compareTo(prior.dec("quantity")) == 0) setOf("form")
        else setOf("form", "remaining", "quantity_base", "subtotal", "discount", "tax", "total", "outstanding_after")
    require(properties - mutable == old.properties - mutable)
}

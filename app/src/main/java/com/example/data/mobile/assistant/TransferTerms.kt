package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical

internal fun Json.verifyTransfer(input: Json) {
    require(obj("form") == input)
    val source = input.str("source")
    val destination = input.str("destination")
    require(!source.equals(destination, true))
    require(listOf(source, destination).none { it.equals("WH-TRANSIT", true) })
    for (key in input.properties.keys) input.optional(key)?.let { require(it == it.trim()) }
    val ids = listOf("product", "source", "destination", "unit").map { obj(it).str("id") }
    require(ids.distinct().size == ids.size)
    val base = obj("base_unit")
    require(base.str("id") !in ids.take(3))
    val factor = dec("conversion_to_base")
    val quantity = dec("quantity_base")
    require(factor.signum() > 0 && quantity.signum() > 0)
    require((input.dec("quantity") * factor).compareTo(quantity) == 0)
    require(dec("destination_after") >= quantity && dec("source_after").signum() >= 0)
    if (obj("unit")["id"] == base["id"]) require(obj("unit") == base && str("conversion_to_base") == "1.000000")
    val day = instant(str("movement_date") + "T00:00:00Z")
    val lot = this["lot"] as? Json
    require(input.optional("lot_number") == lot?.str("number"))
    if (lot != null) {
        require(lot.str("id") !in ids && lot["id"] != base["id"])
        require(instant(lot.str("expiry_date") + "T00:00:00Z") >= day)
    }
}

internal fun Json.checkTransferRevision(old: Json) {
    val form = obj("form")
    val prior = old.obj("form")
    require(this["movement_date"] == old["movement_date"])
    if (form["unit_code"] == prior["unit_code"]) require(obj("unit") == old.obj("unit"))
    val sameProduct = obj("product")["id"] == old.obj("product")["id"]
    fun Json.before(side: String) = if (side == "source") dec("source_after") + dec("quantity_base")
        else dec("destination_after") - dec("quantity_base")
    val sides = listOf("source", "destination")
    for (from in sides) for (to in sides) {
        if (prior.str(from).equals(form.str(to), true)) require(old.obj(from) == obj(to))
        if (sameProduct && old.obj(from)["id"] == obj(to)["id"]) {
            require(old.before(from).compareTo(before(to)) == 0)
        }
    }
    if (form["product"] == prior["product"]) require(obj("product") == old.obj("product"))
    if (!sameProduct) return
    require(obj("base_unit") == old.obj("base_unit"))
    if (obj("unit")["id"] == old.obj("unit")["id"]) require(this["conversion_to_base"] == old["conversion_to_base"])
    if (form["lot_number"] == prior["lot_number"]) require(this["lot"] == old["lot"])
}

private fun Json.entityDigest(id: String) = Canonical.computeDigest(listOf(str("review_digest"), id)).value

// Bind receipt IDs to the exclusion set without retaining merchant data across restarts.
internal fun Json.receiptExclusions(): List<String> {
    val terms = obj("terms")
    val action = RecordAction.from(str("action"))
    if (action.payroll) return payrollExclusions()
    if (action.returning) return returnIds(action).map { entityDigest(it) }
    val keys = if (action.opening) listOf("party")
        else if (action.singleWarehouse) listOf("product", "warehouse", "unit", "base_unit")
        else listOf("product", "source", "destination", "unit", "base_unit")
    val ids = listOf(obj("company").str("id"), obj("actor").str("id")) + keys.map { terms.obj(it).str("id") } +
        listOfNotNull((terms["lot"] as? Json)?.optional("id"))
    return ids.map { entityDigest(it) }
}

internal fun Json.verifyReceiptIds(action: RecordAction, excluded: List<String>) {
    if (action.payroll) return verifyPayrollReceipt(action, excluded)
    if (action.returning) {
        require(excluded.distinct().size == 7 && excluded.size == 7 && entityDigest(obj("record").str("id")) !in excluded)
        require(obj("record").str("number").safeReturnText())
        return
    }
    if (action.opening) {
        require(excluded.size == 3 && entityDigest(obj("record").str("id")) !in excluded)
        return
    }
    if (action.singleWarehouse) {
        require((if (action == RecordAction.OpeningStock) excluded.size == 6 else excluded.size in 6..7) && entityDigest(obj("record").str("id")) !in excluded)
        return
    }
    require(excluded.size in 7..8)
    val record = obj("record")
    val outgoing = record.str("id")
    val incoming = record.str("incoming_id")
    require(outgoing != incoming && entityDigest(outgoing) !in excluded && entityDigest(incoming) !in excluded)
}

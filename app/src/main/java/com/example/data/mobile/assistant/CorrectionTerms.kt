package com.example.data.mobile.assistant

// Match Account's six-place inventory valuation before describing the journal.
internal fun Json.openingCreatesJournal() =
    (dec("quantity_base") * obj("form").dec("unit_cost_base")).setScale(6, java.math.RoundingMode.HALF_UP).signum() > 0

internal fun Json.verifyCorrection(action: RecordAction, input: Json) {
    require(obj("form") == input && str("currency") == "ILS")
    require(!input.str("warehouse").equals("WH-TRANSIT", true))
    require((input.optional("unit_cost_base") != null) == action.priced)
    for (key in input.properties.keys) input.optional(key)?.let { require(it == it.trim()) }
    val ids = listOf("product", "warehouse", "unit").map { obj(it).str("id") }
    require(ids.distinct().size == ids.size && obj("base_unit").str("id") !in ids.take(2))
    val quantity = dec("quantity_base")
    val factor = dec("conversion_to_base")
    require(quantity.signum() > 0 && factor.signum() > 0 && (input.dec("quantity") * factor).compareTo(quantity) == 0)
    if (obj("unit")["id"] == obj("base_unit")["id"]) {
        require(obj("unit") == obj("base_unit") && str("conversion_to_base") == "1.000000")
    }
    if (action == RecordAction.OpeningStock) require(dec("warehouse_after") == quantity)
    else if (action.increasing) require(dec("warehouse_after") >= quantity)
    val day = instant(str("movement_date") + "T00:00:00Z")
    val lot = this["lot"] as? Json
    require(input.optional("lot_number") == lot?.str("number"))
    if (lot == null) {
        require(action != RecordAction.Dispose && input.optional("expiry_date") == null && optional("lot_after") == null)
        return
    }
    val expiry = instant(lot.str("expiry_date") + "T00:00:00Z")
    require((expiry < day) == (action == RecordAction.Dispose))
    val remaining = dec("lot_after")
    require(remaining <= dec("warehouse_after"))
    if (action.increasing) require(remaining >= quantity)
    if (lot.optional("id") == null) {
        require(action.increasing && input["expiry_date"] == lot["expiry_date"] && remaining == quantity)
    } else {
        require(action != RecordAction.OpeningStock)
        require(input.optional("expiry_date") == null && lot.str("id") !in ids && lot["id"] != obj("base_unit")["id"])
    }
}

internal fun Json.checkCorrectionRevision(old: Json, action: RecordAction) {
    val form = obj("form")
    val prior = old.obj("form")
    require(this["movement_date"] == old["movement_date"])
    for ((field, entity) in listOf("product" to "product", "warehouse" to "warehouse", "unit_code" to "unit")) {
        if (form[field] == prior[field]) require(obj(entity) == old.obj(entity))
    }
    val lot = this["lot"] as? Json
    val previous = old["lot"] as? Json
    val sameProduct = obj("product")["id"] == old.obj("product")["id"]
    if (lot?.optional("id") != null && lot["id"] == previous?.get("id")) {
        require(sameProduct && lot == previous)
    }
    if (!sameProduct) return
    require(obj("base_unit") == old.obj("base_unit"))
    if (obj("unit")["id"] == old.obj("unit")["id"]) require(this["conversion_to_base"] == old["conversion_to_base"])
    val sameLot = form["lot_number"] == prior["lot_number"]
    if (sameLot) require(lot?.optional("id") == previous?.optional("id"))
    if (obj("warehouse")["id"] != old.obj("warehouse")["id"]) return
    fun Json.before(key: String) = if (action.increasing) dec(key) - dec("quantity_base") else dec(key) + dec("quantity_base")
    require(before("warehouse_after") == old.before("warehouse_after"))
    if (sameLot && this["lot"] is Json) require(before("lot_after") == old.before("lot_after"))
}

package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP

internal enum class RecordAction(val key: String) {
    Customer("customer.create"), Vendor("vendor.create"), Product("product.create"),
    Quote("quotation.draft"), Sale("sale.draft"),
    Convert("quotation.convert"), EditCustomer("customer.edit"), EditVendor("vendor.edit");

    val update get() = this == Convert || this == EditCustomer || this == EditVendor
    val version get() = if (update) "update_version" else "record_version"

    val draft get() = this == Quote || this == Sale || this == Convert
    companion object {
        fun from(key: String) = entries.single { it.key == key }
    }
}

internal fun Json.optional(key: String) = (get(key) as? StrictJsonString)?.value
internal fun recordJson(fields: Map<String, Any?>) = StrictJsonParser.parseObject(CanonicalJsonSerializer.serialize(fields))

internal fun Json.verifyRecord(action: RecordAction, input: Json) {
    require(str("action") == action.key)
    val terms = obj("terms")
    val commitment = Json(properties.filterKeys { it == "action" || it == "terms" })
    require(CanonicalJsonSerializer.computeDigest(commitment).value == str("review_digest"))
    if (action.update) return terms.verifyUpdate(action, input)
    require(terms.str("currency") == "ILS")
    if (!action.draft) {
        require(listOf("name_ar", "name_en").any { !input.optional(it).isNullOrBlank() })
        for ((key, value) in input.properties) {
            val normalized = if (action == RecordAction.Vendor && key == "code" && value is StrictJsonString)
                // Account normalizes vendor codes with PHP strtoupper (ASCII only).
                StrictJsonString(value.value.map { if (it in 'a'..'z') it.uppercaseChar() else it }.joinToString("")) else value
            require(terms[key] == value || terms[key] == normalized)
        }
        return
    }
    require(input == terms.obj("form"))
    val date = terms.str("issue_date")
    val issued = instant(date + "T00:00:00Z")
    input.optional(if (action == RecordAction.Quote) "expiry_date" else "due_date")?.let {
        require(instant(it + "T00:00:00Z") >= issued)
    }
    val lines = terms.rows("lines")
    val requested = input.rows("lines")
    require(lines.size == requested.size)
    terms.verifyTotals(requested)
}

private fun Json.verifyTotals(requested: List<Json>? = null) {
    val terms = this
    var subtotal = BigDecimal.ZERO
    var taxes = BigDecimal.ZERO
    var total = BigDecimal.ZERO
    for ((index, line) in rows("lines").withIndex()) {
        require(line.dec("quantity").signum() > 0)
        if (requested == null) require(line.str("basis") == "quotation")
        else {
            val source = requested[index]
            require((line["tax"] as? Json)?.optional("code") == source.optional("tax_code"))
            require(line.dec("quantity").compareTo(source.dec("quantity")) == 0)
            val manual = source.optional("unit_price")
            require(line.str("basis") == if (manual == null) "catalogue" else "manual")
            if (manual != null) require(line.str("unit_price") == manual)
        }
        val base = (line.dec("quantity") * line.dec("unit_price")).setScale(2, HALF_UP)
        val tax = line["tax"] as? Json
        val rate = tax?.dec("rate")?.movePointLeft(2) ?: BigDecimal.ZERO
        val inclusive = tax?.str("calculation") == "inclusive"
        val charge = if (inclusive) base - base.divide(BigDecimal.ONE + rate, 2, HALF_UP)
            else (base * rate).setScale(2, HALF_UP)
        val gross = if (inclusive) base else base + charge
        require(charge == line.dec("tax_amount") && gross == line.dec("total"))
        subtotal += base
        taxes += charge
        total += gross
    }
    require(subtotal == terms.dec("subtotal") && taxes == terms.dec("tax_amount") && total == terms.dec("total"))
}

/** Bind exact selectors across revisions, including moved and repeated lines. */
internal fun Json.verifyRecordIdentities(previous: Json?, action: RecordAction) {
    if (action.update) {
        if (previous == null) return
        val old = previous.obj("terms")
        val next = obj("terms")
        val changing = if (action == RecordAction.Convert) setOf("form", "warehouse", "issue_date", "due_date")
            else setOf("form", "after")
        require(old.properties - changing == next.properties - changing)
        val selector = if (action == RecordAction.Convert) "quotation_number" else "party"
        require(old.obj("form")[selector] == next.obj("form")[selector])
        if (action == RecordAction.Convert && old["form"] == next["form"]) require(old["warehouse"] == next["warehouse"])
        return
    }
    val bindings = mutableMapOf<Pair<String, String?>, String>()
    fun bind(kind: String, query: String?, resolved: Json) {
        val id = resolved.str("id")
        require(bindings.getOrPut(kind to query) { id } == id)
    }
    for (review in listOfNotNull(previous, this)) {
        val terms = review.obj("terms")
        if (action == RecordAction.Product) bind("unit", terms.str("unit_code"), terms.obj("unit"))
        if (!action.draft) continue
        val form = terms.obj("form")
        bind("customer", form.str("customer"), terms.obj("customer"))
        if (action == RecordAction.Sale) bind("warehouse", form.optional("warehouse"), terms.obj("warehouse"))
        for ((source, line) in form.rows("lines").zip(terms.rows("lines"))) {
            bind("product", source.str("product"), line.obj("product"))
            val code = source.optional("unit_code")
            if (code == null) bind("default_unit", line.obj("product").str("id"), line.obj("unit"))
            else bind("unit", code, line.obj("unit"))
        }
    }
}

private fun Json.verifyUpdate(action: RecordAction, input: Json) {
    require(obj("form") == input)
    if (action == RecordAction.Convert) {
        require(str("currency") == "ILS")
        fun midnight(day: String) = instant(day + "T00:00:00Z")
        val today = midnight(str("issue_date"))
        val source = obj("source")
        require(midnight(source.str("issue_date")) <= today)
        source.optional("expiry_date")?.let { require(midnight(it) >= today) }
        require(midnight(str("due_date")) == today + 30L * 86400000)
        verifyTotals()
    } else {
        val before = obj("before")
        val after = obj("after")
        require(before != after && before.properties + input.obj("changes").properties == after.properties)
        require(obj("party").str("label") == (before.optional("name_ar") ?: before.optional("name_en")))
    }
}

// Only the digest travels to encrypted storage. The source and result ids must differ on conversion.
internal fun Json.targetDigest(action: RecordAction): String {
    val target = if (action == RecordAction.Convert) obj("source").pick("id")
        else mapOf("id" to obj("party").str("id"), "number" to optional("code"))
    return CanonicalJsonSerializer.computeDigest(target).value
}

internal fun Json.verifyTarget(action: RecordAction, digest: String) {
    val record = obj("record")
    if (action == RecordAction.Convert) {
        require(record["number"] === StrictJsonNull && CanonicalJsonSerializer.computeDigest(record.pick("id")).value != digest)
    } else require(CanonicalJsonSerializer.computeDigest(record).value == digest)
}

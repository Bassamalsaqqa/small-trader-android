package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP

internal enum class RecordProfile(val version: String) {
    Create("record_version"), Change("update_version"), Catalog("catalog_version"), Drafts("draft_version"),
    Directories("directory_version"), Quotes("quote_version"), Purchases("purchase_version"),
    Posting("posting_version"), Receiving("receiving_version"), Openings("opening_version"), Inventory("inventory_version"), Corrections("correction_version"),
    PayrollReversal("payroll_reversal_version"),
    Payroll("payroll_version"), Staff("staff_version"), Returns("return_version"), StockOpenings("stock_opening_version"), Amendments("amendment_version")
}

internal enum class RecordAction(val key: String, val profile: RecordProfile = RecordProfile.Create) {
    Customer("customer.create"), Vendor("vendor.create"), Product("product.create"),
    Quote("quotation.draft"), Sale("sale.draft"),
    Convert("quotation.convert", RecordProfile.Change), EditCustomer("customer.edit", RecordProfile.Change),
    EditVendor("vendor.edit", RecordProfile.Change), EditProduct("product.edit", RecordProfile.Catalog),
    EditSale("sale.edit", RecordProfile.Drafts), EditQuote("quotation.edit", RecordProfile.Drafts),
    CreateUnit("unit.create", RecordProfile.Directories), RenameUnit("unit.edit", RecordProfile.Directories),
    CreateWarehouse("warehouse.create", RecordProfile.Directories), RenameWarehouse("warehouse.edit", RecordProfile.Directories),
    MarkSent("quotation.mark_sent", RecordProfile.Quotes), Reopen("quotation.reopen", RecordProfile.Quotes),
    Accept("quotation.accept", RecordProfile.Quotes), Reject("quotation.reject", RecordProfile.Quotes),
    PurchaseDraft("purchase.draft", RecordProfile.Purchases),
    Transfer("stock.transfer", RecordProfile.Inventory), EditPurchase("purchase.edit", RecordProfile.Amendments),
    CreditSale("sale.post_credit", RecordProfile.Posting),
    ReceivePurchase("purchase.receive_unpaid", RecordProfile.Receiving),
    CustomerOpening("customer.opening", RecordProfile.Openings),
    VendorOpening("vendor.opening", RecordProfile.Openings),
    ReverseAdvance("employee.advance.reverse", RecordProfile.PayrollReversal),
    ReverseEntry("salary.entry.reverse", RecordProfile.PayrollReversal),
    ReversePayment("salary.payment.reverse", RecordProfile.PayrollReversal),
    Advance("employee.advance", RecordProfile.Payroll), SalaryEntry("salary.entry", RecordProfile.Payroll),
    SalaryPayment("salary.payment", RecordProfile.Payroll),
    EmployeeCreate("employee.create", RecordProfile.Staff), EmployeeEdit("employee.edit", RecordProfile.Staff),
    SaleReturn("sale.return", RecordProfile.Returns),
    PurchaseReturn("purchase.return", RecordProfile.Returns),
    OpeningStock("stock.opening", RecordProfile.StockOpenings),
    Increase("stock.increase", RecordProfile.Corrections),
    PricedIncrease("stock.increase_priced", RecordProfile.Corrections),
    Decrease("stock.decrease", RecordProfile.Corrections),
    Damage("stock.damage", RecordProfile.Corrections),
    Dispose("stock.dispose", RecordProfile.Corrections);

    val posting get() = this == CreditSale || this == ReceivePurchase
    val opening get() = profile == RecordProfile.Openings
    val payrollReversal get() = profile == RecordProfile.PayrollReversal
    val payroll get() = payrollReversal || profile == RecordProfile.Payroll
    val employee get() = profile == RecordProfile.Staff
    val returning get() = profile == RecordProfile.Returns
    val excludesEntities get() = movement || opening || returning || payroll
    val correction get() = profile == RecordProfile.Corrections
    val singleWarehouse get() = correction || this == OpeningStock
    val priced get() = this == PricedIncrease || this == OpeningStock
    val movement get() = singleWarehouse || this == Transfer
    val increasing get() = this == Increase || priced

    val directory get() = profile == RecordProfile.Directories
    val quoteStatus get() = profile == RecordProfile.Quotes
    val newDirectory get() = this == CreateUnit || this == CreateWarehouse
    val purchase get() = this == PurchaseDraft || this == EditPurchase
    val bindsTarget get() = update && this != PurchaseDraft && !excludesEntities

    val editingDraft get() = profile == RecordProfile.Drafts || this == EditPurchase
    val documentType get() = when (this) {
        EditPurchase -> PurchaseDraft
        EditSale -> Sale
        EditQuote -> Quote
        else -> this
    }

    val update get() = profile != RecordProfile.Create
    val version get() = profile.version

    val draft get() = purchase || editingDraft || this == Quote || this == Sale || this == Convert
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
    if (action.posting) {
        require(terms.obj("source").str("id") !in listOf(obj("company").str("id"), obj("actor").str("id")))
        return terms.verifyPosting(action, input)
    }
    if (action.payroll) return verifyPayroll(action, input)
    if (action.employee) return terms.verifyEmployee(action, input)
    if (action.returning) return verifyReturn(action, input)
    if (action.opening) return terms.verifyOpening(action, input)
    if (action.singleWarehouse) return terms.verifyCorrection(action, input)
    if (action == RecordAction.Transfer) return terms.verifyTransfer(input)
    if (action.directory) return terms.verifyDirectory(action, input)
    if (action.quoteStatus) return terms.verifyQuote(action, input)
    if (action.purchase) return terms.verifyDraftValues(action, input)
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
    terms.verifyDraftValues(action, input)
}

internal fun Json.verifyDraftValues(action: RecordAction, input: Json) {
    val terms = this
    require(terms.str("currency") == "ILS")
    require(input == terms.obj("form"))
    if (action.purchase) {
        val reference = input.str("vendor_invoice_number")
        require(reference.isNotBlank() && reference == reference.trim() && reference != "0")
    }
    val date = terms.str(if (action.purchase) "purchase_date" else "issue_date")
    val issued = instant(date + "T00:00:00Z")
    input.optional(if (action == RecordAction.Quote) "expiry_date" else "due_date")?.let {
        require(instant(it + "T00:00:00Z") >= issued)
    }
    val lines = terms.rows("lines")
    val requested = input.rows("lines")
    require(lines.size == requested.size)
    terms.verifyTotals(requested, action.purchase)
}

private fun Json.verifyTotals(requested: List<Json>? = null, purchase: Boolean = false) {
    val price = if (purchase) "unit_cost" else "unit_price"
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
            val manual = source.optional(price)
            if (!purchase) require(line.str("basis") == if (manual == null) "catalogue" else "manual")
            if (manual != null) require(line.str(price) == manual)
        }
        val base = (line.dec("quantity") * line.dec(price)).setScale(2, HALF_UP)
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
internal fun Json.verifyRecordIdentities(previous: Json?, action: RecordAction, verifiedHandoff: Boolean = false) {
    if (action.posting) {
        require(previous == null)
        return
    }
    if (action.payroll) {
        if (previous != null) {
            require(this["actor"] == previous["actor"] && this["company"] == previous["company"])
            obj("terms").verifyPayrollRevision(action, previous.obj("terms"))
        }
        return
    }
    if (action.employee) {
        if (previous != null) {
            val terms = obj("terms")
            val old = previous.obj("terms")
            require(terms["code"] == old["code"] && terms["before"] == old["before"] && terms["after"] != old["after"])
        }
        return
    }
    if (action.returning) {
        if (previous != null) obj("terms").verifyReturnRevision(previous.obj("terms"))
        return
    }
    if (action.opening) {
        if (previous != null) {
            val party = obj("terms").obj("party")
            val old = previous.obj("terms").obj("party")
            require(party == old)
        }
        return
    }
    if (action.singleWarehouse) {
        if (previous != null) obj("terms").checkCorrectionRevision(previous.obj("terms"), action)
        return
    }
    if (action == RecordAction.Transfer) {
        if (previous != null) obj("terms").checkTransferRevision(previous.obj("terms"))
        return
    }
    if (action.directory || action.quoteStatus) {
        if (previous == null) return
        val old = previous.obj("terms")
        val next = obj("terms")
        if (action.directory) require(old["code"] == next["code"] && old["before"] == next["before"])
        else require(old == next)
        return
    }
    if (action.update && !action.purchase) {
        if (previous == null) return
        val old = previous.obj("terms")
        val next = obj("terms")
        val changing = if (action == RecordAction.Convert) setOf("form", "warehouse", "issue_date", "due_date")
            else setOf("form", "after")
        require(old.properties - changing == next.properties - changing)
        val selector = when (action) {
            RecordAction.Convert -> "quotation_number"
            RecordAction.EditProduct -> "sku"
            else -> "party"
        }
        require(old.obj("form")[selector] == next.obj("form")[selector])
        if (action == RecordAction.Convert && old["form"] == next["form"]) require(old["warehouse"] == next["warehouse"])
        return
    }
    verifyDraftBindings(listOfNotNull(previous, this).map { it.obj("terms") }, action,
        pinnedSale = verifiedHandoff || previous != null)
}

// A verified handoff or saved invoice can resolve one display name to several products.
// While a duplicate name is still used, both positions must retain their products.
// Once every occurrence is replaced or removed, ordinary selector checks apply.
private fun pinnedSaleProducts(snapshots: List<Json>): Map<Int, String> {
    val original = snapshots.first().rows("lines")
    val inputs = snapshots.first().obj("form").rows("lines")
    val groups = inputs.indices.groupBy { inputs[it].str("product") }
    val pins = mutableMapOf<Int, String>()
    for ((name, indices) in groups) {
        if (indices.map { original[it].obj("product").str("id") }.distinct().size < 2) continue
        for (i in indices) {
            require(original[i].obj("product").str("label") == name)
            pins[i] = name
        }
    }
    if (pins.isEmpty()) return pins
    for (snapshot in snapshots.drop(1)) {
        val lines = snapshot.rows("lines")
        val selectors = snapshot.obj("form").rows("lines").map { it.str("product") }.toSet()
        for ((i, name) in pins) {
            if (name !in selectors) continue
            val line = requireNotNull(lines.getOrNull(i))
            // Unit selection is independent. The bindings below validate unchanged codes and defaults.
            require(line["product"] == original[i]["product"])
        }
    }
    return pins
}

internal fun verifyDraftBindings(snapshots: List<Json>, action: RecordAction, pinnedSale: Boolean = false) {
    val pins = if (action == RecordAction.Sale && pinnedSale) pinnedSaleProducts(snapshots) else emptyMap()
    val bindings = mutableMapOf<Pair<String, String?>, String>()
    fun bind(kind: String, query: String?, resolved: Json) {
        val id = resolved.str("id")
        require(bindings.getOrPut(kind to query) { id } == id)
    }
    for (terms in snapshots) {
        if (action == RecordAction.Product) bind("unit", terms.str("unit_code"), terms.obj("unit"))
        if (!action.draft) continue
        val form = terms.obj("form")
        val party = if (action.purchase) "vendor" else "customer"
        bind(party, form.str(party), terms.obj(party))
        if (action == RecordAction.Sale || action.purchase) bind("warehouse", form.optional("warehouse"), terms.obj("warehouse"))
        val lines = terms.rows("lines")
        for ((i, source) in form.rows("lines").withIndex()) {
            val line = lines[i]
            val selector = source.str("product")
            if (selector in pins.values) require(pins[i] == selector)
            else bind("product", selector, line.obj("product"))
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
        val product = action == RecordAction.EditProduct
        if (product) {
            require(str("currency") == "ILS" && str("sku") == input.str("sku"))
            require(str("sku").trim() == str("sku"))
        }
        val target = obj(if (product) "product" else "party")
        require(target.str("label") == (before.optional("name_ar") ?: before.optional("name_en")))
    }
}

// Only the digest travels to encrypted storage. The source and result ids must differ on conversion.
internal fun Json.targetDigest(action: RecordAction): String {
    if (action.employee) return CanonicalJsonSerializer.computeDigest(
        mapOf("id" to (this["before"] as? Json)?.str("id"), "number" to str("code"))).value
    if (action.directory || action.quoteStatus) {
        val target = when {
            action.newDirectory -> mapOf("number" to str("code"))
            action.directory -> mapOf("id" to obj("before").str("id"), "number" to str("code"))
            else -> mapOf("id" to obj("source").str("id"), "number" to obj("form").str("quotation_number"))
        }
        return CanonicalJsonSerializer.computeDigest(target).value
    }
    if (action.posting) return CanonicalJsonSerializer.computeDigest(obj("source").pick("id")).value
    if (action.editingDraft) return CanonicalJsonSerializer.computeDigest(Json(obj("source").properties - "operation_ref")).value
    val target = if (action == RecordAction.Convert) obj("source").pick("id")
        else if (action == RecordAction.EditProduct) mapOf("id" to obj("product").str("id"), "number" to str("sku"))
        else mapOf("id" to obj("party").str("id"), "number" to optional("code"))
    return CanonicalJsonSerializer.computeDigest(target).value
}

internal fun Json.verifyTarget(action: RecordAction, digest: String) {
    val record = obj("record")
    if (action.posting) {
        require(CanonicalJsonSerializer.computeDigest(record.pick("id")).value == digest)
        val number = record.str("number")
        require(number.isNotBlank() && number == number.trim())
        return
    }
    if (action == RecordAction.EmployeeCreate) {
        require(CanonicalJsonSerializer.computeDigest(mapOf("id" to null, "number" to record.str("number"))).value == digest)
        return
    }
    if (action.newDirectory) {
        require(CanonicalJsonSerializer.computeDigest(record.pick("number")).value == digest)
        return
    }
    if (action == RecordAction.Convert) {
        require(record["number"] === StrictJsonNull && CanonicalJsonSerializer.computeDigest(record.pick("id")).value != digest)
    } else require(CanonicalJsonSerializer.computeDigest(record).value == digest)
}

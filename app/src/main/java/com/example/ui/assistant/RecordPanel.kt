package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.model.AppLanguage

private fun languageName(code: String) = if (code == "ar") "العربية" else "English"

private fun Json.labelOf(key: String) = obj(key).str("label")

@Composable
private fun RecordTerms(lang: AppLanguage, action: RecordAction, terms: Json, snapshot: Boolean = false) = with(lang) {
    val conversion = action == RecordAction.Convert
    if (action.payrollReversal) {
        val source = terms.obj("source")
        val employee = terms.obj("employee")
        Text(isolate(employee.str("label")) + " · " + isolate(employee.str("code")))
        Text(tr("المستند الأصلي", "Original document") + " · " + isolate(source.str("number")) + " · " + isolate(source.str("date")))
        Text(tr("تاريخ العكس", "Reversal date") + " · " + isolate(terms.str("date")))
        Text(tr("السبب", "Reason") + " · " + isolate(terms.obj("form").str("reason")))
        val amount = isolate(terms.str("amount") + " ILS")
        if (action == RecordAction.ReverseEntry) {
            val period = terms.obj("period")
            Text(isolate(period.str("start") + " – " + period.str("end")))
            Text(tr("إلغاء مصروف الراتب", "Remove salary expense") + " · " + isolate(period.str("earned") + " ILS"))
            Text(tr("إلغاء صافي المستحق دون حركة نقدية", "Remove net payable without cash movement") + " · " + amount)
            (terms["allocation"] as? Json)?.let {
                Text(tr("إعادة المبلغ إلى رصيد السلفة", "Restore advance outstanding") + " · " +
                    isolate(it.str("number")) + " · " + isolate(it.str("amount") + " ILS"))
            }
        } else {
            Text(tr("زيادة رصيد الحساب في الدفاتر", "Increase cash in books") + " · " + isolate(terms.labelOf("account")) + " · " + amount)
            if (action == RecordAction.ReversePayment) Text(tr("إعادة المبلغ المستحق للراتب", "Reopen salary payable") +
                " · " + isolate(terms.obj("allocation").str("number")) + " · " + amount)
            else Text(tr("إلغاء السلفة المستحقة على الموظف", "Remove advance receivable") + " · " + amount)
        }
        Text(tr("تصحيح دفتري فقط. لن تُحوّل أموال ولن يُتواصل مع أحد.", "Ledger correction only. No money is transferred and nobody is contacted."))
        return@with
    }
    if (action.payroll) {
        val form = terms.obj("form")
        Text(isolate(terms.labelOf("employee")) + " · " + isolate(form.str("employee_code")))
        Text(tr("تاريخ الترحيل", "Posting date") + " · " + isolate(terms.str("date")))
        if (action == RecordAction.SalaryEntry) {
            Text(tr("من", "From") + " " + isolate(form.str("period_start")) +
                tr(" إلى ", " to ") + isolate(form.str("period_end")))
            Text(tr("الراتب الأساسي", "Base salary") + " · " + isolate(form.str("base_salary") + " ILS"))
            Text(tr("المكافأة", "Bonus") + " · " + isolate(form.str("bonus") + " ILS"))
            Text(tr("الخصم", "Deduction") + " · " + isolate(form.str("deduction") + " ILS"))
            Text(tr("المستحق قبل السلفة", "Earned before advance") + " · " + isolate(terms.str("earned") + " ILS"))
        } else {
            Text(tr("حساب الدفع", "Cash account") + " · " + isolate(terms.labelOf("account")))
            Text(tr("يخرج من الحساب", "Cash leaving account") + " · " + isolate(form.str("amount") + " ILS"))
        }
        for (key in listOf("advance", "salary")) {
            val source = terms[key] as? Json ?: continue
            Text((if (key == "advance") tr("السلفة", "Advance") else tr("الراتب", "Salary")) +
                " · " + isolate(source.str("number")))
            Text(tr("المتبقي قبل", "Outstanding before") + " · " + isolate(source.str("outstanding") + " ILS"))
            if (key == "advance") Text(tr("المخصوم من الراتب", "Applied to salary") + " · " + isolate(form.str("advance_amount") + " ILS"))
            Text(tr("المتبقي بعد", "Remaining after") + " · " + isolate(source.str("remaining") + " ILS"))
        }
        if (action == RecordAction.SalaryEntry) {
            Text(tr("صافي الراتب المستحق دون دفع نقدي", "Net salary owed, no cash payment") + " · " + isolate(terms.str("net") + " ILS"))
        }
        return@with
    }
    if (action.employee) {
        Text(tr("رمز الموظف", "Employee code") + " · " + isolate(terms.str("code")))
        val before = terms["before"] as? Json
        val after = terms.obj("after")
        for ((key, label) in listOf("name" to tr("الاسم", "Name"), "phone" to tr("الهاتف", "Phone"),
            "job_title" to tr("المسمى الوظيفي", "Job title"), "hire_date" to tr("تاريخ التعيين", "Hire date"))) {
            val empty = tr("غير محدد", "Not set")
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (before != null && before[key] != after[key]) {
                Text(tr("قبل", "Before") + " · " + (before.optional(key)?.let(::isolate) ?: empty))
                Text(tr("بعد", "After") + " · " + (after.optional(key)?.let(::isolate) ?: tr("مسح القيمة", "Clear value")))
            } else Text(after.optional(key)?.let(::isolate) ?: empty)
        }
        Text(tr("تُحفظ بيانات الموظف فقط دون تغيير الراتب أو الحسابات.",
            "Only employee details change. Salary and accounting stay unchanged."))
        return@with
    }
    if (action.returning) {
        val form = terms.obj("form")
        val sale = action == RecordAction.SaleReturn
        val source = terms.obj(action.sourceKey)
        Text((if (sale) tr("فاتورة البيع", "Sale invoice") else tr("رقم الشراء الداخلي", "Internal purchase number")) +
            " · " + isolate(source.str("number")) + " · " + isolate(source.str("date")))
        Text(terms.labelOf(action.counterpartyKey))
        Text(terms.labelOf("product") + " · " + isolate(form.str("sku")))
        Text(tr("المخزن", "Warehouse") + " · " + terms.labelOf("warehouse"))
        Text((if (sale) tr("المباع", "Sold") else tr("المشترى", "Purchased")) + " · " +
            isolate(terms.str(action.originalQuantity)) + " " + terms.str("unit_label"))
        Text(tr("المرتجع سابقًا", "Already returned") + " · " + isolate(terms.str("returned")))
        Text(tr("المرتجع الآن", "Returning now") + " · " + isolate(form.str("quantity")) + " " + terms.str("unit_label"))
        Text(tr("بالوحدة الأساسية", "Base quantity") + " · " + isolate(terms.str("quantity_base")))
        Text(tr("المتبقي للإرجاع", "Still returnable") + " · " + isolate(terms.str("remaining")))
        Text(tr("تاريخ الإرجاع", "Return date") + " · " + isolate(terms.str("return_date")))
        Text(tr("السبب", "Reason") + " · " + form.str("reason"))
        for ((field, label) in listOf("subtotal" to tr("المجموع الفرعي", "Subtotal"), "discount" to tr("الخصم", "Discount"),
            "tax" to tr("الضريبة", "Tax"), "total" to tr("الإجمالي", "Total"))) {
            Text(label + " · " + isolate(terms.str(field) + " ILS"))
        }
        Text(if (sale) tr("تعود البضاعة للمخزن وينخفض دين الزبون. لا ردّ نقدي.",
            "Goods return to stock and the customer owes less. No cash refund.")
        else tr("تخرج البضاعة من المخزن وينخفض ديننا للمورد. لا استرداد نقدي.",
            "Goods leave stock and we owe the supplier less. No cash refund."))
        Text(tr("المستحق قبل الإرجاع", "Due before") + " · " + isolate(terms.str("outstanding_before") + " ILS"))
        Text(tr("المستحق بعد الإرجاع", "Due after") + " · " + isolate(terms.str("outstanding_after") + " ILS"))
        return@with
    }
    if (action.opening) {
        val form = terms.obj("form")
        Text(terms.labelOf("party") + " · " + isolate(form.str("party_code")))
        Text(if (action == RecordAction.CustomerOpening) tr("على الزبون للمحل", "Customer owes this shop")
            else tr("على المحل للمورد", "This shop owes the supplier"), style = MaterialTheme.typography.titleMedium)
        Text(isolate(form.str("amount") + " ILS"), style = MaterialTheme.typography.titleLarge)
        Text(tr("تاريخ الرصيد", "Opening date") + " · " + isolate(form.str("opening_date")))
        Text(tr("الاستحقاق", "Due date") + " · " + isolate(form.optional("due_date") ?: "—"))
        Text(tr("المرجع الأصلي", "Original reference") + " · " + isolate(form.optional("original_reference") ?: "—"))
        Text(tr("ترحيل رصيد سابق فقط، دون بيع أو شراء أو حركة نقدية أو مخزنية.",
            "Posts a prior balance only. No sale, purchase, cash or stock movement."))
        return@with
    }
    if (action.movement) {
        val form = terms.obj("form")
        Text(tr("الصنف", "Product") + " · " + isolate(form.str("product")) + " → " + terms.labelOf("product"))
        if (action.singleWarehouse) {
            Text(action.recordTitle(lang), style = MaterialTheme.typography.titleMedium)
            Text(tr("المخزن", "Warehouse") + " · " + isolate(form.str("warehouse")) + " → " + terms.labelOf("warehouse"))
            Text((if (action == RecordAction.OpeningStock) tr("المخزون الافتتاحي", "Opening stock") else tr("الرصيد بعد التصحيح", "Stock after correction")) + " · " + isolate(terms.str("warehouse_after")) + " " + terms.labelOf("base_unit"))
            form.optional("unit_cost_base")?.let { Text(tr("تكلفة الوحدة المعتمدة", "Authorized unit cost") + " · " + isolate(it + " ILS")) }
        } else for (key in listOf("source", "destination")) {
            val label = if (key == "source") tr("من مخزن", "From warehouse") else tr("إلى مخزن", "To warehouse")
            Text(label + " · " + isolate(form.str(key)) + " → " + terms.labelOf(key), style = MaterialTheme.typography.titleMedium)
            Text(tr("الرصيد بعد النقل", "Stock after transfer") + " · " + isolate(terms.str(key + "_after")) + " " + terms.labelOf("base_unit"))
        }
        Text(tr("الكمية", "Quantity") + " · " + isolate(form.str("quantity")) + " " + terms.labelOf("unit") +
            " (" + isolate(form.str("unit_code")) + ")")
        Text(tr("التحويل للوحدة الأساسية", "Base unit conversion") + " · " +
            isolate(form.str("quantity") + " × " + terms.str("conversion_to_base") + " = " + terms.str("quantity_base")) +
            " " + terms.labelOf("base_unit"))
        (terms["lot"] as? Json)?.let {
            if (action.singleWarehouse) {
                Text(if (it.optional("id") == null) tr("تشغيلة جديدة", "New lot") else tr("تشغيلة موجودة", "Existing lot"))
                Text((if (action == RecordAction.OpeningStock) tr("رصيد التشغيلة الافتتاحي", "Opening lot balance") else tr("رصيد التشغيلة بعد التصحيح", "Lot after correction")) + " · " + isolate(terms.str("lot_after")) + " " + terms.labelOf("base_unit"))
            }
            Text(tr("رقم التشغيلة", "Lot number") + " · " + isolate(it.str("number")))
            Text(tr("الصلاحية", "Expires") + " · " + isolate(it.str("expiry_date")))
        }
        Text(tr("تاريخ الحركة", "Movement date") + " · " + isolate(terms.str("movement_date")))
        Text(tr("السبب", "Reason") + " · " + form.str("reason"))
        if (action == RecordAction.OpeningStock) {
            Text(if (!terms.openingCreatesJournal()) tr(
                "تُقرّب القيمة الافتتاحية إلى صفر. سيُضاف المخزون دون قيد محاسبي.",
                "The opening value rounds to zero. Approval adds stock without a journal entry.")
            else tr("سيُضاف المخزون. تُسجّل القيمة الموجبة مدينةً للمخزون ودائنةً لحقوق الملكية الافتتاحية.",
                "Approval adds stock. A positive value debits Inventory and credits Opening Balance Equity."))
        } else if (action.correction) Text(tr("سيُرحّل التصحيح وأي قيد محاسبي ناتج عن تقييم المخزون.",
            "Approval posts this correction and any accounting entry required by stock valuation."))
        else Text(tr("عند التأكيد سينتقل المخزون بين المخزنين.", "Confirming moves stock between these warehouses."))
        return@with
    }
    if (action.directory) {
        Text(tr("الرمز", "Code") + " · " + isolate(terms.str("code")))
        val before = terms["before"] as? Json
        val after = terms.obj("after")
        for ((key, title) in listOf("name_ar" to tr("الاسم بالعربية", "Arabic name"),
            "name_en" to tr("الاسم بالإنجليزية", "English name"))) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (before != null) Text(tr("قبل", "Before") + " · " + (before.optional(key) ?: "—"))
            Text(tr("بعد", "After") + " · " + (after.optional(key)?.let(::isolate) ?: "—"))
        }
        if (after["allows_fraction"] != null) {
            Text(if (after.require("allows_fraction").asBoolean()) tr("تسمح بالكسور", "Fractions allowed")
                else tr("أعداد صحيحة فقط", "Whole numbers only"))
            Text(tr("المنازل العشرية", "Decimal places") + " · " + after.require("decimal_places").asInt())
        }
        Text(tr("لا تغيير للكميات أو القيود.", "No change to stock quantities or ledger entries."))
        return@with
    }
    if (action.quoteStatus) {
        val source = terms.obj("source")
        Text(tr("رقم عرض السعر", "Quotation number") + " · " + isolate(terms.obj("form").str("quotation_number")))
        Text(tr("الزبون", "Customer") + " · " + terms.labelOf("customer"))
        Text(tr("تاريخ العرض", "Quotation date") + " · " + isolate(source.str("issue_date")))
        Text(tr("انتهاء العرض", "Expires") + " · " + (source.optional("expiry_date")?.let { isolate(it) } ?: tr("غير محدد", "None")))
        Text(tr("الإجمالي", "Total") + " · " + isolate(terms.str("total") + " ILS"))
        Text(tr("قبل", "Before") + " · " + lifecycleLabel(terms.str("before_status")))
        Text(tr("بعد", "After") + " · " + lifecycleLabel(terms.str("after_status")))
        Text(tr("تسجيل الحالة فقط. لن تُرسل رسالة ولن تُنشأ فاتورة.", "Status only. No message will be sent and no invoice created."))
        return@with
    }
    if (action.update && !conversion && !action.purchase) {
        val product = action == RecordAction.EditProduct
        if (product) {
            Text(tr("رمز الصنف", "SKU") + " · " + isolate(terms.str("sku")) + " → " + terms.labelOf("product"))
            Text(tr("الوحدة", "Unit") + " · " + isolate(terms.str("unit_code")))
        } else {
            Text(terms.obj("form").str("party") + " → " + terms.labelOf("party"))
            Text(tr("الرمز", "Code") + " · " + isolate(terms.optional("code") ?: "—"))
        }
        Text(tr("العملة", "Currency") + " · " + isolate(terms.optional("currency") ?: "—"))
        val before = terms.obj("before")
        val after = terms.obj("after")
        val names = listOf("name_ar" to tr("الاسم بالعربية", "Arabic name"),
            "name_en" to tr("الاسم بالإنجليزية", "English name"))
        val details = if (product) listOf("sale_price" to tr("سعر البيع", "Sale price"))
            else listOf("phone" to tr("الهاتف", "Phone"), "preferred_locale" to tr("اللغة المفضلة", "Preferred language"))
        for ((key, label) in names + details) {
            HorizontalDivider()
            fun display(value: Json): String {
                val raw = value.optional(key) ?: return "—"
                return when (key) {
                    "sale_price" -> isolate("$raw ILS")
                    "phone", "name_en" -> isolate(raw)
                    "preferred_locale" -> languageName(raw)
                    else -> raw
                }
            }
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (before[key] == after[key]) Text(display(after) + tr(" · دون تغيير", " · Unchanged"))
            else {
                Text(tr("قبل", "Before") + " · " + display(before))
                Text(tr("بعد", "After") + " · " + display(after))
            }
        }
        if (product) Text(tr("لن تتغير التكلفة أو الكمية أو الضريبة أو الوحدة أو الباركود.",
            "Cost, stock, tax, unit and barcode stay unchanged."))
        else Text(tr("لا تغيير مالي ولا إرسال رسائل.", "No financial changes or messages."))
    } else if (!action.draft) {
        terms.optional("name_ar")?.let { Text(tr("الاسم بالعربية", "Arabic name") + " · " + it) }
        terms.optional("name_en")?.let { Text(tr("الاسم بالإنجليزية", "English name") + " · " + it) }
        if (action == RecordAction.Product) {
            terms.optional("sku")?.let { Text(tr("رمز الصنف", "SKU") + " · " + isolate(it)) }
            terms.optional("barcode")?.let { Text(tr("باركود", "Barcode") + " · " + isolate(it)) }
            Text(tr("الوحدة", "Unit") + " · " + terms.str("unit_code") + " → " + terms.labelOf("unit"))
            Text(tr("سعر البيع", "Sale price") + " · " +
                (terms.optional("sale_price")?.let { isolate("$it ILS") } ?: tr("غير محدد", "Not set")))
            Text(if (terms.require("track_expiry").asBoolean()) tr("مع تتبّع الصلاحية", "Expiry tracking on")
                else tr("بدون تتبّع الصلاحية", "Expiry tracking off"))
            Text(tr("لا تُسجّل حركة مخزون.", "No stock movement."))
        } else {
            terms.optional("code")?.let { Text(tr("الرمز", "Code") + " · " + isolate(it)) }
            terms.optional("phone")?.let { Text(tr("الهاتف", "Phone") + " · " + isolate(it)) }
            Text(tr("اللغة المفضلة", "Preferred language") + " · " + terms.str("preferred_locale"))
            Text(tr("بالشيكل دون رصيد افتتاحي.", "ILS account without an opening balance."))
        }
    } else {
        val form = terms.obj("form")
        if (conversion) {
            val source = terms.obj("source")
            Text(tr("عرض السعر المقبول", "Accepted quotation") + " · " + isolate(form.str("quotation_number")))
            Text(tr("تاريخ العرض", "Quotation date") + " · " + isolate(source.str("issue_date")))
            Text(tr("انتهاء العرض", "Expires") + " · " + (source.optional("expiry_date")?.let { isolate(it) } ?: tr("غير محدد", "None")))
        }
        if (action.purchase) {
            Text(tr("المورد", "Supplier") + " · " + form.str("vendor") + " → " + terms.labelOf("vendor"))
            Text(tr("رقم فاتورة المورد", "Supplier invoice number") + " · " + isolate(form.str("vendor_invoice_number")))
        } else Text(tr("الزبون", "Customer") + " · " + (if (conversion) "" else form.str("customer") + " → ") + terms.labelOf("customer"))
        if (action == RecordAction.Sale) SaleReference(terms.obj("customer").str("id"), customer = true)
        if (action.purchase) Text(tr("تاريخ الشراء", "Purchase date") + " · " + isolate(terms.str("purchase_date")))
        else Text(tr("تاريخ الإصدار", "Issue date") + " · " + isolate(terms.str("issue_date")))
        val document = if (conversion) terms else form
        Text(tr("لغة المستند", "Document language") + " · " + languageName(document.str("document_locale")))
        if (action.purchase || action == RecordAction.Sale || conversion) {
            Text(tr("المخزن", "Warehouse") + " · " + (form.optional("warehouse") ?: tr("الافتراضي", "Default")) +
                " → " + terms.labelOf("warehouse"))
            document.optional("due_date")?.let { Text(tr("الاستحقاق", "Due date") + " · " + isolate(it)) }
        } else form.optional("expiry_date")?.let { Text(tr("انتهاء العرض", "Expires") + " · " + isolate(it)) }
        val sources = if (conversion) emptyList() else form.rows("lines")
        terms.rows("lines").forEachIndexed { index, line ->
            val source = sources.getOrNull(index)
            HorizontalDivider()
            Text("${index + 1} · " + (source?.let { it.str("product") + " → " } ?: "") + line.labelOf("product"),
                style = MaterialTheme.typography.titleMedium)
            if (action == RecordAction.Sale) SaleReference(line.obj("product").str("id"))
            Text((source?.let { (it.optional("unit_code") ?: if (action.purchase) tr("وحدة الشراء", "Purchase unit") else tr("وحدة البيع", "Sale unit")) + " → " } ?: "") + line.labelOf("unit"))
            val basis = if (action.purchase) tr("تكلفة الوحدة", "Unit cost") else if (conversion) tr("سعر العرض", "Quoted price") else if (line.str("basis") == "manual") tr("سعر يدوي", "Manual price") else tr("سعر الدليل", "Catalogue price")
            Text(basis + " · " + isolate(line.str("quantity") + " × " + line.str(if (action.purchase) "unit_cost" else "unit_price") + " ILS"))
            val tax = line["tax"] as? Json
            if (tax == null) Text(tr("بدون ضريبة", "No tax")) else {
                val mode = if (tax.str("calculation") == "inclusive") tr("ضريبة مشمولة", "Tax included")
                    else tr("ضريبة مضافة", "Tax added")
                Text(mode + " · " + tax.str("code") + " · " + isolate(tax.str("rate") + "% · " + line.str("tax_amount") + " ILS"))
            }
            Text(tr("مجموع البند", "Line total") + " · " + isolate(line.str("total") + " ILS"))
        }
        HorizontalDivider()
        Text(tr("المجموع الفرعي", "Subtotal") + " · " + isolate(terms.str("subtotal") + " ILS"))
        Text(tr("الضريبة", "Tax") + " · " + isolate(terms.str("tax_amount") + " ILS"))
        Text(tr("الإجمالي", "Total") + " · " + isolate(terms.str("total") + " ILS"), style = MaterialTheme.typography.titleLarge)
        if (action.purchase && !snapshot) Text(tr("مسودة شراء فقط. لا استلام بضاعة أو ترحيل أو دفع أو ذمة للمورد.",
            "Purchase draft only. No goods receipt, posting, payment or supplier balance."))
        else if (conversion) Text(tr("سيُحوّل العرض إلى مسودة بيع مرتبطة بلا رقم. لا ترحيل أو قبض أو حجز مخزون.",
            "Converts the quotation to a linked, unnumbered draft. No posting, payment or stock reservation."))
        else if (!snapshot) Text(tr("مسودة فقط. لا بيع ولا قبض ولا حجز مخزون.", "Draft only. No sale, payment or stock reservation."))
    }
}

private fun AppLanguage.lifecycleLabel(status: String?) = when (status) {
    "active" -> tr("نشط", "Active")
    "inactive" -> tr("غير نشط", "Inactive")
    "changed" -> tr("عُدّل لاحقًا", "Changed since save")
    "draft" -> tr("مسودة", "Draft")
    "converted" -> tr("حُوّل", "Converted")
    "removed" -> tr("حُذفت المسودة لاحقًا", "Draft later deleted")
    "void" -> tr("ملغى", "Voided")
    "reversed" -> tr("معكوس", "Reversed")
    "posted" -> tr("مرحّل", "Posted")
    "cancelled" -> tr("ملغى", "Cancelled")
    "expired" -> tr("منتهي", "Expired")
    "accepted" -> tr("مقبول", "Accepted")
    "rejected" -> tr("مرفوض", "Rejected")
    "sent" -> tr("أُرسل", "Sent")
    else -> tr("لم يتم التحقق", "Unverified")
}

@Composable
internal fun RecordPanel(lang: AppLanguage, state: RecordState, enabled: Boolean, run: RunTask) = with(lang) {
    val action = checkNotNull(state.action)
    val card = state.card
    var editing by remember(card) { mutableStateOf(false) }
    if (state.revisionLost) {
        Text(tr("نتيجة التعديل غير مؤكدة. تحقّق من المراجعة قبل الحفظ.",
            "The edit is unconfirmed. Recover the review before saving."))
        Button({ run { records.recoverRevision() } }, enabled = enabled) {
            Text(tr("استعادة المراجعة", "Recover review"))
        }
        OutlinedButton({ run { records.leaveRevision() } }, enabled = enabled) {
            Text(tr("الخروج دون حفظ", "Leave without saving"))
        }
        return@with
    }
    if (editing || (state.origin != null && card == null)) {
        RecordEditor(lang, action, card, enabled, state.manualPrice, run, state.origin, saleReselect = state.saleReselect) {
            if (card == null) run { records.returnToReceipt() } else editing = false
        }
        return@with
    }
    Text(action.recordTitle(lang), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    val outcome = card?.str("state")
    when (outcome) {
        "awaiting_confirmation" -> {
            val review = checkNotNull(card)
            Text(review.labelOf("company") + " · " + review.labelOf("actor"))
            Text(tr("مراجعة ", "Review ") + review.require("revision").asInt())
            val terms = review.obj("terms")
            if (action.posting) {
                val receiving = action == RecordAction.ReceivePurchase
                val invoice = terms.obj("invoice")
                Text(if (receiving) tr("أكّدت استلام كل الكميات. ستضاف للمخزون دون دفع.",
                    "You confirmed full delivery. All quantities will enter stock without payment.")
                else tr("ستخرج الكميات من المخزون دون قبض.", "Stock will leave the warehouse. No payment collected."))
                RecordTerms(lang, if (receiving) RecordAction.PurchaseDraft else RecordAction.Sale, invoice, snapshot = true)
                if (invoice.obj("form").optional("due_date") == null) Text(tr("لا تاريخ استحقاق", "No due date"))
                Text(tr("غير مدفوع عند الترحيل", "Unpaid at posting") + " · " + isolate(terms.str("amount_due") + " ILS"),
                    style = MaterialTheme.typography.titleLarge)
                if (!receiving) for (warning in terms.strings("warnings")) {
                    val message = when (warning) {
                        "credit_limit_exceeded" -> tr("تم تجاوز حد الائتمان", "Credit limit exceeded")
                        "credit_limit_check_unavailable" -> tr("تعذّر التحقق من حد الائتمان", "Credit limit check unavailable")
                        else -> tr("لم يُحدد تاريخ استحقاق للسداد", "No payment due date was set")
                    }
                    Text(message, color = MaterialTheme.colorScheme.error)
                }
            } else if (action.editingDraft) {
                val source = terms.obj("source")
                Text(tr("مرجع المسودة", "Draft reference") + " · " + isolate(source.optional("number") ?: source.str("id")))
                Text(tr("قبل التعديل", "Before editing"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                RecordTerms(lang, action.documentType, terms.obj("before"), snapshot = true)
                HorizontalDivider()
                Text(tr("بعد التعديل", "After editing"), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                RecordTerms(lang, action.documentType, terms.obj("after"), snapshot = true)
                Text(tr("تعديل المسودة نفسها فقط. لا ترحيل أو دفع أو حجز مخزون أو إرسال.",
                    "Updates only this draft. No posting, payment, stock reservation or message."))
            } else RecordTerms(lang, action, terms)
            if (!action.quoteStatus && !action.posting) OutlinedButton({ editing = true }, enabled = enabled) { Text(tr("تعديل", "Edit")) }
            if (state.stale) Text(tr("راجع التفاصيل من جديد قبل الحفظ.", "Review the details again before saving."))
            else Button({ run { records.save(review) } }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (action.posting || action.payroll || action.employee || action.returning || action.opening || action.singleWarehouse) tr("اعتماد", "Approve") + " · " + action.recordTitle(lang)
                    else if (action == RecordAction.Transfer) tr("نقل المخزون", "Transfer stock")
                    else if (action.quoteStatus) tr("اعتماد تغيير الحالة فقط", "Approve status change only")
                    else if (action == RecordAction.Convert) tr("اعتماد التحويل إلى مسودة", "Approve conversion to draft")
                    else if (action.editingDraft) tr("اعتماد تعديل المسودة", "Approve draft changes")
                    else if (action.draft) tr("حفظ المسودة فقط", "Save draft only") else tr("اعتماد الحفظ", "Approve and save"))
            }
            TextButton({ run { records.cancel(review) } }, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
        }
        "saved" -> {
            val result = checkNotNull(card)
            val record = result.obj("record")
            Text(when (action) {
                RecordAction.ReverseAdvance, RecordAction.ReverseEntry, RecordAction.ReversePayment,
                RecordAction.Advance, RecordAction.SalaryEntry, RecordAction.SalaryPayment ->
                    action.recordTitle(lang) + " · " + lifecycleLabel(state.lifecycle)
                RecordAction.EmployeeCreate -> tr("تمت إضافة الموظف", "Employee added")
                RecordAction.EmployeeEdit -> tr("تم تعديل بيانات الموظف", "Employee details updated")
                RecordAction.CreditSale, RecordAction.ReceivePurchase -> when (state.lifecycle) {
                    "posted" -> tr("تم ترحيل الفاتورة", "Invoice posted")
                    "void" -> tr("رُحّلت الفاتورة ثم أُلغيت", "Invoice posted and later voided")
                    else -> tr("لم يُتحقق من الترحيل", "Posting unverified")
                }
                RecordAction.CustomerOpening, RecordAction.VendorOpening -> when (state.lifecycle) {
                    "posted" -> tr("تم ترحيل الرصيد الافتتاحي", "Opening balance posted")
                    "reversed" -> tr("تم عكس الرصيد الافتتاحي", "Opening balance reversed")
                    else -> tr("لم يتم التحقق من حالة الرصيد", "Opening balance status unverified")
                }
                RecordAction.SaleReturn, RecordAction.PurchaseReturn -> when (state.lifecycle) {
                    "posted" -> tr("تم ترحيل المرتجع", "Return posted")
                    "void" -> tr("أُلغي المرتجع لاحقًا", "Return subsequently voided")
                    else -> tr("لم يتم التحقق من حالة المرتجع", "Return status unverified")
                }
                RecordAction.OpeningStock -> if (state.lifecycle == "posted") tr("تم ترحيل المخزون الافتتاحي", "Opening stock posted")
                    else tr("لم يتم التحقق من الترحيل.", "Posting unverified.")
                RecordAction.Increase, RecordAction.PricedIncrease, RecordAction.Decrease, RecordAction.Damage,
                RecordAction.Dispose -> if (state.lifecycle == "posted") tr("تم ترحيل تصحيح المخزون", "Stock correction posted")
                    else tr("لم يتم التحقق من الترحيل.", "Posting unverified.")
                RecordAction.Transfer -> if (state.lifecycle == "posted") tr("تم نقل المخزون", "Stock transferred")
                    else tr("الإيصال متاح. لم يتم التحقق من الترحيل.", "Receipt available. Posting unverified.")
                RecordAction.EditSale, RecordAction.EditQuote, RecordAction.EditPurchase -> tr("تم تعديل المسودة", "Draft updated")
                RecordAction.Convert -> tr("تم تحويل العرض إلى مسودة بيع", "Quotation converted to a sale draft")
                RecordAction.EditCustomer -> tr("تم تعديل الزبون", "Customer updated")
                RecordAction.EditProduct -> tr("تم تعديل الصنف", "Product updated")
                RecordAction.EditVendor -> tr("تم تعديل المورد", "Supplier updated")
                else -> tr("تم الحفظ", "Saved")
            }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(tr("وقت الحفظ الأصلي", "Originally saved at") + " · " + isolate(result.str("saved_at")))
            if (action == RecordAction.Transfer) {
                Text(tr("مرجع الصادر", "Outgoing reference") + " · " + isolate(record.str("id")))
                Text(tr("مرجع الوارد", "Incoming reference") + " · " + isolate(record.str("incoming_id")))
            } else Text(tr("مرجع السجل", "Record reference") + " · " + isolate(record.optional("number") ?: record.str("id")))
            Text(tr("الحالة الحالية", "Current status") + " · " + lifecycleLabel(state.lifecycle))
            if (action.posting) {
                Text(tr("هذا إيصال الترحيل الأصلي وليس كشف الرصيد الحالي.", "Original posting receipt. Check the ledger for the current balance."))
                if (state.lifecycle == null) OutlinedButton({ run { records.lookup() } }, enabled = enabled) {
                    Text(tr("تحقّق من الترحيل", "Check posting"))
                }
            }
            if (action.payroll || action.returning || action.opening || (action.movement && state.lifecycle == null)) {
                OutlinedButton({ run { records.lookup() } }, enabled = enabled) {
                    Text(if (action.payroll) tr("تحقّق من الترحيل", "Check posting") else if (action.returning) tr("تحقّق من المرتجع", "Check return") else if (action.opening || action == RecordAction.OpeningStock) tr("تحقّق من الرصيد", "Check balance") else if (action.correction) tr("تحقّق من التصحيح", "Check correction") else tr("تحقّق من النقل", "Check transfer"))
                }
            }
            if (state.postCandidate != null) OutlinedButton({ run { records.checkPosting(result) } }, enabled = enabled) {
                Text(tr("تحقّق من خيارات الترحيل", "Check posting options"))
            }
            state.authorizedPost?.let { target ->
                val receiving = target == RecordAction.ReceivePurchase
                if (receiving) {
                    RecordTerms(lang, RecordAction.PurchaseDraft, checkNotNull(state.deliveryInvoice), snapshot = true)
                    Text(tr("تأكد من وصول كل الكميات إلى المخزن المذكور. الفاتورة وحدها لا تثبت الاستلام.",
                        "Check that all quantities arrived at the warehouse shown. An invoice alone does not confirm delivery."))
                }
                OutlinedButton({ run { records.reviewPosting(result, receivedInFull = receiving) } }, enabled = enabled,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (receiving) tr("استلمت البضاعة كاملة، راجع الترحيل", "I received all goods · Review posting")
                    else tr("مراجعة البيع الآجل دون قبض", "Review credit sale without payment"))
                }
            }
            if (state.canOpenDraft) OutlinedButton({ run { records.openDraft(result) } }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(tr("فتح المسودة للتعديل", "Open draft for editing"))
            }
        }
        "cancelled" -> Text(tr("أُلغي الطلب.", "Request cancelled."))
        else -> {
            if (outcome == "rejected" && action == RecordAction.OpeningStock) {
                Text(tr("رُفض طلب المخزون الافتتاحي. لم يُرحّل.", "Opening stock was rejected and was not posted."))
            } else if (outcome == "known_absent") {
                Text(tr("لم يُحفظ. ألغِ المراجعة قبل البدء من جديد.", "Not saved. Cancel this review before starting again."))
                OutlinedButton({ run { records.cancel(checkNotNull(card)) } }, enabled = enabled) {
                    Text(tr("إلغاء المراجعة", "Cancel review"))
                }
            } else Text(tr("الحفظ غير مؤكد. لا تكرر الطلب.", "Save unconfirmed. Don’t enter it again."))
            if (!state.canFinish) Button({ run { records.lookup() } }, enabled = enabled) { Text(tr("تحقّق من الحفظ", "Check original save")) }
        }
    }
    if (state.canFinish) {
        Button({ run { finishRecord() } }, enabled = enabled) {
            Text(if (action == RecordAction.PurchaseDraft && state.lifecycle == "removed") tr("تم", "Done")
                else tr("طلب جديد", "New request"))
        }
    }
}

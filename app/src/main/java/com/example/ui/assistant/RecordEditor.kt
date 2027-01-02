package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.data.mobile.assistant.Record
import com.example.model.AppLanguage
import com.example.ui.components.TraderField

internal fun RecordAction.recordTitle(lang: AppLanguage) = when (this) {
    RecordAction.EditProduct -> lang.tr("تعديل صنف", "Edit product")
    RecordAction.EditQuote -> lang.tr("تعديل مسودة عرض السعر", "Edit quotation draft")
    RecordAction.EditSale -> lang.tr("تعديل مسودة البيع", "Edit sale draft")
    RecordAction.CreateUnit -> lang.tr("وحدة جديدة", "New unit")
    RecordAction.RenameUnit -> lang.tr("تعديل اسم وحدة", "Rename unit")
    RecordAction.CreateWarehouse -> lang.tr("مخزن جديد", "New warehouse")
    RecordAction.RenameWarehouse -> lang.tr("تعديل اسم مخزن", "Rename warehouse")
    RecordAction.MarkSent -> lang.tr("تسجيل عرض أُرسل سابقًا", "Mark quotation as already sent")
    RecordAction.Reopen -> lang.tr("إعادة العرض إلى مسودة", "Reopen quotation as draft")
    RecordAction.Accept -> lang.tr("تسجيل قبول العرض", "Record quotation acceptance")
    RecordAction.Reject -> lang.tr("تسجيل رفض العرض", "Record quotation rejection")
    RecordAction.ReverseAdvance -> lang.tr("عكس سلفة موظف", "Reverse employee advance")
    RecordAction.ReverseEntry -> lang.tr("عكس قيد راتب", "Reverse salary entry")
    RecordAction.ReversePayment -> lang.tr("عكس دفعة راتب", "Reverse salary payment")
    RecordAction.Advance -> lang.tr("صرف سلفة لموظف", "Pay employee advance")
    RecordAction.SalaryEntry -> lang.tr("تسجيل راتب مستحق", "Record salary owed")
    RecordAction.SalaryPayment -> lang.tr("دفع راتب", "Pay salary")
    RecordAction.EmployeeCreate -> lang.tr("إضافة موظف", "Add employee")
    RecordAction.EmployeeEdit -> lang.tr("تعديل بيانات موظف", "Edit employee details")
    RecordAction.SaleReturn -> lang.tr("إرجاع بضاعة الزبون إلى المخزون", "Restock customer return")
    RecordAction.PurchaseReturn -> lang.tr("إرجاع بضاعة للمورد", "Return stock to supplier")
    RecordAction.OpeningStock -> lang.tr("إدخال المخزون الافتتاحي", "Enter opening stock")
    RecordAction.Increase -> lang.tr("زيادة المخزون بمتوسط التكلفة", "Increase stock at average cost")
    RecordAction.PricedIncrease -> lang.tr("زيادة المخزون بتكلفة محددة", "Increase stock at specified cost")
    RecordAction.Decrease -> lang.tr("تخفيض المخزون", "Decrease stock")
    RecordAction.Damage -> lang.tr("تسجيل تلف مخزون", "Record damaged stock")
    RecordAction.Dispose -> lang.tr("إتلاف مخزون منتهي الصلاحية", "Dispose of expired stock")
    RecordAction.CreditSale -> lang.tr("ترحيل بيع آجل", "Post credit sale")
    RecordAction.ReceivePurchase -> lang.tr("ترحيل استلام كامل دون دفع", "Post full receipt without payment")
    RecordAction.CustomerOpening -> lang.tr("رصيد افتتاحي على الزبون", "Customer opening balance")
    RecordAction.VendorOpening -> lang.tr("رصيد افتتاحي للمورد", "Supplier opening balance")
    RecordAction.Transfer -> lang.tr("نقل مخزون", "Transfer stock")
    RecordAction.EditPurchase -> lang.tr("تعديل مسودة شراء", "Edit purchase draft")
    RecordAction.PurchaseDraft -> lang.tr("مسودة شراء", "Purchase draft")
    RecordAction.Convert -> lang.tr("تحويل عرض مقبول إلى مسودة بيع", "Convert accepted quotation to sale draft")
    RecordAction.EditCustomer -> lang.tr("تعديل زبون", "Edit customer")
    RecordAction.EditVendor -> lang.tr("تعديل مورد", "Edit supplier")
    RecordAction.Customer -> lang.tr("زبون جديد", "New customer")
    RecordAction.Vendor -> lang.tr("مورد جديد", "New supplier")
    RecordAction.Product -> lang.tr("صنف جديد", "New product")
    RecordAction.Quote -> lang.tr("مسودة عرض سعر", "Quotation draft")
    RecordAction.Sale -> lang.tr("مسودة بيع", "Sale draft")
}

private data class SealedProduct(val index: Int, val name: String, val id: String)

private class Entry(source: Json?, productId: String? = null, val originalIndex: Int? = null) {
    var productReference by mutableStateOf(productId)
        private set
    private val values = mutableStateMapOf<String, String>()
    init {
        source?.properties?.keys?.forEach { name -> source.optional(name)?.let { values[name] = it } }
    }
    fun exact(key: String) = values[key]?.ifEmpty { null }
    fun value(key: String) = values[key]?.trim()?.ifEmpty { null }
    fun number(key: String) = value(key)?.let { normalizeAmount(it, false) ?: "" }

    fun clearPrice() = values.remove("unit_price")?.isNotBlank() == true

    @Composable
    fun field(key: String, title: String, enabled: Boolean, decimal: Boolean = false, onChange: () -> Unit = {}) {
        TraderField(values[key].orEmpty(), {
            if (it.length <= 512 && it != values[key].orEmpty()) {
                values[key] = it
                if (key == "product") productReference = null
                onChange()
            }
        },
            Modifier.fillMaxWidth(), label = { Text(title) }, enabled = enabled, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Text))
    }

    fun line(manualPrice: Boolean, purchase: Boolean) = mapOf("product" to value("product"), "unit_code" to value("unit_code"),
        "quantity" to value("quantity")?.let { normalizeAmount(it, true) }, (if (purchase) "unit_cost" else "unit_price") to
            if (purchase) number("unit_cost") else if (manualPrice) number("unit_price") else null,
        "tax_code" to value("tax_code"))
}

@Composable
internal fun RecordEditor(lang: AppLanguage, action: RecordAction, parent: Json?, enabled: Boolean,
                          manualPrice: Boolean, run: RunTask, origin: DraftOrigin? = null, advance: AdvanceHint? = null, saleReselect: Boolean = false, back: () -> Unit) = with(lang) {
    if (action.payrollReversal) {
        val prior = parent?.obj("terms")?.obj("form")
        val entry = remember(action, parent) { Entry(prior) }
        entry.field("number", tr("رقم المستند الأصلي", "Original document number"), enabled && prior == null)
        entry.field("reason", tr("سبب العكس", "Reason for reversal"), enabled)
        val form = recordJson(mapOf("number" to entry.exact("number"), "reason" to entry.exact("reason")))
        val valid = runCatching { form.checkPayrollForm(action, prior) }.isSuccess
        Button({ run { records.prepare(action, form, parent) } }, enabled = enabled && valid,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("مراجعة العكس", "Review reversal")) }
        TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
        return@with
    }
    if (action.payroll) {
        val prior = parent?.obj("terms")?.obj("form")
        if (advance != null) {
            check(action == RecordAction.Advance && parent == null)
            Text(tr("سلفة إلى ", "Advance for ") + isolate(advance.name))
            Text(tr("أدخل رمز الموظف وحساب الدفع وتحقق من الاسم والمبلغ قبل الاعتماد.",
                "Enter the employee code and cash account. Check the name and amount before approval."))
        }
        val entry = remember(action, parent, advance) {
            Entry(prior ?: advance?.let { recordJson(mapOf("amount" to it.amount)) })
        }
        val salary = action == RecordAction.SalaryEntry
        val fields = linkedMapOf("employee_code" to tr("رمز الموظف", "Employee code"))
        if (salary) {
            fields["period_start"] = tr("بداية الفترة YYYY-MM-DD", "Period start YYYY-MM-DD")
            fields["period_end"] = tr("نهاية الفترة YYYY-MM-DD", "Period end YYYY-MM-DD")
            fields["base_salary"] = tr("الراتب الأساسي", "Base salary")
            fields["bonus"] = tr("المكافأة", "Bonus")
            fields["deduction"] = tr("الخصم", "Deduction")
            fields["advance_number"] = tr("رقم السلفة إن وجدت", "Advance number if applying one")
            fields["advance_amount"] = tr("قيمة السلفة المخصومة", "Advance to apply")
        } else {
            fields["account"] = tr("حساب الدفع النقدي", "Cash account")
            if (action == RecordAction.SalaryPayment) fields["salary_number"] = tr("رقم مستند الراتب", "Salary number")
            fields["amount"] = tr("المبلغ المدفوع", "Amount to pay")
        }
        val amounts = setOf("base_salary", "bonus", "deduction", "advance_amount", "amount")
        for ((field, title) in fields) {
            val editable = prior == null || (field !in payrollSelectors &&
                (field != "advance_amount" || prior.optional("advance_number") != null))
            entry.field(field, if (field in amounts) title + tr(" بالشيكل", " (ILS)") else title,
                enabled && editable, decimal = field in amounts)
        }
        val key = remember(action, parent) { uuid() }
        val form = runCatching {
            recordJson(fields.keys.associateWith { field ->
                if (field in amounts) entry.number(field) else entry.exact(field)
            }).also {
                require(Payroll.Prepare.request(recordJson(mapOf("form" to it, "action" to action.key,
                    action.version to 1, "protocol_version" to 1, "request_key" to key))))
                it.checkPayrollForm(action, prior)
                require(it != prior)
            }
        }.getOrNull()
        Button({ run { records.prepare(action, checkNotNull(form), parent) } }, enabled = enabled && form != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("مراجعة", "Review")) }
        TextButton(back, enabled = enabled) {
            Text(if (advance != null) tr("إلغاء نموذج السلفة", "Discard advance form") else tr("رجوع", "Back"))
        }
        return@with
    }
    if (action.employee) {
        val prior = parent?.obj("terms")?.obj("form")
        val edit = action == RecordAction.EmployeeEdit
        val changes = if (edit) prior?.obj("changes") else prior
        val entry = remember(action, parent) { Entry(changes) }
        val code = remember(action, parent) { Entry(prior) }
        code.field("code", tr("رمز الموظف", "Employee code"), enabled && parent == null)
        if (edit) Text(tr("اترك الحقول دون تغيير أو اختر المسح صراحةً.", "Leave fields blank to keep them or select Clear to remove a value."))
        val values = mutableMapOf<String, String?>()
        for ((key, label) in listOf("name" to tr("الاسم", "Name"), "phone" to tr("الهاتف", "Phone"),
            "job_title" to tr("المسمى الوظيفي", "Job title"), "hire_date" to tr("تاريخ التعيين YYYY-MM-DD", "Hire date YYYY-MM-DD"))) {
            var clear by remember(action, parent, key) {
                mutableStateOf(edit && changes?.get(key) === com.example.data.mobile.contract.StrictJsonNull)
            }
            entry.field(key, label, enabled && !clear)
            if (edit && key != "name") {
                TextButton({ clear = !clear }, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text((if (clear) tr("تراجع عن المسح", "Undo clear") else tr("مسح", "Clear")) + " · " + label)
                }
            }
            if (clear || !edit || entry.exact(key) != null) values[key] = if (clear) null else entry.exact(key)
        }
        val form = runCatching {
            recordJson(if (edit) mapOf("code" to code.exact("code"), "changes" to values)
                else values + ("code" to code.exact("code")))
        }.getOrNull()
        val requestKey = remember { uuid() }
        val valid = form != null && Staff.Prepare.request(recordJson(mapOf("form" to form,
            "protocol_version" to 1, action.version to 1, "request_key" to requestKey, "action" to action.key))) &&
            (if (edit) form.obj("changes") else form).validIdentityFields()
        Button({ run { records.prepare(action, checkNotNull(form), parent) } }, enabled = enabled && valid,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("مراجعة البيانات", "Review details")) }
        TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
        return@with
    }
    if (action.returning) {
        val entry = remember(action, parent) { Entry(parent?.obj("terms")?.obj("form")) }
        val source = action.sourceKey + "_number"
        entry.field(source, if (action == RecordAction.SaleReturn) tr("رقم فاتورة البيع", "Sale invoice number")
            else tr("رقم الشراء الداخلي، وليس رقم فاتورة المورد", "Internal purchase number, not the supplier bill number"), enabled && parent == null)
        entry.field("sku", tr("رمز الصنف", "Product SKU"), enabled && parent == null)
        entry.field("quantity", tr("الكمية المرتجعة بوحدة الفاتورة", "Return quantity in invoice units"), enabled, decimal = true)
        entry.field("reason", tr("سبب الإرجاع", "Reason for return"), enabled)
        val fields = mapOf(source to entry.exact(source), "sku" to entry.exact("sku"), "reason" to entry.exact("reason"),
            "quantity" to entry.exact("quantity")?.let { normalizeAmount(it, true) })
        val key = remember { uuid() }
        val form = runCatching { recordJson(fields) }.getOrNull()
        val valid = fields.values.all { it?.safeReturnText() == true } && form != null &&
            Return.Prepare.request(recordJson(mapOf("form" to form, "action" to action.key, action.version to 1,
                "protocol_version" to 1, "request_key" to key)))
        Button({ run { records.prepare(action, checkNotNull(form), parent) } }, enabled = enabled && valid,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("مراجعة المرتجع", "Review return")) }
        TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
        return@with
    }
    if (action.opening) {
        val entry = remember(action, parent) { Entry(parent?.obj("terms")?.obj("form")) }
        val labels = mapOf(
            "party_code" to if (action == RecordAction.CustomerOpening) tr("رمز الزبون", "Customer code") else tr("رمز المورد", "Supplier code"),
            "opening_date" to tr("تاريخ الرصيد YYYY-MM-DD", "Opening date YYYY-MM-DD"),
            "due_date" to tr("الاستحقاق اختياري YYYY-MM-DD", "Due date if known YYYY-MM-DD"),
            "amount" to tr("المبلغ بالشيكل مثل 125.00", "Amount in ILS, e.g. 125.00"),
            "original_reference" to tr("المرجع الأصلي اختياري", "Original reference if known")
        )
        for ((key, title) in labels) entry.field(key, title, enabled && (parent == null || key != "party_code"), decimal = key == "amount")
        val form = runCatching { recordJson(labels.keys.associateWith(entry::exact)) }.getOrNull()
        val key = remember { uuid() }
        val valid = form != null && form.validOpeningForm() && Opening.Prepare.request(recordJson(mapOf(
            "form" to form, "action" to action.key, action.version to 1, "protocol_version" to 1, "request_key" to key)))
        Button({ run { records.prepare(action, checkNotNull(form), parent) } }, enabled = enabled && valid,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("مراجعة الرصيد", "Review balance")) }
        TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
        return@with
    }
    if (action.movement) {
        MovementEditor(lang, action, parent, enabled, run, back)
        return@with
    }
    if (action.directory || action.quoteStatus) {
        DirectoryOrQuoteEditor(lang, action, parent, enabled, run, back)
        return@with
    }
    if (action.update && !action.editingDraft && !action.purchase) {
        UpdateEditor(lang, action, parent, enabled, run, back)
        return@with
    }
    val terms = if (action.editingDraft) parent?.obj("terms")?.obj("after") ?: checkNotNull(origin).before
        else parent?.obj("terms")
    val form = if (action.draft) terms?.obj("form") else terms
    val sale = action.documentType == RecordAction.Sale
    val entry = remember(action, parent, origin) { Entry(form) }
    var customerReference by remember(entry) { mutableStateOf(if (sale) terms?.obj("customer")?.str("id") else null) }
    val lines = remember(entry) {
        mutableStateListOf<Entry>().apply {
            val resolved = if (sale) terms?.rows("lines") else null
            if (action.draft) addAll(form?.rows("lines")?.mapIndexed { index, row ->
                Entry(row, resolved?.get(index)?.obj("product")?.str("id"), index)
            } ?: listOf(Entry(null)))
        }
    }
    // v1 can reuse a sealed product by position and name. A new or moved row
    // must not inherit that selection, even if the number of lines is unchanged.
    val selections = remember(entry) {
        if (!sale) emptyList() else listOfNotNull(terms, origin?.before).flatMap { snapshot ->
            val items = snapshot.rows("lines")
            snapshot.obj("form").rows("lines").mapIndexedNotNull { index, row ->
                val product = items[index].obj("product")
                val name = row.str("product")
                if (name == product.str("label")) SealedProduct(index, name, product.str("id")) else null
            }
        }.distinct()
    }
    // The verifier pins every position in a group of distinct same-name products
    // while any selector still uses that name. Removing the last row matters too.
    val groups = remember(selections) { selections.groupBy { it.name } }
    val reselect = if (sale && terms != null) lines.indices.filter {
        lines[it].originalIndex != it || lines[it].productReference == null
    } else emptyList()
    val unsupported = reselect.isNotEmpty() && !saleReselect
    val needsSku = lines.mapIndexed { index, line ->
        val group = groups[line.value("product")].orEmpty()
        val ambiguous = group.distinctBy { it.id }.size > 1
        val lostPosition = ambiguous && group.any { product ->
            val current = lines.getOrNull(product.index)
            current == null || current.originalIndex != product.index || current.productReference != product.id
        }
        lostPosition || (ambiguous && index in reselect)
    }
    val localeKey = if (action.draft) "document_locale" else "preferred_locale"
    var arabic by remember(action, parent) { mutableStateOf(form?.optional(localeKey)?.let { it == "ar" } ?: isRtl) }
    var expiry by remember(action, parent) { mutableStateOf(terms?.get("track_expiry")?.asBoolean() ?: false) }
    Text(action.recordTitle(lang), style = MaterialTheme.typography.titleLarge)
    if (!action.draft) {
        Text(tr("اكتب الاسم بلغة واحدة على الأقل.", "Enter a name in at least one language."))
        entry.field("name_ar", tr("الاسم بالعربية", "Arabic name"), enabled)
        entry.field("name_en", tr("الاسم بالإنجليزية", "English name"), enabled)
        if (action == RecordAction.Product) {
            entry.field("sku", tr("رمز الصنف (مطلوب)", "SKU (required)"), enabled)
            entry.field("barcode", tr("باركود (اختياري)", "Barcode (optional)"), enabled)
            entry.field("unit_code", tr("رمز الوحدة", "Unit code"), enabled)
            entry.field("sale_price", tr("سعر البيع بالشيكل (اختياري)", "Sale price in ILS (optional)"), enabled, true)
            FilterChip(expiry, { expiry = !expiry }, { Text(tr("تتبّع الصلاحية", "Track expiry")) },
                Modifier.heightIn(min = 48.dp), enabled = enabled)
        } else {
            entry.field("code", tr("الرمز (اختياري)", "Code (optional)"), enabled)
            entry.field("phone", tr("الهاتف (اختياري)", "Phone (optional)"), enabled)
        }
    } else {
        if (action.purchase) {
            if (action.editingDraft) {
                Text(tr("المورد", "Supplier") + " · " + checkNotNull(terms).obj("vendor").str("label"))
                Text(tr("لتغيير المخزن، حدّد المخزن الجديد صراحةً.", "Select a warehouse explicitly to change it."))
            } else entry.field("vendor", tr("اسم المورد أو رمزه", "Supplier name or code"), enabled)
            entry.field("vendor_invoice_number", tr("رقم فاتورة المورد", "Supplier invoice number"), enabled)
            if (entry.exact("vendor_invoice_number") == "0") Text(tr("أدخل رقم الفاتورة كاملاً. الصفر وحده غير مقبول.",
                "Enter the full invoice number. A single zero is invalid."))
        } else if (action.editingDraft) {
            val source = checkNotNull(origin).source
            Text(tr("المرجع", "Reference") + " · " + isolate(source.optional("number") ?: source.str("id")))
            Text(tr("الزبون", "Customer") + " · " + checkNotNull(terms).obj("customer").str("label"))
        } else {
            var pricesCleared by remember(entry) { mutableStateOf(false) }
            entry.field("customer", tr("اسم الزبون أو رمزه", "Customer name or code"), enabled) {
                customerReference = null
                lines.forEach { if (it.clearPrice()) pricesCleared = true }
            }
            if (pricesCleared) Text(tr("تغيّر الزبون. أزلنا الأسعار اليدوية. راجع سعر الدليل أو أدخل سعرًا جديدًا.",
                "Customer changed. Manual prices were removed. Review catalogue prices or enter new prices."))
        }
        customerReference?.let { SaleReference(it, customer = true) }
        if (action.purchase || sale) {
            entry.field("warehouse", tr("المخزن (اختياري)", "Warehouse (optional)"), enabled)
            entry.field("due_date", tr("الاستحقاق (اختياري) YYYY-MM-DD", "Due date (optional) YYYY-MM-DD"), enabled)
        } else entry.field("expiry_date", tr("انتهاء العرض (اختياري) YYYY-MM-DD", "Expiry (optional) YYYY-MM-DD"), enabled)
        if (action.purchase) Text(tr("اترك الوحدة فارغة لوحدة الشراء. أدخل تكلفة كل وحدة. بدون رمز ضريبة لا تُضاف ضريبة.",
            "Leave unit blank for the purchase unit. Enter each unit cost. A blank tax code means no tax."))
        else if (manualPrice) Text(tr("اترك الوحدة والسعر فارغين لاستخدام وحدة البيع وسعر الدليل. بدون رمز ضريبة لا تُضاف ضريبة.",
            "Leave unit and price blank for the sale unit and catalogue price. A blank tax code means no tax."))
        else Text(tr("يُستخدم سعر الدليل. اترك الوحدة فارغة لوحدة البيع ورمز الضريبة فارغًا لعدم إضافة ضريبة.",
            "Catalogue prices apply. Leave unit blank for the sale unit and tax code blank for no tax."))
        lines.forEachIndexed { index, line ->
            key(line) {
                Text(tr("البند ", "Line ") + (index + 1), style = MaterialTheme.typography.titleMedium)
                line.field("product", tr("اسم الصنف أو رمزه", "Product name or code"), enabled)
                line.productReference?.let { SaleReference(it) }
                if (needsSku[index]) Text(tr("أدخل رمز الصنف الفريد بدل الاسم لتحديد هذا البند.",
                    "Enter the unique SKU instead of the name to identify this line."), color = MaterialTheme.colorScheme.error)
                line.field("quantity", tr("الكمية", "Quantity"), enabled, true)
                line.field("unit_code", tr("رمز الوحدة (اختياري)", "Unit code (optional)"), enabled)
                if (action.purchase) line.field("unit_cost", tr("تكلفة الوحدة بالشيكل", "Unit cost in ILS"), enabled, true)
                else if (manualPrice) line.field("unit_price", tr("سعر الوحدة بالشيكل (اختياري)", "Unit price in ILS (optional)"), enabled, true)
                line.field("tax_code", tr("رمز الضريبة (اختياري)", "Tax code (optional)"), enabled)
                if (lines.size > 1) TextButton({ lines.remove(line) }, enabled = enabled) {
                    Text(tr("إزالة البند ", "Remove line ") + (index + 1))
                }
            }
        }
        if (lines.size < 12) OutlinedButton({ lines.add(Entry(null)) }, enabled = enabled) {
            Text(tr("إضافة بند", "Add line"))
        }
    }
    if (action != RecordAction.Product) {
        Text(if (action.draft) tr("لغة المستند", "Document language") else tr("اللغة المفضلة", "Preferred language"))
        if (action == RecordAction.EditSale || action == RecordAction.EditPurchase) Text(if (arabic) "العربية" else "English")
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(arabic, { arabic = true }, { Text("العربية") }, Modifier.heightIn(min = 48.dp), enabled = enabled)
            FilterChip(!arabic, { arabic = false }, { Text("English") }, Modifier.heightIn(min = 48.dp), enabled = enabled)
        }
    }
    val fields = mutableMapOf<String, Any?>()
    if (action != RecordAction.Product) fields[localeKey] = if (arabic) "ar" else "en"
    if (!action.draft) {
        fields["name_ar"] = entry.value("name_ar")
        fields["name_en"] = entry.value("name_en")
        if (action == RecordAction.Product) {
            for (key in listOf("sku", "unit_code", "barcode")) fields[key] = entry.value(key)
            fields["track_expiry"] = expiry
            fields["sale_price"] = entry.number("sale_price")
        } else {
            fields["currency"] = "ILS"
            fields["code"] = entry.value("code")
            fields["phone"] = entry.value("phone")
        }
    } else {
        if (action.purchase) {
            fields["vendor"] = if (action.editingDraft) entry.exact("vendor") else entry.value("vendor")
            fields["vendor_invoice_number"] = entry.exact("vendor_invoice_number")
        } else fields["customer"] = if (action.editingDraft) entry.exact("customer") else entry.value("customer")
        fields["lines"] = lines.map { it.line(manualPrice, action.purchase) }
        if (action.purchase || action.documentType == RecordAction.Sale) {
            fields["warehouse"] = entry.value("warehouse")
            fields["due_date"] = entry.value("due_date")
        } else fields["expiry_date"] = entry.value("expiry_date")
    }
    val input = runCatching { recordJson(fields) }.getOrNull()
    val requestKey = remember { uuid() }
    val unchanged = origin != null && input == origin.before.obj("form")
    if (unchanged) Text(tr("غيّر تفصيلاً واحداً على الأقل للمراجعة.", "Change at least one detail to review the edit."))
    if (unsupported) Text(tr("يلزم تحديث الخادم للتحقق من الأصناف التي تغيّرت. ارجع لتعديل الكمية أو السعر فقط.",
        "The server needs an update to check changed products. Go back to edit only quantities or prices."))
    val valid = !unsupported && input != null && !unchanged && !needsSku.any { it } && (action != RecordAction.Product || fields["sku"] != null) && (action.draft || fields["name_ar"] != null || fields["name_en"] != null) &&
        (if (action.purchase) Purchase.Prepare.request else Record.Prepare.request)(recordJson(mapOf(action.documentType.version to 1, "protocol_version" to 1,
            "request_key" to requestKey, "action" to action.documentType.key, "form" to input)))
    Button({ run { records.prepare(action, checkNotNull(input), parent, reselect) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("تحضير للمراجعة", "Prepare for review")) }
    TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

@Composable
private fun UpdateEditor(lang: AppLanguage, action: RecordAction, parent: Json?, enabled: Boolean,
                         run: RunTask, back: () -> Unit) = with(lang) {
    val conversion = action == RecordAction.Convert
    val form = parent?.obj("terms")?.obj("form")
    val product = action == RecordAction.EditProduct
    val selector = when {
        conversion -> "quotation_number"
        product -> "sku"
        else -> "party"
    }
    val target = remember(parent, action) { Entry(null) }
    val entry = remember(parent, action) { Entry(if (conversion) form else form?.obj("changes")) }
    Text(action.recordTitle(lang), style = MaterialTheme.typography.titleLarge)
    if (form == null) target.field(selector, if (conversion) tr("رقم عرض السعر", "Quotation number")
        else if (product) tr("رمز الصنف بالضبط", "Exact SKU")
        else tr("الاسم أو الرمز بالضبط", "Exact name or code"), enabled)
    else if (conversion || product) Text(isolate(form.str(selector)))
    else Text(form.str(selector) + " → " + checkNotNull(parent).obj("terms").obj("party").str("label"))
    val selected = form?.str(selector) ?: if (product) target.exact(selector) else target.value(selector)
    val proposal = if (conversion) {
        entry.field("warehouse", tr("المخزن (اختياري)", "Warehouse (optional)"), enabled)
        Text(tr("اتركه فارغاً للمخزن الافتراضي. ستبقى أسعار العرض.", "Leave blank for the default warehouse. Quoted prices stay unchanged."))
        mapOf(selector to selected, "warehouse" to entry.value("warehouse"))
    } else {
        Text(tr("أدخل التغييرات فقط. تبقى القيم الأخرى كما هي.", "Enter only changes. Blank fields keep their original values."))
        entry.field("name_ar", tr("الاسم بالعربية", "Arabic name"), enabled)
        entry.field("name_en", tr("الاسم بالإنجليزية", "English name"), enabled)
        var locale by remember(parent, action) { mutableStateOf(entry.value("preferred_locale")) }
        if (product) entry.field("sale_price", tr("سعر البيع بالشيكل", "Sale price in ILS"), enabled, true)
        else {
            entry.field("phone", tr("الهاتف", "Phone"), enabled)
            Text(tr("اللغة المفضلة", "Preferred language"))
            for ((value, label) in listOf(null to tr("دون تغيير", "Keep current"), "ar" to "العربية", "en" to "English")) {
                FilterChip(selected = locale == value, onClick = { locale = value }, enabled = enabled,
                    label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
        val changes = buildMap {
            for (key in listOf("name_ar", "name_en", "phone")) entry.value(key)?.let { put(key, it) }
            if (product) entry.number("sale_price")?.let { put("sale_price", it) }
            else locale?.let { put("preferred_locale", it) }
        }
        mapOf(selector to selected, "changes" to changes)
    }
    val input = runCatching { recordJson(proposal) }.getOrNull()
    val key = remember { uuid() }
    val validate = if (product) Catalog.Prepare.request else Update.Prepare.request
    val valid = input != null && validate(recordJson(mapOf("protocol_version" to 1,
        action.version to 1, "request_key" to key, "action" to action.key, "form" to input)))
    if (!valid && selected != null) Text(if (conversion)
        tr("راجع رقم العرض والمخزن.", "Check the quotation number and warehouse.")
        else if (product && selected != selected.trim()) tr("احذف المسافات من طرفي رمز الصنف.", "Remove spaces around the SKU.")
        else tr("أدخل تغييرًا واحدًا على الأقل وراجع الحقول.", "Enter at least one change and check the fields."))
    Button({ run { records.prepare(action, checkNotNull(input), parent) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("تحضير للمراجعة", "Prepare for review")) }
    TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

@Composable
private fun DirectoryOrQuoteEditor(lang: AppLanguage, action: RecordAction, parent: Json?, enabled: Boolean,
                                   run: RunTask, back: () -> Unit) = with(lang) {
    Text(action.recordTitle(lang), style = MaterialTheme.typography.titleLarge)
    val form = parent?.obj("terms")?.obj("form")
    val codeKey = if (action.quoteStatus) "quotation_number" else "code"
    val code = remember(action, parent) { Entry(form) }
    code.field(codeKey, if (action.quoteStatus) tr("رقم عرض السعر", "Quotation number") else tr("الرمز", "Code"),
        enabled && parent == null)
    val proposal = mutableMapOf<String, Any?>(codeKey to code.exact(codeKey))
    if (action.quoteStatus) {
        Text(tr("تسجيل الحالة فقط. لن تُرسل أي رسالة.", "Records the status only. No message will be sent."))
    } else {
        val names = remember(action, parent) { Entry(if (action.newDirectory) form else form?.obj("changes")) }
        if (!action.newDirectory) Text(tr("اكتب الاسم الجديد فقط. اترك الحقل فارغًا لإبقاء الاسم السابق.",
            "Enter only names to change. Leave a field blank to keep the current name."))
        names.field("name_ar", if (action.newDirectory) tr("الاسم بالعربية (مطلوب)", "Arabic name (required)")
            else tr("الاسم بالعربية", "Arabic name"), enabled)
        names.field("name_en", tr("الاسم بالإنجليزية", "English name"), enabled)
        val values = listOf("name_ar", "name_en").associateWith { names.exact(it) }
        if (action.newDirectory) proposal.putAll(values)
        else proposal["changes"] = values.filterValues { it != null }
        if (action == RecordAction.CreateUnit) {
            var fractional by remember(parent) { mutableStateOf(form?.get("allows_fraction")?.asBoolean() ?: false) }
            var places by remember(parent) { mutableIntStateOf(form?.get("decimal_places")?.asInt() ?: 2) }
            FilterChip(fractional, { fractional = !fractional }, { Text(tr("تسمح بالكسور", "Allow fractions")) },
                Modifier.heightIn(min = 48.dp), enabled = enabled)
            if (fractional) {
                Text(tr("المنازل العشرية", "Decimal places"))
                for (range in listOf(0..3, 4..6)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (count in range) FilterChip(places == count, { places = count }, { Text(count.toString()) },
                        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp), enabled = enabled)
                }
            }
            proposal["allows_fraction"] = fractional
            proposal["decimal_places"] = if (fractional) places else 0
        }
    }
    val input = runCatching { recordJson(proposal) }.getOrNull()
    val request = if (action.directory) Directory.Prepare.request else Quote.Prepare.request
    val key = remember { uuid() }
    val valid = input != null && request(recordJson(mapOf("protocol_version" to 1, action.version to 1,
        "request_key" to key, "action" to action.key, "form" to input)))
    Button({ run { records.prepare(action, checkNotNull(input), parent) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("تحضير للمراجعة", "Prepare for review")) }
    TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

@Composable
private fun MovementEditor(lang: AppLanguage, action: RecordAction, parent: Json?, enabled: Boolean, run: RunTask, back: () -> Unit) = with(lang) {
    val entry = remember(action, parent) { Entry(parent?.obj("terms")?.obj("form")) }
    Text(action.recordTitle(lang), style = MaterialTheme.typography.titleLarge)
    if (action == RecordAction.OpeningStock) Text(tr(
        "استخدم هذا الخيار فقط إذا لم تسجّل أي حركة لهذا الصنف في هذا المخزن من قبل. أدخل تكلفة الوحدة حتى لو كانت صفرًا.",
        "Use only for the first movement of this product in this warehouse. Enter the unit cost, even if zero."))
    val labels = if (action.singleWarehouse) buildMap {
        put("product", tr("رمز الصنف", "Product SKU"))
        put("warehouse", tr("رمز المخزن", "Warehouse code"))
        put("quantity", tr("الكمية", "Quantity"))
        put("unit_code", tr("رمز الوحدة", "Unit code"))
        put("lot_number", tr("رقم التشغيلة عند الحاجة", "Lot number if required"))
        if (action.increasing) put("expiry_date", tr("صلاحية تشغيلة جديدة فقط YYYY-MM-DD", "New lot expiry only YYYY-MM-DD"))
        if (action.priced) put("unit_cost_base", tr("تكلفة الوحدة بالشيكل", "Unit cost in ILS"))
        put("reason", tr("السبب", "Reason"))
    } else mapOf("product" to tr("رمز الصنف", "Product SKU"),
        "source" to tr("رمز المخزن المصدر", "Source warehouse code"),
        "destination" to tr("رمز المخزن المستلم", "Destination warehouse code"),
        "quantity" to tr("الكمية", "Quantity"), "unit_code" to tr("رمز الوحدة", "Unit code"),
        "lot_number" to tr("رقم التشغيلة عند الحاجة", "Lot number if required"), "reason" to tr("سبب النقل", "Reason"))
    for ((key, label) in labels) entry.field(key, label, enabled, decimal = key == "quantity" || key == "unit_cost_base")
    val fields = labels.keys.associateWith { key ->
        when (key) {
            "quantity" -> entry.value(key)?.let { normalizeAmount(it, true) }
            "unit_cost_base" -> entry.number(key)
            else -> entry.exact(key)
        }
    }.toMutableMap()
    if (action.singleWarehouse) {
        if (!action.increasing) fields["expiry_date"] = null
        if (!action.priced) fields["unit_cost_base"] = null
    }
    val same = fields["source"] != null && fields["source"].equals(fields["destination"], true)
    if (same) Text(tr("اختر مخزنين مختلفين.", "Choose two different warehouses."))
    val requestKey = remember { uuid() }
    val input = runCatching { recordJson(fields) }.getOrNull()
    val rule = when {
        action == RecordAction.OpeningStock -> StockOpening.Prepare.request
        action.correction -> Correction.Prepare.request
        else -> Inventory.Prepare.request
    }
    val valid = !same && input != null && rule(recordJson(mapOf("form" to input,
        "action" to action.key, action.version to 1, "protocol_version" to 1, "request_key" to requestKey)))
    Button({ run { records.prepare(action, checkNotNull(input), parent) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (action == RecordAction.OpeningStock) tr("مراجعة المخزون الافتتاحي", "Review opening stock")
            else if (action.correction) tr("مراجعة التصحيح", "Review correction") else tr("مراجعة النقل", "Review transfer"))
    }
    TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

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
    RecordAction.Convert -> lang.tr("تحويل عرض مقبول إلى مسودة بيع", "Convert accepted quotation to sale draft")
    RecordAction.EditCustomer -> lang.tr("تعديل زبون", "Edit customer")
    RecordAction.EditVendor -> lang.tr("تعديل مورد", "Edit supplier")
    RecordAction.Customer -> lang.tr("زبون جديد", "New customer")
    RecordAction.Vendor -> lang.tr("مورد جديد", "New supplier")
    RecordAction.Product -> lang.tr("صنف جديد", "New product")
    RecordAction.Quote -> lang.tr("مسودة عرض سعر", "Quotation draft")
    RecordAction.Sale -> lang.tr("مسودة بيع", "Sale draft")
}

private class Entry(source: Json?) {
    private val values = mutableStateMapOf<String, String>()
    init {
        source?.properties?.keys?.forEach { name -> source.optional(name)?.let { values[name] = it } }
    }
    fun value(key: String) = values[key]?.trim()?.ifEmpty { null }
    fun number(key: String) = value(key)?.let { normalizeAmount(it, false) ?: "" }

    @Composable
    fun field(key: String, title: String, enabled: Boolean, decimal: Boolean = false) {
        TraderField(values[key].orEmpty(), { if (it.length <= 512) values[key] = it },
            Modifier.fillMaxWidth(), label = { Text(title) }, enabled = enabled, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Text))
    }

    fun line(manualPrice: Boolean) = mapOf("product" to value("product"), "unit_code" to value("unit_code"),
        "quantity" to value("quantity")?.let { normalizeAmount(it, true) }, "unit_price" to if (manualPrice) number("unit_price") else null,
        "tax_code" to value("tax_code"))
}

@Composable
internal fun RecordEditor(lang: AppLanguage, action: RecordAction, parent: Json?, enabled: Boolean,
                          manualPrice: Boolean, run: RunTask, back: () -> Unit) = with(lang) {
    if (action.update) {
        UpdateEditor(lang, action, parent, enabled, run, back)
        return@with
    }
    val terms = parent?.obj("terms")
    val form = if (action.draft) terms?.obj("form") else terms
    val entry = remember(action, parent) { Entry(form) }
    val lines = remember(action, parent) {
        mutableStateListOf<Entry>().apply {
            if (action.draft) addAll(form?.rows("lines")?.map { Entry(it) } ?: listOf(Entry(null)))
        }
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
        entry.field("customer", tr("اسم الزبون أو رمزه", "Customer name or code"), enabled)
        if (action == RecordAction.Sale) {
            entry.field("warehouse", tr("المخزن (اختياري)", "Warehouse (optional)"), enabled)
            entry.field("due_date", tr("الاستحقاق (اختياري) YYYY-MM-DD", "Due date (optional) YYYY-MM-DD"), enabled)
        } else entry.field("expiry_date", tr("انتهاء العرض (اختياري) YYYY-MM-DD", "Expiry (optional) YYYY-MM-DD"), enabled)
        if (manualPrice) Text(tr("اترك الوحدة والسعر فارغين لاستخدام وحدة البيع وسعر الدليل. بدون رمز ضريبة لا تُضاف ضريبة.",
            "Leave unit and price blank for the sale unit and catalogue price. A blank tax code means no tax."))
        else Text(tr("يُستخدم سعر الدليل. اترك الوحدة فارغة لوحدة البيع ورمز الضريبة فارغًا لعدم إضافة ضريبة.",
            "Catalogue prices apply. Leave unit blank for the sale unit and tax code blank for no tax."))
        lines.forEachIndexed { index, line ->
            key(line) {
                Text(tr("البند ", "Line ") + (index + 1), style = MaterialTheme.typography.titleMedium)
                line.field("product", tr("اسم الصنف أو رمزه", "Product name or code"), enabled)
                line.field("quantity", tr("الكمية", "Quantity"), enabled, true)
                line.field("unit_code", tr("رمز الوحدة (اختياري)", "Unit code (optional)"), enabled)
                if (manualPrice) line.field("unit_price", tr("سعر الوحدة بالشيكل (اختياري)", "Unit price in ILS (optional)"), enabled, true)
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        fields["customer"] = entry.value("customer")
        fields["lines"] = lines.map { it.line(manualPrice) }
        if (action == RecordAction.Sale) {
            fields["warehouse"] = entry.value("warehouse")
            fields["due_date"] = entry.value("due_date")
        } else fields["expiry_date"] = entry.value("expiry_date")
    }
    val input = runCatching { recordJson(fields) }.getOrNull()
    val valid = input != null && (action != RecordAction.Product || fields["sku"] != null) && (action.draft || fields["name_ar"] != null || fields["name_en"] != null) &&
        Record.Prepare.request(recordJson(mapOf("record_version" to 1, "protocol_version" to 1,
            "request_key" to remember { uuid() }, "action" to action.key, "form" to input)))
    Button({ run { records.prepare(action, checkNotNull(input), parent) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("تحضير للمراجعة", "Prepare for review")) }
    TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

@Composable
private fun UpdateEditor(lang: AppLanguage, action: RecordAction, parent: Json?, enabled: Boolean,
                         run: RunTask, back: () -> Unit) = with(lang) {
    val conversion = action == RecordAction.Convert
    val form = parent?.obj("terms")?.obj("form")
    val selector = if (conversion) "quotation_number" else "party"
    val target = remember(parent, action) { Entry(null) }
    val entry = remember(parent, action) { Entry(if (conversion) form else form?.obj("changes")) }
    Text(action.recordTitle(lang), style = MaterialTheme.typography.titleLarge)
    if (form == null) target.field(selector, if (conversion) tr("رقم عرض السعر", "Quotation number")
        else tr("الاسم أو الرمز بالضبط", "Exact name or code"), enabled)
    else if (conversion) Text(isolate(form.str(selector)))
    else Text(form.str(selector) + " → " + checkNotNull(parent).obj("terms").obj("party").str("label"))
    val selected = form?.str(selector) ?: target.value(selector)
    val proposal = if (conversion) {
        entry.field("warehouse", tr("المخزن (اختياري)", "Warehouse (optional)"), enabled)
        Text(tr("اتركه فارغاً للمخزن الافتراضي. ستبقى أسعار العرض.", "Leave blank for the default warehouse. Quoted prices stay unchanged."))
        mapOf(selector to selected, "warehouse" to entry.value("warehouse"))
    } else {
        Text(tr("أدخل التغييرات فقط. تبقى القيم الأخرى كما هي.", "Enter only changes. Blank fields keep their original values."))
        entry.field("name_ar", tr("الاسم بالعربية", "Arabic name"), enabled)
        entry.field("name_en", tr("الاسم بالإنجليزية", "English name"), enabled)
        entry.field("phone", tr("الهاتف", "Phone"), enabled)
        var locale by remember(parent, action) { mutableStateOf(entry.value("preferred_locale")) }
        Text(tr("اللغة المفضلة", "Preferred language"))
        for ((value, label) in listOf(null to tr("دون تغيير", "Keep current"), "ar" to "العربية", "en" to "English")) {
            FilterChip(selected = locale == value, onClick = { locale = value }, enabled = enabled,
                label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
        }
        val changes = buildMap {
            for (key in listOf("name_ar", "name_en", "phone")) entry.value(key)?.let { put(key, it) }
            locale?.let { put("preferred_locale", it) }
        }
        mapOf(selector to selected, "changes" to changes)
    }
    val input = runCatching { recordJson(proposal) }.getOrNull()
    val key = remember { uuid() }
    val valid = input != null && Update.Prepare.request(recordJson(mapOf("protocol_version" to 1,
        "update_version" to 1, "request_key" to key, "action" to action.key, "form" to input)))
    if (!valid && selected != null) Text(if (conversion)
        tr("راجع رقم العرض والمخزن.", "Check the quotation number and warehouse.")
        else tr("أدخل تغييرًا واحدًا على الأقل وراجع الحقول.", "Enter at least one change and check the fields."))
    Button({ run { records.prepare(action, checkNotNull(input), parent) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(tr("تحضير للمراجعة", "Prepare for review")) }
    TextButton(back, enabled = enabled) { Text(tr("رجوع", "Back")) }
}

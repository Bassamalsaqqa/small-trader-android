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
private fun RecordTerms(lang: AppLanguage, action: RecordAction, terms: Json) = with(lang) {
    val conversion = action == RecordAction.Convert
    if (action.update && !conversion) {
        Text(terms.obj("form").str("party") + " → " + terms.labelOf("party"))
        Text(tr("الرمز", "Code") + " · " + isolate(terms.optional("code") ?: "—"))
        Text(tr("العملة", "Currency") + " · " + isolate(terms.optional("currency") ?: "—"))
        val before = terms.obj("before")
        val after = terms.obj("after")
        for ((key, label) in listOf("name_ar" to tr("الاسم بالعربية", "Arabic name"),
            "name_en" to tr("الاسم بالإنجليزية", "English name"), "phone" to tr("الهاتف", "Phone"),
            "preferred_locale" to tr("اللغة المفضلة", "Preferred language"))) {
            HorizontalDivider()
            fun display(value: Json): String {
                val raw = value.optional(key) ?: return "—"
                return when (key) {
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
        Text(tr("لا تغيير مالي ولا إرسال رسائل.", "No financial changes or messages."))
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
        Text(tr("الزبون", "Customer") + " · " + (if (conversion) "" else form.str("customer") + " → ") + terms.labelOf("customer"))
        Text(tr("تاريخ الإصدار", "Issue date") + " · " + isolate(terms.str("issue_date")))
        val document = if (conversion) terms else form
        Text(tr("لغة المستند", "Document language") + " · " + languageName(document.str("document_locale")))
        if (action == RecordAction.Sale || conversion) {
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
            Text((source?.let { (it.optional("unit_code") ?: tr("وحدة البيع", "Sale unit")) + " → " } ?: "") + line.labelOf("unit"))
            val basis = if (conversion) tr("سعر العرض", "Quoted price") else if (line.str("basis") == "manual") tr("سعر يدوي", "Manual price") else tr("سعر الدليل", "Catalogue price")
            Text(basis + " · " + isolate(line.str("quantity") + " × " + line.str("unit_price") + " ILS"))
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
        if (conversion) Text(tr("سيُحوّل العرض إلى مسودة بيع مرتبطة بلا رقم. لا ترحيل أو قبض أو حجز مخزون.",
            "Converts the quotation to a linked, unnumbered draft. No posting, payment or stock reservation."))
        else Text(tr("مسودة فقط. لا بيع ولا قبض ولا حجز مخزون.", "Draft only. No sale, payment or stock reservation."))
    }
}

private fun AppLanguage.lifecycleLabel(status: String?) = when (status) {
    "active" -> tr("نشط", "Active")
    "inactive" -> tr("غير نشط", "Inactive")
    "changed" -> tr("عُدّل لاحقًا", "Changed since save")
    "draft" -> tr("مسودة", "Draft")
    "converted" -> tr("حُوّل", "Converted")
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
    if (editing) {
        RecordEditor(lang, action, card, enabled, state.manualPrice, run) { editing = false }
        return@with
    }
    Text(action.recordTitle(lang), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    val outcome = card?.str("state")
    when (outcome) {
        "awaiting_confirmation" -> {
            val review = checkNotNull(card)
            Text(review.labelOf("company") + " · " + review.labelOf("actor"))
            Text(tr("مراجعة ", "Review ") + review.require("revision").asInt())
            RecordTerms(lang, action, review.obj("terms"))
            OutlinedButton({ editing = true }, enabled = enabled) { Text(tr("تعديل", "Edit")) }
            if (state.stale) Text(tr("راجع التفاصيل من جديد قبل الحفظ.", "Review the details again before saving."))
            else Button({ run { records.save(review) } }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (action == RecordAction.Convert) tr("اعتماد التحويل إلى مسودة", "Approve conversion to draft")
                    else if (action.draft) tr("حفظ المسودة فقط", "Save draft only") else tr("اعتماد الحفظ", "Approve and save"))
            }
            TextButton({ run { records.cancel(review) } }, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
        }
        "saved" -> {
            val result = checkNotNull(card)
            val record = result.obj("record")
            Text(when (action) {
                RecordAction.Convert -> tr("تم تحويل العرض إلى مسودة بيع", "Quotation converted to a sale draft")
                RecordAction.EditCustomer -> tr("تم تعديل الزبون", "Customer updated")
                RecordAction.EditVendor -> tr("تم تعديل المورد", "Supplier updated")
                else -> tr("تم الحفظ", "Saved")
            }, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(tr("وقت الحفظ الأصلي", "Originally saved at") + " · " + isolate(result.str("saved_at")))
            Text(tr("مرجع السجل", "Record reference") + " · " + isolate(record.optional("number") ?: record.str("id")))
            Text(tr("الحالة الحالية", "Current status") + " · " + lifecycleLabel(state.lifecycle))
        }
        "cancelled" -> Text(tr("أُلغي الطلب.", "Request cancelled."))
        else -> {
            if (outcome == "known_absent") {
                Text(tr("لم يُحفظ. ألغِ المراجعة قبل البدء من جديد.", "Not saved. Cancel this review before starting again."))
                OutlinedButton({ run { records.cancel(checkNotNull(card)) } }, enabled = enabled) {
                    Text(tr("إلغاء المراجعة", "Cancel review"))
                }
            } else Text(tr("الحفظ غير مؤكد. لا تكرر الطلب.", "Save unconfirmed. Don’t enter it again."))
            Button({ run { records.lookup() } }, enabled = enabled) { Text(tr("تحقّق من الحفظ", "Check original save")) }
        }
    }
    if (outcome == "saved" || outcome == "cancelled") {
        Button({ run { finishRecord() } }, enabled = enabled) { Text(tr("طلب جديد", "New request")) }
    }
}

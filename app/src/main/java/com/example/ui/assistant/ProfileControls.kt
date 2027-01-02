package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.data.mobile.contract.StrictJsonNull
import com.example.model.AppLanguage
import com.example.ui.components.TraderField

// A document line break must not create what looks like a separate app status.
private val documentBreaks = Regex("[\\t\\r\\n\\u0085\\u2028\\u2029]+")
private fun documentText(value: String) = "\u2068" + value.replace(documentBreaks, " ") + "\u2069"

internal fun permissionLabel(lang: AppLanguage, purpose: String) = with(lang) {
    when (purpose) {
        "memory" -> tr("تذكّر سياق طلباتي", "Remember my request context")
        "audio" -> tr("تحويل تسجيلي إلى نص", "Transcribe my recordings")
        "vision" -> tr("قراءة صور المستندات", "Read document photos")
        else -> tr("السماح بتنبيهات المساعد", "Allow assistant alerts")
    }
}

@Composable
internal fun WithdrawPermission(lang: AppLanguage, item: Json, enabled: Boolean, run: RunTask) {
    OutlinedButton(onClick = { run { consent(item) } }, enabled = enabled) {
        Text(lang.tr("سحب الإذن السابق · ", "Withdraw previous permission · ") + permissionLabel(lang, item.str("purpose")))
    }
}

@Composable
internal fun ProfileControls(lang: AppLanguage, profiles: Json, enabled: Boolean, run: RunTask, paused: Boolean = false) = with(lang) {
    if (profiles.allows(Profile.Workspace)) {
        OutlinedButton(onClick = { run { workspace() } }, enabled = enabled) {
            Text(tr("متابعة طلب سابق", "Continue a request"))
        }
    }
    if (!profiles.allows(Profile.Consent) && !profiles.allows(Profile.Forget)) return@with
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember(profiles) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded; confirm = false }) {
        Text(tr("الخصوصية والتنبيهات", "Privacy and alerts"))
    }
    if (!expanded) return@with
    if (profiles.allows(Profile.Consent)) {
        for (item in profiles.rows("consent")) {
            val purpose = item.str("purpose")
            val allowed = item.require("allowed").asBoolean()
            val noProvider = purpose in setOf("audio", "vision") && purpose !in profiles.strings("media")
            if (paused || (allowed && noProvider)) {
                if (allowed) WithdrawPermission(lang, item, enabled, run)
                continue
            }
            val label = permissionLabel(lang, purpose)
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Switch(checked = allowed, enabled = enabled, onCheckedChange = { run { consent(item) } },
                    modifier = Modifier.semantics { contentDescription = label })
            }
        }
    }
    if (profiles.allows(Profile.Forget)) {
        if (!confirm) {
            TextButton(onClick = { confirm = true }, enabled = enabled) {
                Text(tr("نسيان السياق الخاص", "Forget private context"))
            }
        } else {
            Text(tr("سيُحذف السياق الخاص وتُلغى الطلبات المفتوحة. تبقى الفواتير والإيصالات.",
                "This clears private context and cancels open proposals. Invoices and receipts stay on file."))
            Button(onClick = { run { forget() } }, enabled = enabled) {
                Text(tr("مسح السياق وإلغاء الطلبات", "Clear context and cancel proposals"))
            }
            TextButton(onClick = { confirm = false }) { Text(tr("تراجع", "Keep context")) }
        }
    }
}

@Composable
internal fun ProfileCard(lang: AppLanguage, card: Json, state: Workspace, run: RunTask, retain: (String) -> Unit) = with(lang) {
    val enabled = !state.busy
    when (card.str("kind")) {
        "workspace" -> {
            Text(tr("طلباتك المفتوحة", "Your open requests"), style = MaterialTheme.typography.titleLarge)
            val items = card.rows("pending")
            if (items.isEmpty()) Text(tr("لا توجد طلبات مفتوحة.", "No open requests."))
            val canResume = state.profiles?.let { it.allows(Profile.Handoff) && it.allows(Profile.Resume) } == true
            items.forEachIndexed { index, item ->
                val source = when (item.str("channel")) {
                    "web" -> tr("الموقع", "Web")
                    "native" -> tr("التطبيق", "App")
                    else -> tr("الرسائل", "Messaging")
                }
                Text(source + " · " + if (item.str("state") == "needs_choice") tr("بانتظار اختيارك", "Needs a choice")
                    else tr("بانتظار المراجعة", "Awaiting review"))
                Text(tr("ينتهي في ", "Expires ") + isolate(item.str("expires_at")))
                if (canResume) FilledTonalButton(onClick = { run { resume(item) } }, enabled = enabled) {
                    Text(tr("مراجعة الطلب ", "Review request ") + (index + 1))
                }
            }
        }
        "forgotten" -> Text(tr("مُسح السياق الخاص وأُلغيت الطلبات المفتوحة.", "Private context cleared and open proposals cancelled."))
        "insight" -> {
            Text(card.str("title"), style = MaterialTheme.typography.titleLarge)
            Text(tr("حتى ", "As of ") + isolate(card.str("as_of")))
            if (card.rows("rows").isEmpty()) Text(tr("لا توجد نتائج.", "No results."))
            for (row in card.rows("rows")) {
                val currency = if (row["currency"] === StrictJsonNull) "" else " " + row.str("currency")
                Text(row.str("label") + " · " + isolate(row.str("value") + currency))
            }
            state.salesTurn?.takeIf { it.source === card && !state.stale && !state.paused }?.let { turn ->
                val suggested = tr("نفس الشي الشهر الماضي بعد المرتجعات؟", "Same as last month but after returns?")
                var question by remember(turn) { mutableStateOf("") }
                val currency = turn.currency?.let { " · " + isolate(it) }.orEmpty()
                val tooLong = question.length > 256
                TraderField(question, { question = it }, Modifier.fillMaxWidth(), isError = tooLong,
                    label = { Text(tr("سؤال عن المبيعات", "Sales follow-up") + currency) }, enabled = enabled)
                if (tooLong) Text(tr("اختصر السؤال إلى ٢٥٦ حرفًا.", "Keep the question to 256 characters."),
                    color = MaterialTheme.colorScheme.error)
                FilledTonalButton(enabled = enabled && !tooLong, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    onClick = {
                        val input = question.ifBlank { suggested }
                        retain(input)
                        run { followUp(turn, input) }
                    }) {
                    Text(if (question.isBlank()) suggested else tr("اسأل", "Ask"))
                }
            }
        }
        "transcript" -> {
            var text by remember(card) { mutableStateOf(card.str("text")) }
            val uncertain = card.require("uncertain").asBoolean()
            Text(tr("راجع ما سمعناه", "Check what we heard"), style = MaterialTheme.typography.titleLarge)
            if (uncertain) Text(tr("الصوت غير واضح. صحّح النص أو أعد التسجيل.",
                "Some words were unclear. Correct the text or record again."))
            val valid = validTranscript(card, text)
            val invalid = !valid && text != card.str("text")
            TraderField(text, { if (it.length <= 4096) text = it }, Modifier.fillMaxWidth(),
                label = { Text(tr("نص التسجيل", "Transcript")) }, enabled = enabled && !state.stale, isError = invalid)
            val missing = remember(text) { missingFact(text) }
            if (missing != null) Text(missing.hint(lang, reviewing = false))
            else if (ForgetShortcut.matches(text)) Text(tr("استخدم حذف الاختصار من شاشة المساعد.", "Delete shortcuts from the assistant home screen."))
            else if (invalid) Text(tr("أدخل نصًا واضحًا دون رموز تحكم.", "Enter plain text without control characters."),
                color = MaterialTheme.colorScheme.error)
            Button(onClick = { run { acceptTranscript(card, text) } },
                enabled = enabled && !state.stale && valid) {
                Text(tr("تحضير الطلب للمراجعة", "Prepare for review"))
            }
        }
        "invoice_document" -> InvoicePhotoReview(lang, card, com.example.BuildConfig.ASSISTANT_DOCUMENTS)
    }
}

// Edits live only in this composition. No accounting command or network callback is available here.
@Composable
internal fun InvoicePhotoReview(lang: AppLanguage, card: Json, editable: Boolean) = with(lang) {
    Text(tr("صورة غير مؤكدة · صفحة ١", "Unverified photo · Page 1"))
    Text(tr("الدفع غير مؤكّد. لم يُسجَّل شراء أو دفع.", "Payment is unverified. No purchase or payment was recorded."))
    Text(tr("المورّد في الصورة", "Supplier in photo") + " · " + documentText(card.str("supplier")))
    Text(tr("رقم الفاتورة في الصورة", "Invoice number in photo") + " · " + documentText(card.str("number")))
    if (editable) key(card.str("operation_ref"), card.str("review_ref"), card.require("revision")) {
        var supplier by remember { mutableStateOf(card.str("supplier").replace(documentBreaks, " ")) }
        var number by remember { mutableStateOf(card.str("number").replace(documentBreaks, " ")) }
        Text(tr("التصحيحات على هذه الشاشة فقط. ستُحذف عند المغادرة.",
            "Corrections stay on this screen and are discarded when you leave."))
        TraderField(supplier, { supplier = it }, Modifier.fillMaxWidth(),
            label = { Text(tr("اسم المورّد المصحّح", "Corrected supplier")) })
        TraderField(number, { number = it }, Modifier.fillMaxWidth(),
            label = { Text(tr("رقم الفاتورة المصحّح", "Corrected invoice number")) })
    }
}

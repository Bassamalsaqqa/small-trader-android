package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.model.AppLanguage
import com.example.ui.components.TraderField

@Composable
internal fun ShortcutStart(lang: AppLanguage, state: Workspace, run: RunTask, save: Boolean = false) = with(lang) {
    val aliases = state.aliases
    if (!aliases.enabled || save && (aliases.memory == null || state.statements.result?.optional("metric") != "customers.statement")) return@with
    val enabled = !state.busy
    var expanded by remember(aliases.memory, state.statements.result) { mutableStateOf(false) }
    val erase = aliases.memory == null
    LaunchedEffect(aliases.notice, state.busy) {
        if (!state.busy && aliases.notice == "saved") expanded = false
    }
    if (!expanded && aliases.notice != null) Text(if (aliases.notice == "saved") tr("حُفظ الاختصار.", "Shortcut saved.")
        else tr("حُذف الاختصار.", "Shortcut deleted."))
    if (!expanded) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) {
            Text(if (save) tr("احفظ اختصارًا لهذا الزبون", "Save a shortcut for this customer")
                else if (erase) tr("حذف اختصار", "Delete a shortcut")
                else tr("اختصارات كشف الزبون", "Customer statement shortcuts"))
        }
    } else {
        var input by remember { mutableStateOf("") }
        val valid = remember(input) { validNickname(input) }
        if (save) {
            val result = checkNotNull(state.statements.result)
            Text(isolate(result.obj("party").str("label")) + " · " + isolate(result.str("party_code")))
            Text(tr("لك فقط في هذا المحل على الويب والهاتف. لكشف الحساب فقط.", "Only you can use this in this shop on web and mobile. Statements only."))
        }
        TraderField(input, { input = it }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
            label = { Text(tr("اسم الاختصار", "Shortcut name")) })
        if (!valid && input.isNotBlank()) Text(tr("ابدأ بحرف واستخدم ٤٨ حرفًا أو رقمًا كحد أقصى، مع مسافة أو شرطة بين الكلمات.",
            "Start with a letter. Use up to 48 letters or digits, with a space or hyphen between words."))
        Button({
            val name = nickname(input)
            if (!save) expanded = false
            run { if (save) saveShortcut(name, state.statements) else findShortcut(name, erase) }
        }, enabled = enabled && valid, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (save) tr("تأكيد الحفظ", "Confirm save") else tr("بحث", "Find"))
        }
        TextButton({ expanded = false }, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
    }
}

@Composable
internal fun AliasPanel(lang: AppLanguage, state: Workspace, run: RunTask) = with(lang) {
    val choice = checkNotNull(state.aliases.choice)
    val enabled = !state.busy
    Text(isolate(choice.name), style = MaterialTheme.typography.titleLarge)
    val match = choice.match
    if (choice.revision == null) {
        Text(tr("لا يوجد اختصار متاح بهذا الاسم.", "No shortcut available with this name."))
    } else if (state.aliases.deleting) {
        Text(tr("حذف هذا الاختصار من حسابك في هذا المحل؟ لن تتغيّر القيود.", "Delete this shortcut for your account in this shop? Ledger entries stay unchanged."))
        Button({ run { forgetShortcut(choice) } }, enabled = enabled) { Text(tr("تأكيد الحذف", "Confirm deletion")) }
    } else {
        if (match != null) {
            val code = match.str("party_code")
            val party = match.obj("party").str("label")
            val days = (choice.observed - instant(match.str("confirmed_at"))) / 86_400_000L
            Text(if (match.str("source") == "web") tr("من الويب", "From web") else tr("من الهاتف", "From mobile"))
            Text(tr("العمر بالأيام", "Age in days") + " · " + days)
            var query by remember(choice) { mutableStateOf(StatementQuery("customers.statement", code, state.statements.currency, "", "")) }
            Text(tr("اختر فترة الكشف ثم اضغط على الزبون.", "Set the statement dates, then select the customer."))
            TraderField(query.currency, { query = query.copy(currency = it.uppercase()) }, Modifier.fillMaxWidth(),
                label = { Text(tr("رمز العملة", "Currency code")) }, enabled = enabled)
            TraderField(query.from, { query = query.copy(from = it) }, Modifier.fillMaxWidth(),
                label = { Text(tr("من YYYY-MM-DD", "From YYYY-MM-DD")) }, enabled = enabled)
            TraderField(query.to, { query = query.copy(to = it) }, Modifier.fillMaxWidth(),
                label = { Text(tr("إلى YYYY-MM-DD", "To YYYY-MM-DD")) }, enabled = enabled)
            val valid = remember(query) { runCatching {
                Statement.Read.request(recordJson(query.request(1, match.obj("party").str("id"), uuid()) + ("protocol_version" to 1)))
            }.getOrDefault(false) }
            Button({ val input = query; run { selectShortcut(choice, input) } },
                Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled && valid) {
                Text(tr("عرض كشف ", "Show statement for ") + isolate(party) + " · " + isolate(code))
            }
        } else if (state.aliases.memory != null) {
            Text(tr("الاختصار غير متاح أو انتهت صلاحيته.", "This shortcut is unavailable or expired."))
            Text(tr("لاستخدام الاسم من جديد، احذف الاختصار ثم اختر الزبون مجددًا واحفظ الاختصار من كشفه بموافقتك الحالية.",
                "To reuse the name, delete the shortcut. Select the customer again and save it from their statement with your current consent."))
        } else Text(tr("متاح للحذف فقط.", "Available for deletion only."))
        val forget = tr("انسَ هالاختصار", "Forget this shortcut")
        OutlinedButton({ run { requestForget(forget) } }, enabled = enabled) { Text(forget) }
    }
    TextButton({ run { closeStatement() } }, enabled = enabled) { Text(tr("إلغاء", "Cancel")) }
}

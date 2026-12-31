package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.mobile.assistant.*
import com.example.model.AppLanguage
import com.example.ui.components.TraderField

private fun MoneyAction.title(lang: AppLanguage) = when (this) {
    MoneyAction.Receive -> lang.tr("قبض من زبون", "Receive from a customer")
    MoneyAction.Pay -> lang.tr("دفع لمورد", "Pay a supplier")
    MoneyAction.Expense -> lang.tr("مصروف نقدي", "Cash expense")
    MoneyAction.Transfer -> lang.tr("تحويل بين حساباتي", "Transfer between accounts")
}

private fun MoneyAction.approval(lang: AppLanguage) = when (this) {
    MoneyAction.Receive -> lang.tr("اعتماد القبض", "Approve receipt")
    MoneyAction.Pay -> lang.tr("اعتماد الدفع", "Approve supplier payment")
    MoneyAction.Expense -> lang.tr("اعتماد المصروف", "Approve expense")
    MoneyAction.Transfer -> lang.tr("اعتماد التحويل الداخلي", "Approve internal transfer")
}

private fun MoneyAction.partyLabel(lang: AppLanguage) = when (this) {
    MoneyAction.Receive -> lang.tr("الزبون", "Customer")
    MoneyAction.Pay -> lang.tr("المورد", "Supplier")
    MoneyAction.Expense -> lang.tr("فئة المصروف", "Expense category")
    MoneyAction.Transfer -> lang.tr("إلى حساب", "To account")
}

private fun MoneyAction.accountLabel(lang: AppLanguage) = if (this == MoneyAction.Receive)
    lang.tr("إلى صندوق", "Into cash account") else lang.tr("من حساب", "From account")

@Composable
internal fun MoneyStart(lang: AppLanguage, state: Workspace, run: RunTask, normal: @Composable ((AdvanceHint) -> Unit) -> Unit) {
    var record by remember(state.records.actions) { mutableStateOf<RecordAction?>(null) }
    var advance by remember(state.records.actions) { mutableStateOf<AdvanceHint?>(null) }
    advance?.let {
        RecordEditor(lang, RecordAction.Advance, null, !state.busy, state.records.manualPrice, run, advance = it) { advance = null }
        return
    }
    record?.let {
        RecordEditor(lang, it, null, !state.busy, state.records.manualPrice, run) { record = null }
        return
    }
    var mode by remember(state.workflows) { mutableStateOf<MoneyAction?>(null) }
    val action = mode
    if (action != null) {
        MoneyEditor(lang, MoneyForm(action, account = state.cashAccount), null, !state.busy, run) { mode = null }
        return
    }
    if (state.actions.isNotEmpty() || state.profiles?.allows(Profile.Ask) == true || state.workflows.any { !it.allocates } ||
        RecordAction.Advance in state.records.actions) normal { advance = it }
    if (state.workflows.isNotEmpty()) {
        Text(lang.tr("حركات مالية", "Money transactions"), style = MaterialTheme.typography.titleMedium)
        for (option in state.workflows) {
            OutlinedButton(onClick = { mode = option }, enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(option.title(lang)) }
        }
    }
    if (state.records.actions.isNotEmpty()) {
        Text(lang.tr("سجلات ومسودات", "Records and drafts"), style = MaterialTheme.typography.titleMedium)
        for (option in state.records.actions) {
            OutlinedButton(onClick = { record = option }, enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(option.recordTitle(lang)) }
        }
    }
    state.profiles?.let { ProfileControls(lang, it, !state.busy, run) }
}

@Composable
private fun MoneyEditor(lang: AppLanguage, initial: MoneyForm, parent: Json?, enabled: Boolean, run: RunTask, back: () -> Unit) {
    var entry by remember(initial, parent) { mutableStateOf(initial) }
    val action = entry.action
    val exact = normalizeAmount(entry.amount, false)
    val input = entry.copy(amount = exact.orEmpty())
    val valid = input.instruction(lang.isRtl) != null
    Text(action.title(lang), style = MaterialTheme.typography.titleLarge)
    Text(lang.tr("تاريخ الحركة اليوم. استخدم الأسماء كما تظهر في الحساب.", "For today. Enter names exactly as shown in your records."))
    TraderField(entry.amount, { entry = entry.copy(amount = it) }, Modifier.fillMaxWidth(),
        label = { Text(lang.tr("المبلغ بالشيكل", "Amount in ILS")) }, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = entry.amount.isNotBlank() && (exact == null || exact == "0.00"))
    TraderField(entry.account, { entry = entry.copy(account = it) }, Modifier.fillMaxWidth(),
        label = { Text(action.accountLabel(lang)) }, enabled = enabled, singleLine = true)
    TraderField(entry.party, { entry = entry.copy(party = it) }, Modifier.fillMaxWidth(),
        label = { Text(action.partyLabel(lang)) }, enabled = enabled, singleLine = true)
    if (action.allocates) {
        TraderField(entry.invoice, { entry = entry.copy(invoice = it) }, Modifier.fillMaxWidth(),
            label = { Text(lang.tr("رقم الفاتورة (اختياري)", "Invoice number (optional)")) }, enabled = enabled, singleLine = true)
        if (entry.invoice.isBlank()) Text(lang.tr("على الحساب دون تخصيص لفاتورة.", "On account, without an invoice allocation."))
    }
    if (!valid && entry.amount.isNotBlank() && entry.party.isNotBlank() && entry.account.isNotBlank()) {
        Text(lang.tr("تحقّق من المبلغ والأسماء ورقم الفاتورة. لا تستخدم علامات اقتباس.",
            "Check the amount, names and invoice number. Leave out quotation marks."), color = MaterialTheme.colorScheme.error)
    }
    Button(onClick = { run { prepareWork(input, lang.isRtl, parent) } }, enabled = enabled && valid,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(lang.tr("تحضير للمراجعة", "Prepare for review"))
    }
    TextButton(onClick = back, enabled = enabled) { Text(lang.tr("رجوع", "Back")) }
}

@Composable
internal fun MoneyDetails(lang: AppLanguage, card: Json, stale: Boolean = false, status: DocumentStatus? = null) {
    val action = card.moneyAction()
    val terms = card.obj("terms")
    Text(action.title(lang), style = MaterialTheme.typography.titleLarge)
    if (card.str("kind") == "work_receipt") {
        when (status) {
            DocumentStatus.Reversed -> Text(lang.tr("رُحّلت الحركة ثم عُكست لاحقًا. لا تكرّرها.",
                "Posted, then reversed. Do not enter it again."), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error)
            DocumentStatus.Posted -> Text(lang.tr("المستند مرحّل", "Document posted"))
            null -> Unit
        }
        Text(lang.tr("المستند الأصلي ", "Original document ") + isolate(card.obj("document").str("number")))
        Text(lang.tr("وقت الترحيل الأصلي ", "Originally posted at ") + isolate(card.str("posted_at")))
    } else if (stale) {
        Text(lang.tr("هذه المراجعة قديمة ولا يمكن اعتمادها.", "This outdated review cannot be approved."))
    } else {
        Text(lang.tr("بانتظار اعتمادك · مراجعة ", "Awaiting approval · Review ") + card.require("revision").asInt())
    }
    Text(isolate(terms.str("amount") + " " + terms.str("currency")), style = MaterialTheme.typography.headlineMedium)
    Text(isolate(terms.str("date")))
    Text(action.accountLabel(lang) + " · " + terms.obj("account").str("label"))
    Text(action.partyLabel(lang) + " · " + terms.obj("counterparty").str("label"))
    Text(terms.str("description"))
    for (line in terms.rows("allocations")) {
        Text(lang.tr("الفاتورة ", "Invoice ") + isolate(line.str("label")))
        Text(lang.tr("المستحق قبل الحركة ", "Outstanding before ") + isolate(line.str("outstanding") + " ILS"))
        Text(lang.tr("المخصّص ", "Allocated ") + isolate(line.str("amount") + " ILS"))
    }
    if (action.allocates && terms.rows("allocations").isEmpty()) Text(lang.tr("غير مخصّص ", "Unallocated ") + isolate(terms.str("unallocated") + " ILS"))
}

@Composable
internal fun MoneyReview(lang: AppLanguage, card: Json, state: Workspace, run: RunTask) {
    val entry = checkNotNull(state.form)
    var editing by remember(card) { mutableStateOf(false) }
    if (editing) {
        MoneyEditor(lang, entry, card, !state.busy, run) { editing = false }
    } else {
        MoneyDetails(lang, card, state.stale)
        if (state.stale) {
            TextButton(onClick = { run { dismissStaleWork(card) } }, enabled = !state.busy) {
                Text(lang.tr("إغلاق المراجعة القديمة", "Dismiss outdated review"))
            }
        }
        OutlinedButton(onClick = { editing = true }, enabled = !state.busy) { Text(lang.tr("تعديل", "Edit")) }
        if (!state.stale) {
            Button(onClick = { run { confirm(card) } }, enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(entry.action.approval(lang) + " " + isolate(card.obj("terms").str("amount") + " ILS"))
            }
        }
        TextButton(onClick = { run { cancel(card) } }, enabled = !state.busy) { Text(lang.tr("إلغاء", "Cancel")) }
    }
}

@Composable
internal fun MoneyRecovery(lang: AppLanguage, state: Workspace, run: RunTask) {
    val action = checkNotNull(state.pendingWork)
    val status = state.card?.str("state")
    val absent = status == "known_absent"
    var edit by remember(state.card) { mutableStateOf(false) }
    Text(action.title(lang), style = MaterialTheme.typography.titleMedium)
    Text(when (status) {
        "cancelled" -> lang.tr("أُلغي الطلب.", "Request cancelled.")
        "rejected" -> lang.tr("رُفضت الحركة.", "Transaction rejected.")
        "in_progress" -> lang.tr("الطلب قيد المعالجة.", "Still processing.")
        "known_absent" -> lang.tr("لم تُرحّل الحركة. راجعها قبل الاعتماد.", "Transaction not posted. Review before approval.")
        else -> lang.tr("النتيجة غير مؤكدة. لا تكرر الحركة.", "Outcome unknown. Don’t enter this transaction again.")
    })
    if (absent && state.workEnabled) {
        if (edit) {
            MoneyEditor(lang, state.form ?: MoneyForm(action), state.card, !state.busy, run) { edit = false }
        } else {
            state.retryReview?.let { review ->
                MoneyDetails(lang, review)
                Button(onClick = { run { retry(review) } }, enabled = !state.busy) {
                    Text(lang.tr("أعد إرسال الحركة نفسها", "Retry the same transaction"))
                }
            }
            OutlinedButton(onClick = { edit = true }, enabled = !state.busy) { Text(lang.tr("مراجعة جديدة", "Get fresh review")) }
        }
    }
    if (!edit && status !in setOf("cancelled", "rejected")) {
        Button(onClick = { run { lookup() } }, enabled = !state.busy) {
            Text(lang.tr("تحقّق من الطلب الأصلي", "Check original request"))
        }
    }
}

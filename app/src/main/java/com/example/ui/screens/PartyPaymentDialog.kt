package com.example.ui.screens

import com.example.ui.components.StitchPrimaryButton
import com.example.ui.theme.TraderTheme
import androidx.compose.foundation.background
import com.example.ui.components.TraderField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.mobile.contract.StrictJsonObject
import com.example.model.*
import com.example.viewmodel.PaymentFormError
import com.example.viewmodel.paymentProblem
import com.example.ui.components.SelectAllNumericField
import com.example.ui.components.DocumentPreviewText
import com.example.ui.components.StitchBidiUtils
import java.math.BigDecimal
import java.util.UUID

private val entrySaver = listSaver<PaymentEntry, String>(
    save = { entry ->
        listOf(entry.amount, entry.note, entry.amountEdited.toString()) +
            entry.links.flatMap { listOf(it.key, it.value) }
    },
    restore = { values ->
        PaymentEntry(values[0], values[1], values.drop(3).chunked(2).associate { it[0] to it[1] }, values[2].toBoolean())
    }
)

private typealias SubmitPayment = (
    BigDecimal, String, String, List<PaymentAllocationInput>, (Throwable?) -> Unit
) -> Unit

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaymentDialog(
    party: TradeParty,
    id: String,
    name: String,
    reference: String,
    balance: BigDecimal?,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    settlementTargets: List<SettlementTarget>,
    isLoadingTargets: Boolean,
    targetsError: String?,
    targetsHasMore: Boolean,
    onLoadMoreTargets: (() -> Unit)?,
    onRetryTargets: (() -> Unit)?,
    currency: String,
    minorUnits: Int,
    operationId: String?,
    initialDraft: StrictJsonObject?,
    isRecovering: Boolean,
    isSubmitting: Boolean,
    inlineError: PaymentFormError?,
    canSubmit: Boolean,
    supportsLinks: Boolean,
    onPayment: SubmitPayment
) {
    val collecting = party == TradeParty.Customer
    val tag = party.tag
    val recovered = remember(initialDraft, operationId, isRecovering, id, party, currency, minorUnits) {
        if (isRecovering) recoverPayment(initialDraft, operationId, party, id, currency, minorUnits) else null
    }
    val blocked = isRecovering && recovered == null
    val full = balance?.takeIf { it.signum() > 0 }?.cashText(minorUnits)
    val byId = remember(settlementTargets) { settlementTargets.associateBy { it.link } }
    val fallback = rememberSaveable(party, id, currency, minorUnits) { UUID.randomUUID().toString() }
    val operation = operationId?.takeIf { it.isNotBlank() } ?: fallback
    // A rejected payment gets a fresh idempotency key. Keep the merchant's correction in place.
    key(party, id, currency, minorUnits) {
        var edit by rememberSaveable(stateSaver = entrySaver) { mutableStateOf(PaymentEntry("")) }
        var suggestBalance by rememberSaveable { mutableStateOf(!isRecovering) }
        var submittedAs by rememberSaveable { mutableStateOf<String?>(null) }
        val failureForParty = inlineError?.takeIf { it.partyId == id }
        // Only a definitive rejection of this submission can keep its input under a new key.
        val rotated = submittedAs != null && submittedAs != operation
        val clearCompleted = rotated && (isRecovering || failureForParty?.rejectedOperationId != submittedAs)
        if (rotated) SideEffect {
            if (clearCompleted) {
                edit = PaymentEntry("")
                suggestBalance = false
            }
            submittedAs = null
        }
        // Never save decrypted recovery content as editable UI state.
        val entry = when {
            isRecovering -> recovered ?: PaymentEntry("")
            clearCompleted -> PaymentEntry("")
            suggestBalance -> edit.copy(amount = full.orEmpty())
            else -> edit
        }
        val review = remember(entry, byId, isRecovering) { entry.review(party, byId, currency, minorUnits, isRecovering) }
        var waiting by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var editedAfterError by remember(inlineError) { mutableStateOf(false) }
        val problem = error ?: failureForParty?.message?.takeUnless { editedAfterError }
        val busy = isSubmitting || waiting
        val editable = !busy && !isRecovering
        val valid = !busy && !blocked && canSubmit && review.ready &&
            (entry.links.isEmpty() || (supportsLinks && (isRecovering || targetsError == null)))
        // An untouched cash total follows the typed allocations, even while a bill is invalid.
        val showProjection = valid && !isRecovering && problem == null
        val scroll = rememberScrollState()
        fun money(n: BigDecimal) = if (isRecovering) StitchBidiUtils.reviewMoney(n, currency, lang)
            else StitchBidiUtils.formatHumanMoney2dp(n, currency, lang)
        fun update(next: PaymentEntry) {
            if (editable) {
                if (next.amountEdited || next.links != edit.links) suggestBalance = false
                edit = next
                editedAfterError = true
                error = null
            }
        }
        LaunchedEffect(problem, isRecovering) {
            if (problem != null || isRecovering) scroll.scrollTo(0)
        }
        val title = if (collecting) lang.tr("قبض من", "Collect from") else lang.tr("دفع إلى", "Pay")
        val action = when {
            busy -> lang.tr("جارٍ التحقق…", "Checking…")
            isRecovering -> lang.tr("إعادة إرسال الدفعة", "Retry payment")
            collecting -> lang.tr("قبض", "Collect")
            else -> lang.tr("دفع", "Pay")
        }
        val submitLabel = if (review.total != null && !busy && review.ready)
            "$action ${money(review.total)}" else action
        fun submit() {
            if (!valid || waiting || review.total == null) return
            waiting = true
            submittedAs = operation
            suggestBalance = false
            if (!isRecovering) edit = entry
            error = null
            onPayment(review.total, entry.note, operation, review.requested) { failure ->
                waiting = false
                if (failure != null) error = failure.message.orEmpty()
                else {
                    edit = PaymentEntry("")
                    submittedAs = null
                }
            }
        }

        fun cancelPayment() {
            if (isSubmitting || waiting) return
            // Cancel discards only editable input. Back and outside dismissal still resume it.
            if (!isRecovering) {
                edit = PaymentEntry("")
                suggestBalance = true
                submittedAs = null
            }
            onDismiss()
        }

        fun dismissPayment() {
            if (!isSubmitting && !waiting) onDismiss()
        }

        Dialog(
            onDismissRequest = ::dismissPayment,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            val focus = LocalFocusManager.current
            Surface(
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.imePadding().padding(horizontal = 12.dp, vertical = 8.dp)
                    .widthIn(max = 540.dp).fillMaxWidth().wrapContentHeight()
                    .onPreviewKeyEvent { event ->
                        if (event.key != Key.Escape) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyUp) dismissPayment()
                        true
                    }
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    val largeText = LocalDensity.current.fontScale > 1.3f
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(scroll).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FlowRow(
                            Modifier.fillMaxWidth().background(TraderTheme.palette.overlayTitle, MaterialTheme.shapes.small)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("$title $name", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                            Text(reference, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.CenterVertically))
                            if (!blocked && !isRecovering) {
                                val due = when {
                                    balance == null -> lang.tr("الرصيد غير متاح", "Balance unavailable")
                                    balance.signum() < 0 && collecting -> lang.tr("له رصيد ${money(balance.abs())}", "Customer credit ${money(balance.abs())}")
                                    balance.signum() < 0 -> lang.tr("لنا رصيد ${money(balance.abs())}", "Our credit ${money(balance.abs())}")
                                    collecting -> lang.tr("عليه الآن ${money(balance)}", "They owe ${money(balance)}")
                                    else -> lang.tr("علينا الآن ${money(balance)}", "We owe ${money(balance)}")
                                }
                                DocumentPreviewText(due, MaterialTheme.typography.bodyMedium)
                            }
                        }
                        when {
                            blocked -> PaymentNotice(
                                lang.tr("هناك دفعة معلّقة. راجع حساب صاحب الدفعة الأصلي قبل تسجيل دفعة أخرى.",
                                    "A payment is pending. Check the original account before recording another payment."),
                                "${tag}_pay_blocked_banner", true
                            )
                            isRecovering -> PaymentNotice(
                                lang.tr("لم نتأكد من تسجيل الدفعة. قد نرسلها من جديد بنفس المرجع.",
                                    "Payment unconfirmed. Retrying may send it again using the original reference."),
                                "${tag}_pay_recovery_banner"
                            )
                            problem != null && !isRecovering -> PaymentNotice(paymentProblem(problem, lang), "${tag}_pay_inline_error", true)
                        }
                        if (isRecovering && !blocked && problem != null) {
                            PaymentNotice(paymentProblem(problem, lang), "${tag}_pay_inline_error", true)
                        }
                        if (!blocked) {
                            val badAmount = entry.amount.isNotBlank() && review.total == null
                            val amountLabel = if (collecting) lang.tr("المقبوض نقدًا", "Cash received") else lang.tr("المدفوع نقدًا", "Cash paid")
                            PaymentField(
                                if (isRecovering && review.total != null) money(review.total) else entry.amount,
                                if (isRecovering) amountLabel else "$amountLabel $currency",
                                if (collecting) "payment_amount_input" else "supplier_pay_amount_input", editable,
                                if (badAmount) lang.tr("أدخل مبلغًا موجبًا بدقة العملة وبخانتين عشريتين كحد أقصى.",
                                    "Enter a positive amount in this currency, with at most two decimal places.") else null,
                                "payment_amount_precision_error"
                            ) { update(entry.copy(amount = it, amountEdited = true)) }
                            if (showProjection && balance != null && review.total != null) {
                                val after = balance - review.total
                                val value = money(after.abs())
                                val summary = when {
                                    after.signum() == 0 -> lang.tr("رصيد الحساب بعد الدفعة $value", "Account after payment $value")
                                    after.signum() < 0 && collecting -> lang.tr("يصبح له رصيد $value", "Customer credit after payment $value")
                                    after.signum() < 0 -> lang.tr("يصبح لنا رصيد $value", "Our credit after payment $value")
                                    collecting -> lang.tr("يبقى عليه بالحساب $value", "They’ll still owe $value")
                                    else -> lang.tr("يبقى علينا بالحساب $value", "We’ll still owe $value")
                                }
                                DocumentPreviewText(summary, MaterialTheme.typography.bodyMedium.copy(color = TraderTheme.palette.onBalance),
                                    Modifier.fillMaxWidth().background(TraderTheme.palette.balance, MaterialTheme.shapes.small)
                                    .padding(horizontal = 12.dp, vertical = 6.dp).testTag(if (collecting) "payment_projected_balance_banner" else "supplier_payment_projected_balance_banner"),
                                )
                            }
                            if (entry.links.isEmpty()) {
                                Text(
                                    lang.tr("دفعة على الحساب، لا تُسدّد فاتورة بعينها.", "On account. No specific bill will be settled."),
                                    Modifier.testTag("${tag}_unapplied_advance_notice"), style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                val remainder = review.surplus
                                val invalid = review.unavailable || review.invalid.isNotEmpty() || (remainder != null && remainder.signum() < 0)
                                val message = when {
                                    review.unavailable -> lang.tr("تغيّرت الفواتير أو اختلفت العملة. راجع الاختيار.", "A bill changed or uses another currency. Check your selection.")
                                    review.invalid.isNotEmpty() -> lang.tr("راجع المبلغ المخصّص لكل فاتورة.", "Check the amount applied to each bill.")
                                    remainder == null -> lang.tr("المحدّد ${money(review.allocated)}", "Selected ${money(review.allocated)}")
                                    remainder.signum() < 0 -> {
                                        val excess = StitchBidiUtils.displayTokens(money(remainder.abs()))
                                        lang.tr("خفّض المبلغ المخصّص بمقدار $excess.", "Reduce allocations by $excess.")
                                    }
                                    !showProjection && !isRecovering -> null
                                    else -> lang.tr("للفواتير ${money(review.allocated)} · على الحساب ${money(remainder)}",
                                        "Applied ${money(review.allocated)} · On account ${money(remainder)}")
                                }
                                if (message != null) PaymentNotice(message, "${tag}_allocation_summary_card", invalid)
                            }
                            if (!isRecovering) {
                                PaymentPresets(
                                    party, lang, entry, review, full, balance, currency, editable,
                                    onEntry = ::update
                                )
                                SettlementBills(
                                    party, lang, entry, review, currency, settlementTargets, isLoadingTargets, targetsHasMore,
                                    targetsError, minorUnits, editable && supportsLinks, showProjection, onRetryTargets, onLoadMoreTargets, ::update
                                )
                            } else {
                                for (line in review.requested) {
                                    val key = "${line.targetType}:${line.targetId}"
                                    val number = byId[key]?.targetNumber ?: line.targetId
                                    DocumentPreviewText("#$number · ${money(line.amountExact)}", MaterialTheme.typography.bodySmall)
                                }
                            }
                            TraderField(
                                value = entry.note, onValueChange = { update(entry.copy(note = it)) }, enabled = editable,
                                label = { Text(lang.tr("ملاحظة (اختياري)", "Note (optional)")) },
                                modifier = Modifier.fillMaxWidth()
                                    .testTag(if (collecting) "payment_note_input" else "supplier_pay_note_input")
                                    .onPreviewKeyEvent { event ->
                                        // Keep Enter for newlines, but use Tab to reach the actions.
                                        if (event.key != Key.Tab || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                                            return@onPreviewKeyEvent false
                                        }
                                        if (event.type == KeyEventType.KeyDown) {
                                            focus.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                                        }
                                        true
                                    }
                            )
                        }
                        if (largeText) PaymentActions(submitLabel, lang, tag, valid, busy, ::submit, ::cancelPayment)
                    }
                    if (!largeText) PaymentActions(submitLabel, lang, tag, valid, busy, ::submit, ::cancelPayment)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PaymentActions(
    label: String,
    lang: AppLanguage,
    tag: String,
    valid: Boolean,
    busy: Boolean,
    submit: () -> Unit,
    dismiss: () -> Unit
) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TextButton(onClick = dismiss, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(lang.tr("إلغاء", "Cancel"))
        }
        StitchPrimaryButton(onClick = submit, enabled = valid,
            modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_${tag}_payment_button")) {
            DocumentPreviewText(label, LocalTextStyle.current)
        }
    }
}

@Composable
private fun PaymentNotice(text: String, tag: String, error: Boolean = false) {
    DocumentPreviewText(
        text, style = MaterialTheme.typography.bodyMedium.copy(
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        ),
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun PaymentField(
    value: String,
    label: String,
    tag: String,
    editable: Boolean,
    correction: String?,
    errorTag: String,
    edit: (String) -> Unit
) {
    SelectAllNumericField(
        value = value,
        onValueChange = { edit(WesternFormatters.decimalEdit(it)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        enabled = editable, isError = correction != null, label = { Text(label) },
        errorDescription = correction,
        supportingText = correction?.let { message ->
            { Text(message, Modifier.testTag(errorTag).semantics(mergeDescendants = true) {}) }
        },
        textStyle = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PaymentPresets(
    party: TradeParty,
    lang: AppLanguage,
    entry: PaymentEntry,
    review: LinkedPayment,
    full: String?,
    balance: BigDecimal?,
    currency: String,
    editable: Boolean,
    onEntry: (PaymentEntry) -> Unit
) {
    val tag = party.tag
    val shortcut = if (party == TradeParty.Customer) "collect" else "pay_supplier"
    val hasLinks = entry.links.isNotEmpty()
    val linked = review.allocated.takeIf { it.signum() > 0 && review.invalid.isEmpty() && !review.unavailable }?.cashText(2)
    if (full == null && balance != null && balance > BigDecimal.ZERO) {
        val due = StitchBidiUtils.formatHumanMoney2dp(balance, currency, lang)
        TextButton(enabled = false, onClick = {}, modifier = Modifier.testTag("${shortcut}_preset_full")) {
            DocumentPreviewText(lang.tr("كامل الرصيد $due", "Full balance $due"), LocalTextStyle.current)
        }
        Text(lang.tr("أدخل مبلغًا دون تقريب رصيد الحساب.", "Enter a payment without rounding the account balance."),
            Modifier.testTag("${tag}_full_debt_unrepresentable_note"), style = MaterialTheme.typography.bodySmall)
    }
    if (!hasLinks && (full == null || full == entry.amount)) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (full != null && full != entry.amount) {
            TextButton(
                enabled = editable, onClick = { onEntry(entry.copy(amount = full, amountEdited = true)) },
                modifier = Modifier.testTag("${shortcut}_preset_full")
            ) { Text(lang.tr("كامل الرصيد", "Full balance")) }
        }
        if (linked != null && linked != entry.amount) {
            TextButton(
                enabled = editable, onClick = { onEntry(entry.copy(amount = linked, amountEdited = false)) },
                modifier = Modifier.testTag("${shortcut}_preset_total_allocated")
            ) { Text(lang.tr("مجموع المحدّد", "Selected total")) }
        }
        if (hasLinks) {
            TextButton(
                enabled = editable, onClick = { onEntry(entry.copy(links = emptyMap())) },
                modifier = Modifier.testTag("clear_${tag}_allocations_button")
            ) { Text(lang.tr("إلغاء الربط", "Clear links")) }
        }
    }
}

@Composable
private fun SettlementBills(
    party: TradeParty,
    lang: AppLanguage,
    entry: PaymentEntry,
    review: LinkedPayment,
    currency: String,
    targets: List<SettlementTarget>,
    loading: Boolean,
    hasMore: Boolean,
    error: String?,
    minorUnits: Int,
    editable: Boolean,
    showProjection: Boolean,
    retry: (() -> Unit)?,
    more: (() -> Unit)?,
    onEntry: (PaymentEntry) -> Unit
) {
    if (targets.isEmpty() && !loading && !hasMore && error == null) return
    val tag = party.tag
    Text(
        lang.tr("ربط بفواتير أو رصيد افتتاحي (اختياري)", "Apply to bills or opening balance (optional)"),
        Modifier.testTag("${tag}_settlement_targets_section").semantics { heading() },
        style = MaterialTheme.typography.titleSmall
    )
    if (error != null) {
        PaymentNotice(lang.tr("تعذّر تحميل المستحقات. تحقّق منها قبل ربط الدفعة.",
            "Open bills couldn’t be loaded. Check them before applying the payment."), "${tag}_bill_error", true)
        if (retry != null) TextButton(enabled = !loading && editable, onClick = retry) {
            Text(lang.tr("حاول مجددًا", "Try again"))
        }
    }
    for (target in targets) key(target.link) {
        val link = target.link
        val suffix = "${target.targetType}_${target.targetId}"
        val type = when (target.targetType) {
            "opening_trade_item" -> lang.tr("رصيد افتتاحي", "Opening balance")
            "purchase" -> lang.tr("فاتورة شراء", "Purchase")
            else -> lang.tr("فاتورة", "Invoice")
        }
        val reference = "$type \u2066#${target.targetNumber}\u2069"
        val selected = link in entry.links
        val region = Modifier.fillMaxWidth().testTag("target_card_$link")
        val due = target.remainingAmountExact
        val remaining = StitchBidiUtils.displayTokens(StitchBidiUtils.formatHumanMoney2dp(due, target.currency, lang))
        Column(region) {
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = selected, enabled = editable,
                    onCheckedChange = { checked ->
                        val unlinked = review.surplus?.takeIf { entry.amountEdited && it.signum() > 0 }
                        val initial = if (unlinked == null) due else due.min(unlinked)
                        val default = if (target.currency == currency && target.currencyMinorUnits == minorUnits)
                            initial.cashText(minorUnits).orEmpty() else ""
                        val next = if (checked) entry.links + (link to default) else entry.links - link
                        onEntry(if (target.currency == currency && target.currencyMinorUnits == minorUnits)
                            entry.linked(next, minorUnits) else entry.copy(links = next))
                    },
                    modifier = Modifier.testTag("target_checkbox_$suffix").semantics {
                        contentDescription = "$reference · $remaining"
                    }
                )
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text(reference, style = MaterialTheme.typography.titleSmall)
                    if (target.businessDate.isNotBlank()) Text("\u2066${target.businessDate}\u2069", style = MaterialTheme.typography.bodySmall)
                    Text(lang.tr("المتبقي: $remaining", "Remaining: $remaining"), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (selected) {
                val text = entry.links.getValue(link)
                val unit = WesternFormatters.formatReceiptCurrencyTag(target.currency, lang)
                val paid = cashValue(text, minorUnits)
                val precisionHint = due.cashText(minorUnits) == null && (paid == null || paid > due)
                val correction = when {
                    precisionHint -> lang.tr("أدخل مبلغًا ضمن المستحق بخانتين كحد أقصى.",
                        "Stay within the balance. Use up to two decimals.")
                    paid == null -> lang.tr("أدخل مبلغًا موجبًا بدقة العملة.", "Enter a positive amount in this currency.")
                    paid > due -> lang.tr("أدخل مبلغًا لا يتجاوز $remaining.", "Enter up to $remaining.")
                    else -> null
                }
                PaymentField(
                    text, lang.tr("المبلغ المخصّص\u00A0$unit", "Amount to apply\u00A0$unit"), "target_allocation_input_$suffix",
                    editable, correction, if (precisionHint) "target_2dp_hint_$suffix" else "target_error_$suffix"
                ) { next ->
                    val links = entry.links + (link to next)
                    onEntry(if (review.unavailable) entry.copy(links = links) else entry.linked(links, minorUnits))
                }
                if (showProjection && paid != null) {
                    val after = StitchBidiUtils.displayTokens(StitchBidiUtils.formatHumanMoney2dp(due - paid, target.currency, lang))
                    Text(lang.tr("المتبقي على المستند بعد الدفعة $after", "Document after payment $after"),
                        Modifier.padding(vertical = 6.dp).testTag("target_remainder_$suffix"),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    if (loading) Text(lang.tr("جارٍ تحميل المستحقات…", "Loading open bills…"))
    if (hasMore && error == null) {
        if (targets.isEmpty()) {
            Text(lang.tr("توجد صفحات أخرى.", "More pages are available."),
                Modifier.testTag("${tag}_targets_continuation_banner"))
        }
        val moreTag = if (party == TradeParty.Customer) "load_more_targets_button" else "load_more_supplier_targets_button"
        TextButton(
            onClick = { more?.invoke() },
            enabled = !loading && more != null,
            modifier = Modifier.testTag(moreTag)
        ) { Text(lang.tr("عرض المزيد", "Show more")) }
    }
}


@Composable
fun CustomerPaymentCollectionDialog(
    customer: Customer,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onConfirmPayment: ((customerId: String, amountIls: Double, note: String, paymentId: String) -> Unit)? = null,
    onConfirmPaymentExact: ((customerId: String, amount: BigDecimal, note: String, paymentId: String, allocations: List<PaymentAllocationInput>) -> Unit)? = null,
    onConfirmPaymentExactWithResult: ((customerId: String, amount: BigDecimal, note: String, paymentId: String, allocations: List<PaymentAllocationInput>, onComplete: (Result<CustomerTransaction>) -> Unit) -> Unit)? = null,
    settlementTargets: List<SettlementTarget> = emptyList(),
    isLoadingTargets: Boolean = false,
    targetsError: String? = null,
    targetsHasMore: Boolean = false,
    onLoadMoreTargets: (() -> Unit)? = null,
    onRetryTargets: (() -> Unit)? = null,
    currency: String = "ILS",
    minorUnits: Int = 2,
    operationId: String? = null,
    initialDraft: StrictJsonObject? = null,
    isRecovering: Boolean = false,
    isSubmitting: Boolean = false,
    inlineError: PaymentFormError? = null,
    demo: Boolean = false
) {
    val supportsLinks = onConfirmPaymentExactWithResult != null || onConfirmPaymentExact != null
    PaymentDialog(
        TradeParty.Customer, customer.id, customer.name(lang),
        partyReference(customer.id, customer.code, customer.phone, demo), customer.balanceExact, lang, onDismiss,
        settlementTargets, isLoadingTargets, targetsError, targetsHasMore, onLoadMoreTargets, onRetryTargets,
        currency, minorUnits, operationId, initialDraft, isRecovering, isSubmitting, inlineError,
        canSubmit = supportsLinks || onConfirmPayment != null, supportsLinks = supportsLinks
    ) { amount, note, operation, links, complete ->
        when {
            onConfirmPaymentExactWithResult != null ->
                onConfirmPaymentExactWithResult(customer.id, amount, note, operation, links) { complete(it.exceptionOrNull()) }
            onConfirmPaymentExact != null -> {
                onConfirmPaymentExact(customer.id, amount, note, operation, links)
                complete(null)
            }
            else -> {
                onConfirmPayment?.invoke(customer.id, amount.toDouble(), note, operation)
                complete(null)
            }
        }
    }
}

@Composable
fun PaySupplierDialog(
    supplier: Supplier,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onPaySupplier: (supplier: Supplier, amount: Double, paymentId: String) -> Result<SupplierPayment>,
    onPaySupplierWithResult: ((supplier: Supplier, amount: Double, paymentId: String, onComplete: (Result<SupplierPayment>) -> Unit) -> Unit)? = null,
    onPaySupplierExactWithResult: ((supplier: Supplier, amount: BigDecimal, note: String, paymentId: String, allocations: List<PaymentAllocationInput>, onComplete: (Result<SupplierPayment>) -> Unit) -> Unit)? = null,
    settlementTargets: List<SettlementTarget> = emptyList(),
    isLoadingTargets: Boolean = false,
    targetsError: String? = null,
    targetsHasMore: Boolean = false,
    onLoadMoreTargets: (() -> Unit)? = null,
    onRetryTargets: (() -> Unit)? = null,
    currency: String = "ILS",
    minorUnits: Int = 2,
    operationId: String? = null,
    initialDraft: StrictJsonObject? = null,
    isRecovering: Boolean = false,
    isSubmitting: Boolean = false,
    inlineError: PaymentFormError? = null,
    demo: Boolean = false
) {
    PaymentDialog(
        TradeParty.Supplier, supplier.id, supplier.name(lang),
        partyReference(supplier.id, supplier.code, supplier.phone, demo), supplier.netBalanceExact, lang, onDismiss,
        settlementTargets, isLoadingTargets, targetsError, targetsHasMore, onLoadMoreTargets, onRetryTargets,
        currency, minorUnits, operationId, initialDraft, isRecovering, isSubmitting, inlineError,
        canSubmit = true, supportsLinks = onPaySupplierExactWithResult != null
    ) { amount, note, operation, links, complete ->
        val finished: (Result<SupplierPayment>) -> Unit = { result ->
            complete(result.exceptionOrNull())
            if (result.isSuccess) onDismiss()
        }
        when {
            onPaySupplierExactWithResult != null -> onPaySupplierExactWithResult(supplier, amount, note, operation, links, finished)
            onPaySupplierWithResult != null -> onPaySupplierWithResult(supplier, amount.toDouble(), operation, finished)
            else -> finished(onPaySupplier(supplier, amount.toDouble(), operation))
        }
    }
}

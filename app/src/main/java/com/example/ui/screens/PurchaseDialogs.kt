package com.example.ui.screens

import com.example.data.mobile.contract.toNullableString

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import com.example.data.ProductSearch
import com.example.model.ProductCategory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import com.example.model.PaymentAllocationInput
import com.example.model.SettlementTarget
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.model.AppLanguage
import com.example.model.Product
import com.example.model.PurchaseBill
import com.example.model.PurchaseLineItem
import com.example.model.structuredTotal
import com.example.model.purchaseMoneyMax
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.SupplierPayment
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericOutlinedTextField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import java.math.RoundingMode
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import java.util.UUID

/**
 * Cohesive Purchasing Dialogs and Document Presentation Components.
 *
 * Implements strict domain validation, multi-line structured purchasing,
 * idempotent GRN operation replay guards, and immediate typed Result error surfacing.
 */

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
    initialDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    isRecovering: Boolean = false,
    isSubmitting: Boolean = false,
    inlineError: String? = null
) {
    val localSubmissionId by rememberSaveable(supplier.id) { mutableStateOf(UUID.randomUUID().toString()) }
    val submissionId = if (!operationId.isNullOrBlank()) operationId else localSubmissionId
    val initialPayStr = if ((supplier.balanceOwedExact ?: BigDecimal.ZERO) > BigDecimal.ZERO) {
        PaymentDecimalConsistency.cashEntryText(supplier.balanceOwedExact!!, minorUnits).orEmpty()
    } else {
        ""
    }
    val draftSupplierId = initialDraft?.properties?.get("supplier_id").toNullableString()
    val isBlockedByOtherDraft = isRecovering && !draftSupplierId.isNullOrBlank() && draftSupplierId != supplier.id
    val isRecoveringCurrentSupplier = isRecovering && (draftSupplierId.isNullOrBlank() || draftSupplierId == supplier.id)
    val restoredDraft = remember(initialDraft, isRecoveringCurrentSupplier, minorUnits) {
        if (isRecoveringCurrentSupplier) extractDraftPaymentValues(initialDraft, minorUnits) else null
    }

    var payAmountText by rememberSaveable(supplier.id) { mutableStateOf(restoredDraft?.first ?: initialPayStr) }
    var payNoteText by rememberSaveable(supplier.id) { mutableStateOf(restoredDraft?.second ?: "") }
    var isSubmittingPay by rememberSaveable(supplier.id) { mutableStateOf(false) }
    var payInlineError by rememberSaveable(supplier.id) { mutableStateOf<String?>(null) }
    val effectiveSubmitting = isSubmitting || isSubmittingPay

    LaunchedEffect(Unit) {
        if (inlineError == null) {
            payInlineError = null
        }
    }

    LaunchedEffect(inlineError) {
        if (inlineError != null) {
            payInlineError = inlineError
        }
    }
    val displayedInlineError = payInlineError ?: inlineError

    // Map of targetKey ("${targetType}:${targetId}") -> allocation amount text
    val selectedAllocations = remember {
        mutableStateMapOf<String, String>().apply {
            restoredDraft?.third?.let { putAll(it) }
        }
    }

    LaunchedEffect(isRecoveringCurrentSupplier, restoredDraft) {
        if (isRecoveringCurrentSupplier && restoredDraft != null) {
            payAmountText = restoredDraft.first
            payNoteText = restoredDraft.second
            selectedAllocations.clear()
            selectedAllocations.putAll(restoredDraft.third)
        }
    }

    val totalAllocatedExact = remember(selectedAllocations.toMap()) {
        selectedAllocations.values.fold(BigDecimal.ZERO) { acc, s ->
            val bd = s.toBigDecimalOrNull() ?: BigDecimal.ZERO
            acc.add(bd)
        }
    }

    val enteredAmountExact = remember(payAmountText) {
        payAmountText.toBigDecimalOrNull()
    }
    val validEnteredAmountExact = enteredAmountExact ?: BigDecimal.ZERO
    val isAmountPrecisionValid = PaymentDecimalConsistency.fitsCashEntry(validEnteredAmountExact, minorUnits)
    val areAllocationsValid = selectedAllocations.values.all {
        val amount = it.toBigDecimalOrNull()
        amount != null && amount > BigDecimal.ZERO && PaymentDecimalConsistency.fitsCashEntry(amount, minorUnits)
    }
    val currencySymbolOrCode = if (currency == "ILS") "₪" else currency

    val projectedOwed: BigDecimal? = remember(supplier.balanceOwedExact, enteredAmountExact) {
        if (supplier.balanceOwedExact == null) null
        else supplier.balanceOwedExact.subtract(validEnteredAmountExact)
    }

    val hasAllocations = selectedAllocations.isNotEmpty()
    val isOverAllocated = enteredAmountExact != null && totalAllocatedExact > enteredAmountExact
    val unallocatedSurplus = if (enteredAmountExact != null && enteredAmountExact > totalAllocatedExact) {
        enteredAmountExact.subtract(totalAllocatedExact)
    } else {
        BigDecimal.ZERO
    }

    LaunchedEffect(supplier.id) {
        if (settlementTargets.isEmpty() && !isLoadingTargets && targetsError == null) {
            onRetryTargets?.invoke()
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!effectiveSubmitting) {
                onDismiss()
            }
        },
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = if (hasAllocations) {
                    lang.tr("صرف دفعة نقدية مخصصة للمورد", "Pay Supplier (Allocated Settlement)")
                } else {
                    lang.tr("صرف دفعة نقدية للمورد (دفعة مقدمة غير مخصصة)", "Pay Supplier (Unapplied Advance)")
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isRecoveringCurrentSupplier) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supplier_pay_recovery_banner")
                    ) {
                        Text(
                            text = lang.tr(
                                "توجد عملية صرف غير مؤكدة بنفس المعرّف. تم استعادة البيانات الأصلية للتحقق من حالة الخادم دون تكرار القيد.",
                                "Recovering unverified supplier payment with same operation key. Confirm to verify receipt status without duplicate posting."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                } else if (isBlockedByOtherDraft) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supplier_pay_blocked_banner")
                    ) {
                        Text(
                            text = lang.tr(
                                "توجد عملية صرف غير محسومة لمورد آخر. يجب إتمامها أو التحقق من حالتها أولاً قبل بدء دفعة جديدة.",
                                "Another supplier payment has an unresolved status. Resolve or verify that payment before starting a new one."
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                if (!hasAllocations) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supplier_unapplied_advance_notice")
                    ) {
                        Text(
                            text = lang.tr(
                                "سند صرف نقدي غير مخصص (دفعة مقدمة على الحساب). لا يقوم هذا السند بتسوية فواتير مشتريات أو ذمم محددة آلياً.",
                                "Unapplied advance disbursement on account. This transaction does not automatically settle specific purchase bills or debts."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isOverAllocated) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, if (isOverAllocated) MaterialTheme.colorScheme.error.copy(alpha = 0.5f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth().testTag("supplier_allocation_summary_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (isOverAllocated) Icons.Default.Warning else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (isOverAllocated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = lang.tr(
                                        "إجمالي المخصص للفواتير والذمم: ${StitchBidiUtils.formatHumanMoney2dp(totalAllocatedExact, currency, lang)}",
                                        "Total allocated to targets: ${StitchBidiUtils.formatHumanMoney2dp(totalAllocatedExact, currency, lang)}"
                                    ),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (isOverAllocated) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            if (unallocatedSurplus > BigDecimal.ZERO) {
                                Text(
                                    text = lang.tr(
                                        "المتبقي كدفعة مقدمة غير مخصصة: ${StitchBidiUtils.formatHumanMoney2dp(unallocatedSurplus, currency, lang)}",
                                        "Unallocated advance remainder: ${StitchBidiUtils.formatHumanMoney2dp(unallocatedSurplus, currency, lang)}"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            if (isOverAllocated) {
                                Text(
                                    text = lang.tr(
                                        "خطأ: مجموع المخصصات يتجاوز المبلغ المصروف نقداً!",
                                        "Error: Total allocations exceed cash paid!"
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }

                if (displayedInlineError != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) { }
                            .testTag("supplier_pay_inline_error")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = displayedInlineError,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // Current Payable Status Card
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = supplier.name(lang),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val supAdvExact = when {
                            supplier.advancesExact != null && supplier.advancesExact > BigDecimal.ZERO -> supplier.advancesExact
                            supplier.balanceOwedExact != null && supplier.balanceOwedExact < BigDecimal.ZERO -> supplier.balanceOwedExact.abs()
                            else -> null
                        }
                        Text(
                            text = when {
                                supAdvExact != null -> "${lang.tr("له رصيد مقدم حالياً:", "Advance credit balance:")} ${StitchBidiUtils.formatHumanMoney2dp(supAdvExact, currency, lang)}"
                                supplier.balanceOwedExact == null -> lang.tr("الرصيد غير متاح", "Balance unavailable")
                                supplier.balanceOwedExact > BigDecimal.ZERO -> "${lang.tr("الرصيد المستحق:", "Balance Due:")} ${StitchBidiUtils.formatHumanMoney2dp(supplier.balanceOwedExact, currency, lang)}"
                                else -> {
                                    val zeroStr = StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)
                                    lang.tr("الرصيد المستحق: خالص ($zeroStr)", "Balance Due: Settled ($zeroStr)")
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = when {
                                supAdvExact != null -> TraderTheme.financial.income
                                supplier.balanceOwedExact == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                supplier.balanceOwedExact > BigDecimal.ZERO -> TraderTheme.financial.debit
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                // Open Settlement Targets Selection Section (displayed when targets exist, loading, error, or has more)
                val showSupplierTargetsSection = settlementTargets.isNotEmpty() || targetsHasMore || isLoadingTargets || targetsError != null
                if (showSupplierTargetsSection) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().testTag("supplier_settlement_targets_section")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("فواتير المشتريات والذمم المفتوحة (اختياري)", "Open Purchase Targets (Optional)"),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                                if (hasAllocations) {
                                    TextButton(
                                        onClick = { selectedAllocations.clear() },
                                        enabled = !effectiveSubmitting && !isRecovering,
                                        modifier = Modifier.heightIn(min = 32.dp).testTag("clear_supplier_allocations_button")
                                    ) {
                                        Text(
                                            text = lang.tr("إلغاء التخصيص", "Clear"),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }

                            if (isLoadingTargets) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = lang.tr("جاري تحميل الذمم المفتوحة...", "Loading open targets..."),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (targetsError != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = targetsError,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { onRetryTargets?.invoke() },
                                        modifier = Modifier.heightIn(min = 32.dp)
                                    ) {
                                        Text(lang.tr("إعادة المحاولة", "Retry"), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }

                            if (settlementTargets.isEmpty() && !isLoadingTargets && targetsError == null) {
                                if (targetsHasMore) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                                        modifier = Modifier.fillMaxWidth().testTag("supplier_targets_continuation_banner")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = lang.tr(
                                                    "توجد سجلات إضافية في السجل التاريخي — اضغط لمتابعة فحص الذمم المفتوحة",
                                                    "Historical records scan continuing — tap Load More to continue searching open targets"
                                                ),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer
                                            )
                                            TextButton(
                                                onClick = { onLoadMoreTargets?.invoke() },
                                                modifier = Modifier.heightIn(min = 36.dp).testTag("load_more_supplier_targets_button")
                                            ) {
                                                Text(
                                                    lang.tr("تحميل المزيد من الذمم", "Load More Targets"),
                                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Text(
                                        text = lang.tr(
                                            "لا توجد فواتير مشتريات أو ذمم افتتاحية مفتوحة — تسجل الدفعة كدفعة مقدمة على الحساب.",
                                            "No open purchase bills or opening trade targets found — payment will be recorded as unapplied advance."
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            settlementTargets.forEach { target ->
                                val key = "${target.targetType}:${target.targetId}"
                                val isChecked = selectedAllocations.containsKey(key)
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isChecked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                    border = BorderStroke(1.dp, if (isChecked) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth().testTag("target_card_$key")
                                ) {
                                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Checkbox(
                                                    checked = isChecked,
                                                    enabled = !effectiveSubmitting && !isRecovering,
                                                    onCheckedChange = { checked ->
                                                        payInlineError = null
                                                        if (checked) {
                                                            val targetStr = PaymentDecimalConsistency.cashEntryText(target.remainingAmountExact, minorUnits)
                                                            selectedAllocations[key] = targetStr.orEmpty()
                                                            if (targetStr != null && validEnteredAmountExact < target.remainingAmountExact) {
                                                                payAmountText = targetStr
                                                            }
                                                        } else {
                                                            selectedAllocations.remove(key)
                                                        }
                                                    },
                                                    modifier = Modifier.testTag("target_checkbox_${target.targetType}_${target.targetId}")
                                                )
                                                Column {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        if (target.targetType == "purchase") {
                                                            StitchBadge(
                                                                text = lang.tr("شراء #${target.targetNumber}", "Purchase #${target.targetNumber}"),
                                                                tone = StitchBadgeTone.PRIMARY
                                                            )
                                                        } else if (target.targetType == "opening_trade_item") {
                                                            StitchBadge(
                                                                text = lang.tr("رصيد افتتاحي #${target.targetNumber}", "Opening #${target.targetNumber}"),
                                                                tone = StitchBadgeTone.WARNING
                                                            )
                                                        } else {
                                                            StitchBadge(
                                                                text = "${target.targetType} #${target.targetNumber}",
                                                                tone = StitchBadgeTone.NEUTRAL
                                                            )
                                                        }
                                                        Text(
                                                            text = target.businessDate,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                    Text(
                                                        text = lang.tr(
                                                            "المتبقي: ${StitchBidiUtils.formatHumanMoney2dp(target.remainingAmountExact, target.currency, lang)}",
                                                            "Remaining: ${StitchBidiUtils.formatHumanMoney2dp(target.remainingAmountExact, target.currency, lang)}"
                                                        ),
                                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                                    )
                                                }
                                            }

                                            if (isChecked) {
                                                val targetCurrencyTag = WesternFormatters.formatReceiptCurrencyTag(target.currency, lang)
                                                SelectAllNumericOutlinedTextField(
                                                    value = selectedAllocations[key] ?: "",
                                                    onValueChange = { newVal ->
                                                        payInlineError = null
                                                        val sanitized = WesternFormatters.sanitizeWesternDigits(newVal)
                                                        selectedAllocations[key] = sanitized
                                                    },
                                                    enabled = !effectiveSubmitting && !isRecovering,
                                                    label = { Text(lang.tr("المخصص $targetCurrencyTag", "Alloc $targetCurrencyTag"), style = MaterialTheme.typography.labelSmall) },
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(8.dp),
                                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold, textDirection = TextDirection.Ltr),
                                                    modifier = Modifier.width(115.dp).testTag("target_allocation_input_${target.targetType}_${target.targetId}")
                                                )
                                            }
                                        }
                                        if (isChecked) {
                                            val allocText = selectedAllocations[key].orEmpty()
                                            val requiresManual2dp = PaymentDecimalConsistency.cashEntryText(target.remainingAmountExact, minorUnits) == null
                                            val parsedAlloc = allocText.toBigDecimalOrNull()
                                            val isAllocValid = parsedAlloc != null &&
                                                parsedAlloc > BigDecimal.ZERO &&
                                                PaymentDecimalConsistency.fitsCashEntry(parsedAlloc, minorUnits)
                                            if (requiresManual2dp && !isAllocValid) {
                                                Text(
                                                    text = lang.tr(
                                                        "أدخل مبلغ التخصيص بخانتين عشريتين (المتبقي الدقيق لا يُعبَّأ تلقائياً)",
                                                        "Enter allocation at 2 decimals (exact remaining cannot auto-fill)"
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = TraderTheme.financial.warning,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = 12.dp)
                                                        .testTag("target_2dp_hint_${target.targetType}_${target.targetId}")
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (targetsHasMore && settlementTargets.isNotEmpty()) {
                                TextButton(
                                    onClick = { onLoadMoreTargets?.invoke() },
                                    modifier = Modifier.fillMaxWidth().testTag("load_more_supplier_targets_button")
                                ) {
                                    Text(
                                        lang.tr("تحميل المزيد من الذمم المفتوحة", "Load More Open Targets"),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                    )
                                }
                            }
                        }
                    }
                }

                SelectAllNumericOutlinedTextField(
                    value = payAmountText,
                    onValueChange = {
                        payAmountText = WesternFormatters.sanitizeWesternDigits(it)
                        payInlineError = null
                    },
                    enabled = !effectiveSubmitting && !isRecovering,
                    label = { Text(lang.tr("المبلغ المصروف نقداً ($currencySymbolOrCode) *", "Cash Amount ($currencySymbolOrCode) *")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        textDirection = TextDirection.Ltr
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supplier_pay_amount_input")
                )

                if (validEnteredAmountExact > BigDecimal.ZERO && !isAmountPrecisionValid) {
                    Text(
                        text = lang.tr("دقة المبلغ غير مسموحة لهذه العملة", "Amount exceeds cash precision for this currency"),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                // Quick Presets
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (totalAllocatedExact > BigDecimal.ZERO) {
                        val totalAllocatedStr = PaymentDecimalConsistency.cashEntryText(totalAllocatedExact, minorUnits)
                        item {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                                FilterChip(
                                    selected = payAmountText == totalAllocatedStr,
                                    enabled = !effectiveSubmitting && !isRecovering && totalAllocatedStr != null,
                                    onClick = {
                                        payInlineError = null
                                        totalAllocatedStr?.let { payAmountText = it }
                                    },
                                    label = {
                                        Text(
                                            text = lang.tr(
                                                "مجموع المخصص (${StitchBidiUtils.formatHumanMoney2dp(totalAllocatedExact, currency, lang)})",
                                                "Total Alloc (${StitchBidiUtils.formatHumanMoney2dp(totalAllocatedExact, currency, lang)})"
                                            ),
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondary
                                    ),
                                    modifier = Modifier.testTag("pay_supplier_preset_total_allocated")
                                )
                            }
                        }
                    }
                    if ((supplier.balanceOwedExact ?: BigDecimal.ZERO) > BigDecimal.ZERO) {
                        val fullStr = PaymentDecimalConsistency.cashEntryText(supplier.balanceOwedExact!!, minorUnits)
                        item {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                                FilterChip(
                                    selected = fullStr != null && payAmountText == fullStr,
                                    enabled = !effectiveSubmitting && !isRecovering && fullStr != null,
                                    onClick = {
                                        payInlineError = null
                                        fullStr?.let { payAmountText = it }
                                    },
                                    label = {
                                        Text(
                                            text = lang.tr(
                                                "كامل الدين (${StitchBidiUtils.formatHumanMoney2dp(supplier.balanceOwedExact!!, currency, lang)})",
                                                "Full Debt (${StitchBidiUtils.formatHumanMoney2dp(supplier.balanceOwedExact!!, currency, lang)})"
                                            ),
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier.testTag("pay_supplier_preset_full")
                                )
                            }
                        }
                    }
                    items(listOf(50, 100, 200)) { preset ->
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            FilterChip(
                                selected = payAmountText == preset.toString(),
                                enabled = !effectiveSubmitting && !isRecovering,
                                onClick = {
                                    payInlineError = null
                                    payAmountText = preset.toString()
                                },
                                label = { Text("$preset $currencySymbolOrCode") },
                                shape = RoundedCornerShape(10.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                }

                val supplierDebtExact = supplier.balanceOwedExact
                if (supplierDebtExact != null && supplierDebtExact > BigDecimal.ZERO &&
                    PaymentDecimalConsistency.cashEntryText(supplierDebtExact, minorUnits) == null
                ) {
                    Text(
                        text = lang.tr(
                            "خيار «كامل الدين» غير متاح لأن المستحق الدقيق (${StitchBidiUtils.formatHumanMoney2dp(supplierDebtExact, currency, lang)}) لا يُمثَّل بخانتين عشريتين للإدخال النقدي.",
                            "Full Debt shortcut is unavailable because exact payable (${StitchBidiUtils.formatHumanMoney2dp(supplierDebtExact, currency, lang)}) cannot be entered at 2 decimals."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supplier_full_debt_unrepresentable_note")
                    )
                }

                // Live Settlement Projection Card
                if (validEnteredAmountExact > BigDecimal.ZERO) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth().testTag("supplier_payment_projected_balance_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = when {
                                    supplier.balanceOwedExact == null || projectedOwed == null -> lang.tr("الرصيد غير متاح", "Balance unavailable")
                                    projectedOwed > BigDecimal.ZERO -> if (hasAllocations) {
                                        lang.tr(
                                            "الرصيد الدفتري المتبقي: ${StitchBidiUtils.formatHumanMoney2dp(projectedOwed, currency, lang)}",
                                            "Remaining book balance: ${StitchBidiUtils.formatHumanMoney2dp(projectedOwed, currency, lang)}"
                                        )
                                    } else {
                                        lang.tr(
                                            "الرصيد الدفتري المتبقي: ${StitchBidiUtils.formatHumanMoney2dp(projectedOwed, currency, lang)} (دفعة غير مخصصة)",
                                            "Remaining book balance: ${StitchBidiUtils.formatHumanMoney2dp(projectedOwed, currency, lang)} (Unapplied advance)"
                                        )
                                    }
                                    projectedOwed < BigDecimal.ZERO -> lang.tr(
                                        "دفعة مقدمة للمتجر (أمانة): ${StitchBidiUtils.formatHumanMoney2dp(projectedOwed.negate(), currency, lang)}",
                                        "Store unapplied advance credit: ${StitchBidiUtils.formatHumanMoney2dp(projectedOwed.negate(), currency, lang)}"
                                    )
                                    else -> {
                                        val zeroStr = StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)
                                        if (hasAllocations) {
                                            lang.tr(
                                                "الرصيد بعد الصرف: رصيد خالص ($zeroStr)",
                                                "Balance after payment: Settled ($zeroStr)"
                                            )
                                        } else {
                                            lang.tr(
                                                "الرصيد بعد السند: دفعة مقدمة غير مخصصة ($zeroStr — لا تسوي الفواتير آلياً)",
                                                "Balance after payment: Unapplied advance ($zeroStr — does not settle bills directly)"
                                            )
                                        }
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                color = when {
                                    supplier.balanceOwedExact == null || projectedOwed == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    projectedOwed > BigDecimal.ZERO -> TraderTheme.financial.debit
                                    projectedOwed < BigDecimal.ZERO -> TraderTheme.financial.warning
                                    else -> TraderTheme.financial.income
                                }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = payNoteText,
                    onValueChange = { payNoteText = it },
                    enabled = !effectiveSubmitting && !isRecovering,
                    label = { Text(lang.tr("البيان / ملاحظة السند (اختياري)", "Note (Optional)")) },
                    placeholder = { Text(lang.tr("مثال: صرف دفعة نقدية على الحساب", "e.g. Cash payment on account")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supplier_pay_note_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!effectiveSubmitting && !isBlockedByOtherDraft && validEnteredAmountExact > BigDecimal.ZERO && !isOverAllocated && isAmountPrecisionValid && areAllocationsValid) {
                        isSubmittingPay = true
                        payInlineError = null

                        val allocInputs = selectedAllocations.mapNotNull { (key, text) ->
                            val amt = text.toBigDecimalOrNull() ?: return@mapNotNull null
                            if (amt <= BigDecimal.ZERO) return@mapNotNull null
                            val parts = key.split(":", limit = 2)
                            if (parts.size == 2) {
                                val scaledAmt = if (amt.scale() < minorUnits) {
                                    amt.setScale(minorUnits, RoundingMode.UNNECESSARY)
                                } else {
                                    amt
                                }
                                PaymentAllocationInput(parts[0], parts[1], scaledAmt)
                            } else null
                        }

                        val finalAmount = if (validEnteredAmountExact.scale() < minorUnits) {
                            validEnteredAmountExact.setScale(minorUnits, RoundingMode.UNNECESSARY)
                        } else {
                            validEnteredAmountExact
                        }
                        if (onPaySupplierExactWithResult != null) {
                            onPaySupplierExactWithResult(supplier, finalAmount, payNoteText, submissionId, allocInputs) { result ->
                                isSubmittingPay = false
                                if (result.isSuccess) {
                                    onDismiss()
                                } else {
                                    val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                        "فشلت عملية صرف الدفعة للمورد، يُرجى المحاولة مرة أخرى",
                                        "Supplier payment failed, please retry"
                                    )
                                    val parts = rawErr.split(" | ", limit = 2)
                                    payInlineError = if (lang == AppLanguage.AR) {
                                        parts.firstOrNull()?.trim() ?: rawErr
                                    } else {
                                        parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                    }
                                }
                            }
                        } else if (onPaySupplierWithResult != null) {
                            onPaySupplierWithResult(supplier, finalAmount.toDouble(), submissionId) { result ->
                                isSubmittingPay = false
                                if (result.isSuccess) {
                                    onDismiss()
                                } else {
                                    val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                        "فشلت عملية صرف الدفعة للمورد، يُرجى المحاولة مرة أخرى",
                                        "Supplier payment failed, please retry"
                                    )
                                    val parts = rawErr.split(" | ", limit = 2)
                                    payInlineError = if (lang == AppLanguage.AR) {
                                        parts.firstOrNull()?.trim() ?: rawErr
                                    } else {
                                        parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                    }
                                }
                            }
                        } else {
                            val result = onPaySupplier(supplier, finalAmount.toDouble(), submissionId)
                            isSubmittingPay = false
                            if (result.isSuccess) {
                                onDismiss()
                            } else {
                                val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                    "فشلت عملية صرف الدفعة للمورد، يُرجى المحاولة مرة أخرى",
                                    "Supplier payment failed, please retry"
                                )
                                val parts = rawErr.split(" | ", limit = 2)
                                payInlineError = if (lang == AppLanguage.AR) {
                                    parts.firstOrNull()?.trim() ?: rawErr
                                } else {
                                    parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                }
                            }
                        }
                    }
                },
                enabled = !effectiveSubmitting && !isBlockedByOtherDraft && validEnteredAmountExact > BigDecimal.ZERO && !isOverAllocated && isAmountPrecisionValid && areAllocationsValid,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_supplier_payment_button")
            ) {
                Text(
                    text = when {
                        isRecoveringCurrentSupplier -> lang.tr("التحقق من حالة السند", "Verify Status & Retry")
                        validEnteredAmountExact > BigDecimal.ZERO -> if (hasAllocations) {
                            lang.tr(
                                "تأكيد صرف ${StitchBidiUtils.formatHumanMoney2dp(validEnteredAmountExact, currency, lang)} (مخصص ${StitchBidiUtils.formatHumanMoney2dp(totalAllocatedExact, currency, lang)})",
                                "Confirm ${StitchBidiUtils.formatHumanMoney2dp(validEnteredAmountExact, currency, lang)} (${StitchBidiUtils.formatHumanMoney2dp(totalAllocatedExact, currency, lang)} allocated)"
                            )
                        } else {
                            lang.tr(
                                "تأكيد صرف ${StitchBidiUtils.formatHumanMoney2dp(validEnteredAmountExact, currency, lang)} للمورد",
                                "Confirm ${StitchBidiUtils.formatHumanMoney2dp(validEnteredAmountExact, currency, lang)} Payment"
                            )
                        }
                        else -> lang.tr("تأكيد الصرف", "Confirm Payment")
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (!effectiveSubmitting) {
                        onDismiss()
                    }
                },
                enabled = !effectiveSubmitting,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

internal val LocalReceiptSession = androidx.compose.runtime.staticCompositionLocalOf<com.example.viewmodel.ReceiptSession?> { null }

@Composable
fun PhysicalGoodsReceiptDialog(
    bill: PurchaseBill,
    products: List<Product>,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onConfirmGrnResult: ((operationId: String, productId: String, receivedQty: Int, batchNote: String, lineId: String?) -> Result<StockMovement>)? = null,
    errorMessage: String? = null,
    onConfirmGrnWithResult: ((operationId: String, productId: String, receivedQty: Int, batchNote: String, lineId: String?, onComplete: (Result<StockMovement>) -> Unit) -> Unit)? = null,
    onConfirmGrnExactResult: ((operationId: String, productId: String, receivedQty: BigDecimal, batchNote: String, lineId: String?) -> Result<StockMovement>)? = null,
    reviewLineId: String? = null,
    onConfirmGrnExactWithResult: ((operationId: String, productId: String, receivedQty: BigDecimal, batchNote: String, lineId: String?, onComplete: (Result<StockMovement>) -> Unit) -> Unit)? = null
) {
    val session = LocalReceiptSession.current
    val observed = androidx.compose.runtime.key(session) { session?.state?.collectAsState()?.value }

    // Multi-line support: select active line
    val lines = if (reviewLineId != null) {
        listOf(bill.lines.singleOrNull { it.id == reviewLineId && (bill.isReceived || it.isReceived) } ?: return)
    } else bill.effectiveLines
    if (lines.isEmpty()) return
    var selectedLineId by rememberSaveable(bill.id, reviewLineId) {
        mutableStateOf(lines.firstOrNull { it.pendingQuantityExact > BigDecimal.ZERO }?.id ?: lines.firstOrNull()?.id ?: "")
    }

    val selectedLine = remember(lines, selectedLineId) {
        lines.firstOrNull { it.id == selectedLineId } ?: lines.firstOrNull()
    }

    val lineKey = selectedLine?.id.orEmpty()
    val attempt = observed?.takeIf { it.bill == bill.id && it.line == lineKey }
    LaunchedEffect(session, bill.id, lineKey, observed?.busy) {
        if (attempt == null) session?.open(bill.id, lineKey)
    }
    fun closeReceipt() {
        session?.dismiss(attempt)
        onDismiss()
    }
    LaunchedEffect(attempt?.confirmed) {
        if (attempt?.confirmed == true) closeReceipt()
    }
    val pending = attempt?.pending
    val ready = session == null || (attempt != null && !attempt.loading && !attempt.blocked && !attempt.confirmed && attempt.completed.isEmpty())
    val submissionId = attempt?.operation ?: if (session == null) {
        rememberSaveable(bill.id, lineKey) { UUID.randomUUID().toString() }
    } else ""

    val listedProduct = remember(products, selectedLine) {
        products.firstOrNull { it.id == selectedLine?.productId }
    }
    // Resolve only a fresh attempt. Replays use the saved terms even without catalog access.
    val lookupId = selectedLine?.productId?.takeIf {
        session != null && ready && pending == null && listedProduct == null && reviewLineId == null &&
            !bill.isReceived && !selectedLine.isReceived && selectedLine.pendingQuantityExact.signum() > 0
    }
    var resolvedProduct by remember(session, submissionId, lineKey, lookupId) { mutableStateOf<Product?>(null) }
    var checkingProduct by remember(session, submissionId, lineKey, lookupId) { mutableStateOf(lookupId != null) }
    LaunchedEffect(session, submissionId, lineKey, lookupId) {
        if (session != null && lookupId != null) {
            resolvedProduct = session.resolveProduct(lookupId)
            checkingProduct = false
        }
    }
    val expectedProduct = listedProduct?.takeIf { it.isStockTracked } ?: resolvedProduct

    val maxReceivableQtyExact = if (selectedLine != null) {
        selectedLine.pendingQuantityExact
    } else {
        bill.pendingQuantityExact.coerceAtLeast(BigDecimal.ZERO)
    }
    val maxReceivableQty = maxReceivableQtyExact.toInt().coerceAtLeast(0)
    var editableQty by rememberSaveable(bill.id, selectedLineId) {
        mutableStateOf(maxReceivableQtyExact.stripTrailingZeros().toPlainString())
    }
    val receivingQtyText = pending?.quantity?.stripTrailingZeros()?.toPlainString() ?: editableQty
    val receivingQtyExact = receivingQtyText.toBigDecimalOrNull()
    val isQtyValid = receivingQtyExact != null && receivingQtyExact > BigDecimal.ZERO && (pending != null || receivingQtyExact <= maxReceivableQtyExact) &&
        receivingQtyExact.stripTrailingZeros().scale() <= 6 &&
        (onConfirmGrnExactWithResult != null || onConfirmGrnExactResult != null ||
            runCatching { receivingQtyExact.intValueExact() }.isSuccess)
    val receivingQty = receivingQtyExact?.toInt() ?: 0

    var editableNote by rememberSaveable(bill.id) {
        mutableStateOf("استلام مخزني مطابق للفاتورة ${WesternFormatters.formatBillCode(bill.billNumber)}")
    }
    val batchNote = pending?.note ?: editableNote
    var localBusy by remember(bill.id) { mutableStateOf(false) }
    val isSubmittingGrn = observed?.busy == true || localBusy
    var grnInlineError by rememberSaveable(bill.id) { mutableStateOf(errorMessage) }
    val originalOnly = reviewLineId != null || bill.isReceived || selectedLine?.isReceived == true ||
        (pending != null && expectedProduct == null)
    val canConfirm = ready && if (originalOnly) {
        pending != null && onConfirmGrnExactWithResult != null && selectedLine != null
    } else expectedProduct != null && (pending != null || maxReceivableQtyExact > BigDecimal.ZERO)

    val previouslyReceivedExact = selectedLine?.receivedQuantityExact ?: bill.receivedQuantityExact
    val previouslyReceived = previouslyReceivedExact.toInt()
    val remainingAfterThisExact = (maxReceivableQtyExact - (receivingQtyExact ?: BigDecimal.ZERO)).coerceAtLeast(BigDecimal.ZERO)
    val remainingAfterThis = remainingAfterThisExact.toInt()

    AlertDialog(
        // Measure against the display like BillDialog so the editable form can resize
        // without cycling through platform wrap-content window constraints.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp),
        onDismissRequest = {
            if (!isSubmittingGrn) {
                closeReceipt()
            }
        },
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = lang.tr(
                    "سند استلام بضاعة للمستودع • ${WesternFormatters.formatBillCode(bill.billNumber)}",
                    "Goods Receipt • ${WesternFormatters.formatBillCode(bill.billNumber)}"
                ),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (attempt != null && attempt.completed.isNotEmpty()) {
                    Text(lang.tr(
                        "تم تأكيد الاستلام. قد تكون الكمية المتبقية غير محدثة. راجع السندات ولا تسجل البضاعة نفسها مرة أخرى.",
                        "Receipt confirmed. The remaining quantity may be out of date. Review these receipts and do not receive the same goods twice."
                    ))
                    attempt.completed.forEach { (id, receipt) ->
                        val quantity = receipt.quantity.stripTrailingZeros().toPlainString()
                        Text(lang.tr(
                            "سند $id • ${receipt.date} • الكمية $quantity • المستودع ${receipt.warehouse}",
                            "Receipt $id • ${receipt.date} • Quantity $quantity • Warehouse ${receipt.warehouse}"
                        ))
                        if (receipt.note.isNotBlank()) Text(receipt.note)
                    }
                    if (!originalOnly && maxReceivableQtyExact.signum() > 0) {
                        TextButton(
                            onClick = {
                                editableQty = ""
                                editableNote = ""
                                session?.acknowledge(attempt)
                            },
                            modifier = Modifier.testTag("grn_review_confirmed")
                        ) {
                            Text(lang.tr("راجعت السندات وأريد تسجيل استلام جديد", "I reviewed these receipts. Start a new receipt"))
                        }
                    }
                }
                val currentError = when {
                    attempt?.completed?.isNotEmpty() == true -> null
                    attempt?.blocked == true -> lang.tr(
                        "تعذر التحقق من الاستلام السابق. راجع سجل الاستلام مع المسؤول قبل المتابعة.",
                        "Cannot verify the previous receipt. Check receipt history with a manager before continuing."
                    )
                    pending != null -> lang.tr(
                        "الاستلام غير مؤكد. أعد المحاولة بنفس البيانات فقط. التاريخ ${pending.date}، المستودع ${pending.warehouse}",
                        "Receipt unconfirmed. Retry only the original receipt dated ${pending.date} for warehouse ${pending.warehouse}."
                    )
                    reviewLineId != null && ready -> lang.tr(
                        "لا يوجد استلام سابق بانتظار التأكيد لهذا السطر.", "No unconfirmed receipt for this line."
                    )
                    attempt?.failed == true -> lang.tr("لم يتم الاستلام. راجع البيانات وصححها ثم أعد المحاولة.",
                        "Receipt unsuccessful. Check and correct the details before trying again.")
                    session != null -> null
                    else -> grnInlineError ?: errorMessage
                }
                if (!currentError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) { }
                            .testTag("goods_receipt_inline_error")
                    ) {
                        Text(
                            text = currentError,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("goods_receipt_error")
                        )
                    }
                }

                // If multiple lines, show line selector chips
                if (lines.size > 1) {
                    Text(
                        text = lang.tr("اختر الصنف المراد استلامه:", "Select line to receive:"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(lines, key = { it.id }) { line ->
                            val linePendingExact = line.pendingQuantityExact
                            FilterChip(
                                selected = line.id == selectedLineId,
                                enabled = !isSubmittingGrn,
                                onClick = {
                                    selectedLineId = line.id
                                    editableQty = linePendingExact.stripTrailingZeros().toPlainString()
                                },
                                label = {
                                    Text("${line.name(lang)} (${linePendingExact.stripTrailingZeros().toPlainString()})")
                                },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.testTag("grn_line_chip_${line.id}")
                            )
                        }
                    }
                }

                if (originalOnly && selectedLine != null && (reviewLineId != null || pending != null)) {
                    Text(selectedLine.name(lang))
                    if (pending != null) {
                        Text(lang.tr("الكمية الأصلية", "Original quantity") +
                            " • " + receivingQtyText + " " + selectedLine.documentUnitName.orEmpty(),
                            modifier = Modifier.testTag("grn_original_quantity"))
                        if (pending.note.isNotBlank()) Text(pending.note, modifier = Modifier.testTag("grn_original_note"))
                    } else if (attempt == null || attempt.loading) {
                        Text(lang.tr("جارٍ التحقق من الاستلام…", "Checking receipt…"))
                    }
                } else if (expectedProduct != null) {
                    val unitStr = selectedLine?.documentUnitName ?: expectedProduct.unit(lang)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grn_product_chip_${expectedProduct.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = expectedProduct.name(lang),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = lang.tr("الكمية المطلوبة بالفاتورة:", "Ordered Qty:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val orderedDisplay = (selectedLine?.quantityExact ?: bill.expectedQuantityExact).stripTrailingZeros().toPlainString()
                                Text(
                                    text = "$orderedDisplay $unitStr",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                            if (previouslyReceivedExact > BigDecimal.ZERO) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = lang.tr("المستلم سابقاً:", "Previously Received:"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val prevDisplay = previouslyReceivedExact.stripTrailingZeros().toPlainString()
                                    Text(
                                        text = "$prevDisplay $unitStr",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = lang.tr("المتبقي بعد هذا الاستلام:", "Remaining After:"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                val remainingDisplay = remainingAfterThisExact.stripTrailingZeros().toPlainString()
                                Text(
                                    text = "$remainingDisplay $unitStr",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = if (remainingAfterThisExact <= BigDecimal.ZERO) MaterialTheme.colorScheme.primary else TraderTheme.financial.warning
                                    ),
                                    modifier = Modifier.testTag("grn_qty_label")
                                )
                            }
                        }
                    }

                    if (pending != null || maxReceivableQtyExact > BigDecimal.ZERO) {
                        SelectAllNumericOutlinedTextField(
                            value = receivingQtyText,
                            enabled = ready && pending == null && !isSubmittingGrn,
                            onValueChange = {
                                editableQty = WesternFormatters.sanitizeWesternDigits(it)
                                grnInlineError = null
                            },
                            label = { Text(lang.tr("الكمية المستلمة الآن", "Quantity Received Now")) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            isError = !isQtyValid && receivingQtyText.isNotBlank(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("grn_qty_input")
                        )

                        OutlinedTextField(
                            value = batchNote,
                            enabled = ready && pending == null && !isSubmittingGrn,
                            onValueChange = { editableNote = it },
                            label = { Text(lang.tr("ملاحظة الاستلام المخزني", "Receipt Note")) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("grn_note_input")
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .testTag("grn_line_fully_received_banner")
                        ) {
                            val prevDisplay = previouslyReceivedExact.stripTrailingZeros().toPlainString()
                            val orderedDisplay = (selectedLine?.quantityExact ?: bill.expectedQuantityExact).stripTrailingZeros().toPlainString()
                            Text(
                                text = lang.tr(
                                    "لا توجد كمية متبقية للاستلام (المستلم $prevDisplay من $orderedDisplay).",
                                    "Nothing left to receive ($prevDisplay of $orderedDisplay received)."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                } else if (checkingProduct || (session != null && (attempt == null || attempt.loading))) {
                    Text(lang.tr("جارٍ التحقق من الاستلام…", "Checking receipt…"))
                } else if (lookupId != null) {
                    Text(lang.tr("تعذر التحقق من تتبع مخزون الصنف. أغلق السند وأعد المحاولة.",
                        "Cannot verify stock tracking. Close and reopen the receipt to retry."))
                } else if (session == null || ready) {
                    Text(
                        text = lang.tr(
                            "هذه الفاتورة لا تحتوي على صنف محدد قابل للتتبع المخزني.",
                            "This bill does not have a linked stock-tracked product."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val prod = expectedProduct
                    if (!isSubmittingGrn && canConfirm) {
                        if (session != null && attempt != null && onConfirmGrnExactWithResult != null) {
                            val productId = selectedLine?.productId ?: return@Button
                            session.submit(attempt) { complete ->
                                onConfirmGrnExactWithResult(submissionId, productId, checkNotNull(receivingQtyExact),
                                    batchNote, lineKey) { complete(it.isSuccess) }
                            }
                            return@Button
                        }
                        if (originalOnly || prod == null) return@Button
                        localBusy = true
                        grnInlineError = null
                        val lineIdToConfirm = selectedLine?.id?.takeIf { it.isNotBlank() } ?: bill.lines.firstOrNull()?.id
                        val finalQtyExact = receivingQtyExact ?: BigDecimal.valueOf(receivingQty.toLong())
                        if (onConfirmGrnExactWithResult != null) {
                            onConfirmGrnExactWithResult(submissionId, prod.id, finalQtyExact, batchNote, lineIdToConfirm) { result ->
                                localBusy = false
                                if (result.isSuccess) {
                                    closeReceipt()
                                } else {
                                    val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                        "فشل تأكيد الاستلام المخزني، يُرجى التحقق وإعادة المحاولة",
                                        "Goods receipt confirmation failed, please verify and retry"
                                    )
                                    val parts = rawErr.split(" | ", limit = 2)
                                    grnInlineError = if (lang == AppLanguage.AR) {
                                        parts.firstOrNull()?.trim() ?: rawErr
                                    } else {
                                        parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                    }
                                }
                            }
                        } else if (onConfirmGrnExactResult != null) {
                            val result = onConfirmGrnExactResult(submissionId, prod.id, finalQtyExact, batchNote, lineIdToConfirm)
                            localBusy = false
                            if (result.isSuccess) {
                                closeReceipt()
                            } else {
                                val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                    "فشل تأكيد الاستلام المخزني، يُرجى التحقق وإعادة المحاولة",
                                    "Goods receipt confirmation failed, please verify and retry"
                                )
                                val parts = rawErr.split(" | ", limit = 2)
                                grnInlineError = if (lang == AppLanguage.AR) {
                                    parts.firstOrNull()?.trim() ?: rawErr
                                } else {
                                    parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                }
                            }
                        } else if (onConfirmGrnWithResult != null) {
                            onConfirmGrnWithResult(submissionId, prod.id, receivingQty, batchNote, lineIdToConfirm) { result ->
                                localBusy = false
                                if (result.isSuccess) {
                                    closeReceipt()
                                } else {
                                    val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                        "فشل تأكيد الاستلام المخزني، يُرجى التحقق وإعادة المحاولة",
                                        "Goods receipt confirmation failed, please verify and retry"
                                    )
                                    val parts = rawErr.split(" | ", limit = 2)
                                    grnInlineError = if (lang == AppLanguage.AR) {
                                        parts.firstOrNull()?.trim() ?: rawErr
                                    } else {
                                        parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                    }
                                }
                            }
                        } else if (onConfirmGrnResult != null) {
                            val result = onConfirmGrnResult(submissionId, prod.id, receivingQty, batchNote, lineIdToConfirm)
                            localBusy = false
                            if (result.isSuccess) {
                                closeReceipt()
                            } else {
                                val rawErr = result.exceptionOrNull()?.message ?: lang.tr(
                                    "فشل تأكيد الاستلام المخزني، يُرجى التحقق وإعادة المحاولة",
                                    "Goods receipt confirmation failed, please verify and retry"
                                )
                                val parts = rawErr.split(" | ", limit = 2)
                                grnInlineError = if (lang == AppLanguage.AR) {
                                    parts.firstOrNull()?.trim() ?: rawErr
                                } else {
                                    parts.getOrNull(1)?.trim() ?: parts.firstOrNull()?.trim() ?: rawErr
                                }
                            }
                        }
                    }
                },
                enabled = !isSubmittingGrn && canConfirm && isQtyValid,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_grn_submit_button")
            ) {
                Text(
                    text = when {
                        isSubmittingGrn -> lang.tr("جارٍ الإرسال…", "Submitting…")
                        reviewLineId != null && pending == null -> lang.tr("مراجعة الاستلام", "Review receipt")
                        pending != null -> lang.tr("إعادة محاولة الاستلام السابق", "Retry original receipt")
                        else -> lang.tr("تأكيد الاستلام المخزني", "Confirm Goods Receipt")
                    },
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    if (!isSubmittingGrn) {
                        closeReceipt()
                    }
                },
                enabled = !isSubmittingGrn,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

@Composable
fun PhysicalGoodsReceiptDialog(
    bill: PurchaseBill,
    products: List<Product>,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onConfirmGrnResult: (operationId: String, productId: String, receivedQty: Int, batchNote: String) -> Result<StockMovement>,
    errorMessage: String? = null
) {
    PhysicalGoodsReceiptDialog(
        bill = bill,
        products = products,
        lang = lang,
        onDismiss = onDismiss,
        onConfirmGrnResult = { operationId, productId, receivedQty, batchNote, _ ->
            onConfirmGrnResult(operationId, productId, receivedQty, batchNote)
        },
        errorMessage = errorMessage
    )
}

@Composable
fun PhysicalGoodsReceiptDialog(
    bill: PurchaseBill,
    products: List<Product>,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onConfirmGrn: (productId: String, receivedQty: Int, batchNote: String) -> Boolean,
    errorMessage: String? = null
) {
    PhysicalGoodsReceiptDialog(
        bill = bill,
        products = products,
        lang = lang,
        onDismiss = onDismiss,
        onConfirmGrnResult = { _, productId, receivedQty, batchNote ->
            val ok = onConfirmGrn(productId, receivedQty, batchNote)
            if (ok) {
                Result.success(
                    StockMovement(
                        id = "sm_legacy",
                        productId = productId,
                        date = "today",
                        delta = receivedQty,
                        reasonAr = batchNote,
                        reasonEn = batchNote,
                        resultingStock = 0
                    )
                )
            } else {
                Result.failure(Exception(errorMessage ?: "Goods receipt failed"))
            }
        },
        errorMessage = errorMessage
    )
}

// Validate grouping before the shared formatter removes separators.
private val purchaseNumber = Regex(
    """[0-9٠-٩۰-۹]+(?:[.٫][0-9٠-٩۰-۹]+|,[0-9٠-٩۰-۹]{1,2})?|[.٫][0-9٠-٩۰-۹]+""" +
        """|[0-9٠-٩۰-۹]{1,3}(?:,[0-9٠-٩۰-۹]{3})+(?:[.][0-9٠-٩۰-۹]+)?""" +
        """|[0-9٠-٩۰-۹]{1,3}(?:٬[0-9٠-٩۰-۹]{3})+(?:٫[0-9٠-٩۰-۹]+)?""" +
        """|[0-9٠-٩۰-۹]{1,3}(?:[.][0-9٠-٩۰-۹]{3})+,[0-9٠-٩۰-۹]+"""
)

internal fun purchaseDecimal(input: String, scale: Int): BigDecimal? {
    val text = input.trim()
    if (!purchaseNumber.matches(text)) return null
    if (text.count { it == ',' } == 1 && '.' !in text && text.substringAfter(',').length == 3) return null
    return WesternFormatters.sanitizeWesternDigits(text).toBigDecimalOrNull()?.takeIf {
        it <= purchaseMoneyMax && it.stripTrailingZeros().scale() <= scale
    }
}

internal fun purchasePayment(input: String, minorUnits: Int): BigDecimal? =
    purchaseDecimal(input.ifBlank { "0" }, 2)?.takeIf {
        PaymentDecimalConsistency.fitsCashEntry(it, minorUnits)
    }

enum class PurchaseBillMode {
    STRUCTURED,
    FINANCIAL_ONLY
}

val PurchaseLineListSaver: Saver<SnapshotStateList<PurchaseLineItem>, Any> = listSaver(
    save = { stateList ->
        stateList.map { line ->
            listOf(
                line.productId,
                line.productNameAr,
                line.productNameEn,
                line.quantity,
                requireNotNull(line.unitCostExact).toPlainString(),
                line.receivedQuantity,
                line.id
            )
        }
    },
    restore = { rawList ->
        val restored = mutableStateListOf<PurchaseLineItem>()
        @Suppress("UNCHECKED_CAST")
        (rawList as List<List<Any>>).forEach { items ->
            restored.add(
                PurchaseLineItem(
                    productId = items[0] as String,
                    productNameAr = items[1] as String,
                    productNameEn = items[2] as String,
                    quantity = (items[3] as Number).toInt(),
                    unitCostExact = items[4].toString().toBigDecimal(),
                    receivedQuantity = (items[5] as Number).toInt(),
                    id = items[6] as String
                )
            )
        }
        restored
    }
)

@Composable
fun ReceivePurchaseBillDialog(
    state: TraderUiState,
    onDismiss: () -> Unit,
    onConfirmBill: ((supplierId: String, itemsSummary: String, totalIls: Double, paidNowIls: Double, expectedProductId: String?, expectedQuantity: Int) -> Boolean)? = null,
    onConfirmStructuredBill: ((supplierId: String, lines: List<PurchaseLineItem>, paidNowIls: Double, note: String) -> Result<PurchaseBill>)? = null,
    onConfirmBillWithResult: ((supplierId: String, itemsSummary: String, totalIls: Double, paidNowIls: Double, expectedProductId: String?, expectedQuantity: Int, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    onConfirmStructuredBillWithResult: ((supplierId: String, lines: List<PurchaseLineItem>, paidNowIls: BigDecimal, note: String, onComplete: (Result<PurchaseBill>) -> Unit) -> Unit)? = null,
    onSearchSuppliers: ((String) -> Unit)? = null,
    onSearchProducts: ((String) -> Unit)? = null
) {
    if (!state.currentSession.canRecordPurchase()) return
    val lang = state.language
    val suppliers = state.suppliers

    val supportsFinancialOnly = state.currentSession.isDemoSession
    var billMode by rememberSaveable { mutableStateOf(PurchaseBillMode.STRUCTURED) }
    var selectedSupplierId by rememberSaveable {
        mutableStateOf(state.purchaseFormSupplierId ?: suppliers.firstOrNull()?.id ?: state.supplierSearchResults?.firstOrNull()?.id ?: "")
    }
    var purchaseDesc by rememberSaveable { mutableStateOf("") }
    var freeformTotal by rememberSaveable { mutableStateOf("") }
    var purchasePaid by rememberSaveable { mutableStateOf("0") }
    var linkedProductId by rememberSaveable { mutableStateOf<String?>(null) }
    var linkedQuantityText by rememberSaveable { mutableStateOf("") }
    var unitCostText by rememberSaveable { mutableStateOf("") }
    var localSubmitting by remember { mutableStateOf(false) }
    val isSubmitting = localSubmitting || state.submittingPurchaseFormId != null
    var inlineError by rememberSaveable { mutableStateOf<String?>(null) }

    val isServerSearchEnabled = onSearchProducts != null && !state.currentSession.isDemoSession
    val trackedProducts = remember(state.products) { state.products.filter { it.isStockTracked } }
    var productSearchQuery by rememberSaveable { mutableStateOf("") }
    val filteredTrackedProducts = remember(trackedProducts, state.productSearchResults, state.productSearchQuery, productSearchQuery, isServerSearchEnabled) {
        val source = if (isServerSearchEnabled && productSearchQuery.isNotBlank() &&
            state.productSearchQuery.trim().equals(productSearchQuery.trim(), ignoreCase = true) &&
            state.productSearchResults != null
        ) {
            state.productSearchResults!!.filter { it.isStockTracked }
        } else {
            trackedProducts
        }
        ProductSearch.search(
            products = source,
            query = productSearchQuery,
            category = ProductCategory.ALL,
            limit = 30,
            stockTrackedOnly = true
        )
    }

    val structuredLines = rememberSaveable(saver = PurchaseLineListSaver) { mutableStateListOf<PurchaseLineItem>() }

    val minorUnits = state.businessInfo.defaultCurrencyMinorUnits
    val currencyLabel = state.businessInfo.defaultCurrency.let { if (it == "ILS") "₪" else it }
    val derivedTotal = structuredLines.structuredTotal(minorUnits)
    val totalVal = if (billMode == PurchaseBillMode.STRUCTURED) derivedTotal ?: BigDecimal.ZERO
        else purchaseDecimal(freeformTotal, minOf(2, minorUnits)) ?: BigDecimal.ZERO
    val numberHint = lang.tr("اكتب 1000 للألف أو 1.25 للكسر", "Use 1000 for one thousand or 1.25 for a decimal")
    val payment = purchasePayment(purchasePaid, minorUnits)
    val paidVal = payment ?: BigDecimal.ZERO
    val isPaidValid = payment != null && paidVal <= totalVal

    val effectiveDesc = if (billMode == PurchaseBillMode.STRUCTURED) {
        purchaseDesc.ifBlank {
            structuredLines.joinToString(" • ") { "${it.quantity}x ${it.name(lang)}" }
        }
    } else {
        purchaseDesc.trim()
    }

    val selectedSupplier = suppliers.firstOrNull { it.id == selectedSupplierId }
        ?: state.supplierSearchResults?.firstOrNull { it.id == selectedSupplierId }
    val isFormValid = selectedSupplier != null && selectedSupplier.id.isNotBlank() && (if (billMode == PurchaseBillMode.STRUCTURED) {
        structuredLines.isNotEmpty() && totalVal > BigDecimal.ZERO && isPaidValid && effectiveDesc.isNotBlank()
    } else {
        supportsFinancialOnly && effectiveDesc.isNotBlank() && totalVal > BigDecimal.ZERO && isPaidValid
    })

    val payableAdded = totalVal.subtract(paidVal)
    val payableText = "\u2066${payableAdded.setScale(minorUnits).toPlainString()} $currencyLabel\u2069"
    val paidText = "\u2066${paidVal.setScale(2).toPlainString()} $currencyLabel\u2069"

    AlertDialog(
        onDismissRequest = {
            if (!isSubmitting) onDismiss()
        },
        shape = RoundedCornerShape(12.dp),
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = lang.tr("فاتورة مشتريات وتوريد", "Purchase & Inward Bill"),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )

                if (inlineError != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) { }
                            .testTag("purchase_bill_inline_error")
                    ) {
                        Text(
                            text = inlineError!!,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                // Bill Mode Selector
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = billMode == PurchaseBillMode.STRUCTURED,
                        enabled = !isSubmitting,
                        onClick = {
                            billMode = PurchaseBillMode.STRUCTURED
                            inlineError = null
                        },
                        label = { Text(lang.tr("فاتورة أصناف مخزنية", "Itemized Stock Bill"), style = MaterialTheme.typography.labelSmall) },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("purchase_bill_mode_structured")
                    )
                    FilterChip(
                        selected = billMode == PurchaseBillMode.FINANCIAL_ONLY,
                        enabled = supportsFinancialOnly && !isSubmitting,
                        onClick = {
                            billMode = PurchaseBillMode.FINANCIAL_ONLY
                            inlineError = null
                        },
                        label = { Text(lang.tr("قيد مالي فقط", "Financial-Only Bill"), style = MaterialTheme.typography.labelSmall) },
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("purchase_bill_mode_financial")
                    )
                }

                if (!supportsFinancialOnly) {
                    Text(
                        lang.tr(
                            "القيد المالي فقط غير متاح. اختر فاتورة أصناف مخزنية وأضف الأصناف.",
                            "Financial-only bills are unavailable. Select Itemized Stock Bill and add products."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Supplier Picker with Search
                var supplierPickerSearch by rememberSaveable { mutableStateOf("") }
                val displayedSuppliers = remember(suppliers, state.supplierSearchResults, state.supplierSearchQuery, supplierPickerSearch) {
                    if (supplierPickerSearch.isNotBlank()) {
                        if (onSearchSuppliers != null) {
                            if (state.supplierSearchQuery.trim().equals(supplierPickerSearch.trim(), ignoreCase = true)) {
                                state.supplierSearchResults ?: emptyList()
                            } else {
                                emptyList()
                            }
                        } else {
                            val q = supplierPickerSearch.trim().lowercase()
                            suppliers.filter {
                                it.name(lang).lowercase().contains(q) ||
                                    it.company(lang).lowercase().contains(q) ||
                                    (it.code ?: "").lowercase().contains(q) ||
                                    (it.phone ?: "").contains(q)
                            }
                        }
                    } else suppliers
                }

                val finalChips = if (selectedSupplier != null && displayedSuppliers.none { it.id == selectedSupplier.id }) {
                    listOf(selectedSupplier) + displayedSuppliers
                } else displayedSuppliers

                if (onSearchSuppliers != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = lang.tr("المورد:", "Supplier:"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = supplierPickerSearch,
                            enabled = !isSubmitting,
                            onValueChange = {
                                supplierPickerSearch = it
                                onSearchSuppliers.invoke(it)
                            },
                            placeholder = { Text(lang.tr("بحث في الموردين بالاسم أو الهاتف...", "Search suppliers by name or phone..."), style = MaterialTheme.typography.labelSmall) },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp),
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("purchase_supplier_search_input")
                        )

                        val isDebouncingOrSearching = state.isSearchingSuppliers || (supplierPickerSearch.isNotBlank() && !state.supplierSearchQuery.trim().equals(supplierPickerSearch.trim(), ignoreCase = true))
                        if (isDebouncingOrSearching) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(lang.tr("جاري البحث في الموردين...", "Searching suppliers..."), style = MaterialTheme.typography.labelSmall)
                            }
                        } else if (state.supplierSearchError != null && supplierPickerSearch.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = state.supplierSearchError ?: "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { onSearchSuppliers.invoke(supplierPickerSearch) },
                                    enabled = !isSubmitting,
                                    modifier = Modifier.heightIn(min = 28.dp)
                                ) {
                                    Text(lang.tr("إعادة المحاولة", "Retry"), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        } else if (supplierPickerSearch.isNotBlank() && displayedSuppliers.isEmpty()) {
                            Text(
                                text = lang.tr("لا توجد نتائج بحث للموردين", "No matching suppliers found"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        } else if (suppliers.isEmpty() && displayedSuppliers.isEmpty()) {
                            Text(
                                text = lang.tr("دليل الموردين فارغ، استخدم البحث أعلاه لاختيار مورد", "Supplier directory is empty, use search above to select a supplier"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }

                        if (finalChips.isNotEmpty()) {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(finalChips, key = { it.id }) { s ->
                                    FilterChip(
                                        selected = s.id == selectedSupplierId,
                                        enabled = !isSubmitting,
                                        onClick = { selectedSupplierId = s.id },
                                        label = { Text(s.name(lang), style = MaterialTheme.typography.labelSmall) },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier.testTag("purchase_supplier_chip_${s.id}")
                                    )
                                }
                                if (state.suppliersHasMore && supplierPickerSearch.isBlank()) {
                                    item {
                                        Text(
                                            text = lang.tr("+ المزيد في الخادم", "+ More on server"),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (finalChips.isEmpty()) {
                        Text(
                            text = lang.tr("لا يوجد موردين متاحين حالياً", "No suppliers available currently"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr("المورد:", "Supplier:"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LazyRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(finalChips, key = { it.id }) { s ->
                                    FilterChip(
                                        selected = s.id == selectedSupplierId,
                                        enabled = !isSubmitting,
                                        onClick = { selectedSupplierId = s.id },
                                        label = { Text(s.name(lang), style = MaterialTheme.typography.labelSmall) },
                                        shape = RoundedCornerShape(8.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier.testTag("purchase_supplier_chip_${s.id}")
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = purchaseDesc,
                    onValueChange = {
                        purchaseDesc = it
                        inlineError = null
                    },
                    enabled = !isSubmitting,
                    placeholder = {
                        Text(
                            if (billMode == PurchaseBillMode.STRUCTURED) {
                                lang.tr("بيان الفاتورة (اختياري)", "Bill Summary (Optional)")
                            } else {
                                lang.tr("بيان الفاتورة / الأصناف *", "Bill Summary / Items *")
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("purchase_bill_summary_input")
                )

                if (billMode == PurchaseBillMode.STRUCTURED && trackedProducts.isNotEmpty()) {
                    // Primary search input placed strictly ABOVE candidate results
                    OutlinedTextField(
                        value = productSearchQuery,
                        onValueChange = {
                            productSearchQuery = it
                            onSearchProducts?.invoke(it)
                        },
                        enabled = !isSubmitting,
                        placeholder = {
                            Text(
                                lang.tr("ابحث بالاسم أو الباركود...", "Search item by name or barcode..."),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = {
                            if (isServerSearchEnabled && state.isSearchingProducts) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp).testTag("purchase_product_search_progress"),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else if (productSearchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        productSearchQuery = ""
                                        if (isServerSearchEnabled) {
                                            onSearchProducts?.invoke("")
                                        }
                                    },
                                    enabled = !isSubmitting,
                                    modifier = Modifier.size(48.dp).testTag("clear_purchase_product_search")
                                ) {
                                    Icon(Icons.Default.Clear, contentDescription = lang.tr("مسح", "Clear"), modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("purchase_product_search_input")
                    )

                    val isDebouncingOrSearching = isServerSearchEnabled && productSearchQuery.isNotBlank() && (
                        state.isSearchingProducts || (state.productSearchQuery.isNotBlank() && !state.productSearchQuery.trim().equals(productSearchQuery.trim(), ignoreCase = true))
                    )

                    // Candidates or zero-result feedback strictly below search input
                    if (isDebouncingOrSearching) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(20.dp)
                                    .testTag("purchase_product_search_progress"),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = lang.tr("جاري البحث في الأصناف...", "Searching products..."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (productSearchQuery.isNotBlank() && state.productSearchError != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .testTag("purchase_product_search_error_row"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr(
                                    "فشل البحث: ${state.productSearchError}",
                                    "Search failed: ${state.productSearchError}"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { onSearchProducts?.invoke(productSearchQuery) },
                                enabled = !isSubmitting,
                                modifier = Modifier.testTag("purchase_product_search_retry_button")
                            ) {
                                Text(lang.tr("إعادة المحاولة", "Retry"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    } else if (filteredTrackedProducts.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr(
                                    "لا توجد أصناف مخزنية مطابقة لـ «$productSearchQuery»",
                                    "No inventory items matching «$productSearchQuery»"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(
                                onClick = { productSearchQuery = "" },
                                enabled = !isSubmitting,
                                modifier = Modifier.testTag("clear_purchase_search_no_results")
                            ) {
                                Text(lang.tr("مسح البحث", "Clear"))
                            }
                        }
                    } else {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredTrackedProducts, key = { it.id }) { p ->
                                FilterChip(
                                    selected = linkedProductId == p.id,
                                    enabled = !isSubmitting,
                                    onClick = {
                                        linkedProductId = p.id
                                        if (purchaseDesc.isBlank()) {
                                            purchaseDesc = "توريد ${p.name(lang)}"
                                        }
                                        if (unitCostText.isBlank()) {
                                            unitCostText = p.costExact?.stripTrailingZeros()?.toPlainString().orEmpty()
                                        }
                                        if (linkedQuantityText.isBlank()) {
                                            linkedQuantityText = "1"
                                        }
                                    },
                                    label = { Text("${p.name(lang)} (${p.unit(lang)})", style = MaterialTheme.typography.labelSmall) },
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.testTag("chip_product_${p.id}")
                                )
                            }
                        }
                    }

                    if (linkedProductId != null) {
                        val candidateQty = purchaseDecimal(linkedQuantityText, 0)?.stripTrailingZeros()
                            ?.toPlainString()?.toIntOrNull() ?: 0
                        val invalidQty = linkedQuantityText.isNotBlank() && candidateQty <= 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SelectAllNumericOutlinedTextField(
                                value = linkedQuantityText,
                                isError = invalidQty,
                                supportingText = if (invalidQty) {
                                    { Text(lang.tr("أدخل عددًا صحيحًا موجبًا مثل 1000", "Enter a positive whole number like 1000")) }
                                } else null,
                                onValueChange = {
                                    linkedQuantityText = it
                                    inlineError = null
                                },
                                enabled = !isSubmitting,
                                label = { Text(lang.tr("الكمية", "Quantity")) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("purchase_bill_linked_qty_input")
                            )
                            SelectAllNumericOutlinedTextField(
                                value = unitCostText,
                                isError = unitCostText.isNotBlank() && purchaseDecimal(unitCostText, 6) == null,
                                supportingText = if (unitCostText.isNotBlank() && purchaseDecimal(unitCostText, 6) == null) {
                                    { Text(numberHint) }
                                } else null,
                                onValueChange = {
                                    unitCostText = it
                                    inlineError = null
                                },
                                enabled = !isSubmitting,
                                label = { Text(lang.tr("تكلفة الوحدة ($currencyLabel)", "Unit Cost ($currencyLabel)")) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("purchase_bill_unit_cost_input")
                            )
                        }

                        val candidateProd = trackedProducts.firstOrNull { it.id == linkedProductId }
                        val candidateCost = purchaseDecimal(unitCostText, 6)
                        val isCostEntered = candidateCost != null
                        val canAddCandidate = candidateProd != null && candidateQty > 0 && isCostEntered

                        OutlinedButton(
                            onClick = {
                                val p = candidateProd ?: return@OutlinedButton
                                val q = candidateQty
                                val c = candidateCost ?: return@OutlinedButton
                                if (q > 0) {
                                    // Preserve exact priced lines with unique line identity
                                    structuredLines.add(
                                        PurchaseLineItem(
                                            productId = p.id,
                                            productNameAr = p.nameAr,
                                            productNameEn = p.nameEn,
                                            quantity = q,
                                            unitCostExact = c,
                                            receivedQuantity = 0,
                                            id = UUID.randomUUID().toString()
                                        )
                                    )
                                    if (purchaseDesc.isBlank()) {
                                        purchaseDesc = structuredLines.joinToString(" • ") { "${it.quantity}x ${it.name(lang)}" }
                                    }
                                    linkedProductId = null
                                    linkedQuantityText = ""
                                    unitCostText = ""
                                    inlineError = null
                                }
                            },
                            enabled = !isSubmitting && canAddCandidate,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("add_purchase_bill_line_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(lang.tr("إضافة هذا الصنف للفاتورة", "Add This Item to Bill"))
                        }
                    }

                    if (structuredLines.isNotEmpty()) {
                        Card(
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("structured_purchase_lines_container")
                        ) {
                            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = lang.tr("الأصناف المسجلة في الفاتورة (${structuredLines.size}):", "Recorded Bill Items (${structuredLines.size}):"),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                )
                                structuredLines.forEachIndexed { idx, line ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth().testTag("structured_purchase_line_${line.id}"),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                line.name(lang),
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
                                            )
                                            Text(
                                                "${line.quantity} × ${(line.unitCostExact?.toPlainString() ?: "—")} = ${(line.totalAt(minorUnits)?.toPlainString() ?: "—")}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                structuredLines.removeAt(idx)
                                            },
                                            enabled = !isSubmitting,
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("btn_remove_line_${line.productId}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = lang.tr("إزالة الصنف", "Remove item"),
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Authoritative Total Field
                SelectAllNumericOutlinedTextField(
                    value = if (billMode == PurchaseBillMode.STRUCTURED) {
                        if (structuredLines.isNotEmpty()) derivedTotal?.toPlainString() ?: "—" else ""
                    } else {
                        freeformTotal
                    },
                    onValueChange = {
                        if (billMode == PurchaseBillMode.FINANCIAL_ONLY) {
                            freeformTotal = it
                            inlineError = null
                        }
                    },
                    readOnly = (billMode == PurchaseBillMode.STRUCTURED),
                    enabled = !isSubmitting,
                    label = {
                        Text(
                            if (billMode == PurchaseBillMode.STRUCTURED) {
                                lang.tr("إجمالي الفاتورة ($currencyLabel) [محسوب تلقائياً من الأصناف]", "Bill Total ($currencyLabel) [Calculated from Lines]")
                            } else {
                                lang.tr("إجمالي الفاتورة ($currencyLabel) *", "Bill Total ($currencyLabel) *")
                            }
                        )
                    },
                    supportingText = if (billMode == PurchaseBillMode.STRUCTURED) {
                        {
                            Text(
                                if (derivedTotal == null) lang.tr("راجع كميات الأصناف وتكاليفها", "Check line quantities and costs")
                                else lang.tr(
                                    "القيمة محسوبة ومطابقة لبنود الأصناف لمنع أي تباين مالي",
                                    "Authoritative total derived strictly from line items"
                                ),
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    } else if (freeformTotal.isNotBlank() && purchaseDecimal(freeformTotal, minOf(2, minorUnits)) == null) {
                        { Text(numberHint) }
                    } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        textDirection = TextDirection.Ltr
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("purchase_bill_total_input")
                )

                SelectAllNumericOutlinedTextField(
                    value = purchasePaid,
                    isError = !isPaidValid,
                    supportingText = if (isPaidValid) null else ({
                        Text(if (payment == null && ',' in purchasePaid) numberHint else if (payment == null) lang.tr(
                            "أدخل مبلغاً غير سالب بدقة العملة المسموحة",
                            "Enter a non-negative amount with up to ${minOf(2, minorUnits)} decimal places"
                        ) else lang.tr("المدفوع يتجاوز إجمالي الفاتورة", "Payment exceeds bill total"))
                    }),
                    onValueChange = {
                        purchasePaid = it
                        inlineError = null
                    },
                    enabled = !isSubmitting,
                    label = { Text(lang.tr("المدفوع نقداً الآن من الصندوق ($currencyLabel)", "Paid Cash Now ($currencyLabel)")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        textDirection = TextDirection.Ltr
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("purchase_bill_paid_input")
                )

                if (totalVal > BigDecimal.ZERO && isPaidValid) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lang.tr(
                                "ذمة المورد: $payableText • مدفوع: $paidText",
                                "Payable: $payableText • Paid: $paidText"
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (payableAdded > BigDecimal.ZERO) TraderTheme.financial.debit else TraderTheme.financial.income,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }

                // Prototype demo boundary notice
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = lang.tr(
                            "يُسجّل استلام البضاعة وتأكيد الكميات بشكل منفصل.",
                            "Goods receipt and quantity confirmation are recorded separately."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!isSubmitting && isFormValid && selectedSupplier != null) {
                        // The structured callback acquires its ViewModel lock synchronously.
                        localSubmitting = billMode != PurchaseBillMode.STRUCTURED || onConfirmStructuredBillWithResult == null
                        inlineError = null

                        if (billMode == PurchaseBillMode.STRUCTURED) {
                            if (structuredLines.isEmpty()) {
                                localSubmitting = false
                                inlineError = lang.tr("يُرجى إضافة صنف واحد على الأقل", "Please add at least one line item")
                                return@Button
                            }
                            if (onConfirmStructuredBillWithResult != null) {
                                onConfirmStructuredBillWithResult(selectedSupplier.id, structuredLines.toList(), paidVal, effectiveDesc) { res ->
                                    if (res.isSuccess) {
                                        onDismiss()
                                    } else {
                                        inlineError = res.exceptionOrNull()?.message ?: lang.tr("فشل قيد الفاتورة", "Failed to record bill")
                                    }
                                }
                            } else if (onConfirmStructuredBill != null) {
                                val res = onConfirmStructuredBill(selectedSupplier.id, structuredLines.toList(), paidVal.toDouble(), effectiveDesc)
                                localSubmitting = false
                                if (res.isSuccess) {
                                    onDismiss()
                                } else {
                                    inlineError = res.exceptionOrNull()?.message ?: lang.tr("فشل قيد الفاتورة", "Failed to record bill")
                                }
                            } else {
                                localSubmitting = false
                                inlineError = "Structured bill handler not provided"
                            }
                        } else {
                            if (onConfirmBillWithResult != null) {
                                onConfirmBillWithResult(
                                    selectedSupplier.id,
                                    effectiveDesc,
                                    totalVal.toDouble(),
                                    paidVal.toDouble(),
                                    null,
                                    0
                                ) { success ->
                                    localSubmitting = false
                                    if (success) {
                                        onDismiss()
                                    } else {
                                        inlineError = state.supplierActionMessage(lang).ifBlank {
                                            lang.tr("فشل قيد الفاتورة، يُرجى المحاولة مرة أخرى", "Failed to record bill, please retry")
                                        }
                                    }
                                }
                            } else if (onConfirmBill != null) {
                                val success = onConfirmBill(
                                    selectedSupplier.id,
                                    effectiveDesc,
                                    totalVal.toDouble(),
                                    paidVal.toDouble(),
                                    null,
                                    0
                                )
                                localSubmitting = false
                                if (success) {
                                    onDismiss()
                                } else {
                                    inlineError = state.supplierActionMessage(lang).ifBlank {
                                        lang.tr("فشل قيد الفاتورة، يُرجى المحاولة مرة أخرى", "Failed to record bill, please retry")
                                    }
                                }
                            } else {
                                localSubmitting = false
                                inlineError = "Financial bill handler not provided"
                            }
                        }
                    }
                },
                enabled = !isSubmitting && isFormValid,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_purchase_bill_button")
            ) {
                Text(
                    text = lang.tr("قيد الفاتورة", "Record Bill"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!isSubmitting) onDismiss() },
                enabled = !isSubmitting,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

@Composable
fun SupplierEditorDialog(
    initialSupplier: Supplier?,
    companyEditable: Boolean = true,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onSave: (name: String, company: String, phone: String) -> Unit,
    onSaveWithResult: ((name: String, company: String, phone: String, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    initialDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    isRecovering: Boolean = false
) {
    var name by rememberSaveable(initialSupplier?.id) {
        mutableStateOf(initialSupplier?.nameAr ?: initialDraft?.properties?.get("name_ar").toNullableString() ?: "")
    }
    var company by rememberSaveable(initialSupplier?.id) {
        mutableStateOf(initialSupplier?.companyAr ?: initialDraft?.properties?.get("company_name").toNullableString() ?: "")
    }
    var phone by rememberSaveable(initialSupplier?.id) {
        mutableStateOf(initialSupplier?.phone ?: initialDraft?.properties?.get("phone").toNullableString() ?: "")
    }
    var isSubmitting by rememberSaveable(initialSupplier?.id) { mutableStateOf(false) }
    val isValid = name.isNotBlank() || isRecovering

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = if (initialSupplier == null) lang.tr("إضافة مورد جديد", "Add Supplier") else lang.tr("تعديل بيانات المورد", "Edit Supplier"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isRecovering) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lang.tr("جاري استعادة العملية السابقة والتحقق من حالتها...", "Recovering in-flight operation from local store..."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    enabled = !isRecovering && !isSubmitting,
                    label = { Text(lang.tr("اسم المورد *", "Supplier Name *")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supplier_name_input")
                )
                OutlinedTextField(
                    enabled = companyEditable && !isRecovering && !isSubmitting,
                    supportingText = { if (!companyEditable) Text(lang.tr("غير متاح (لا يُحفظ على الخادم)", "Unavailable (not saved on server)")) },
                    value = company,
                    onValueChange = { company = it },
                    label = { Text(lang.tr("اسم الشركة / التجارة", "Company / Business Name")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supplier_company_input")
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = WesternFormatters.sanitizeWesternDigits(it) },
                    enabled = !isRecovering && !isSubmitting,
                    label = { Text(lang.tr("رقم الهاتف", "Phone Number")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supplier_phone_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!isSubmitting && isValid) {
                        val trimmedName = name.trim()
                        val trimmedCompany = if (companyEditable) company.trim() else ""
                        val trimmedPhone = phone.trim()
                        if (onSaveWithResult != null) {
                            isSubmitting = true
                            onSaveWithResult(trimmedName, trimmedCompany, trimmedPhone) { success ->
                                isSubmitting = false
                                if (success) {
                                    onDismiss()
                                }
                            }
                        } else {
                            onSave(trimmedName, trimmedCompany, trimmedPhone)
                        }
                    }
                },
                enabled = !isSubmitting && isValid,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("save_supplier_button")
            ) {
                Text(lang.tr("حفظ المورد", "Save Supplier"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!isSubmitting) onDismiss() },
                enabled = !isSubmitting,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

@Composable
fun PurchaseReturnPreviewDialog(
    supplier: Supplier,
    lang: AppLanguage,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = lang.tr("سند مردودات مشتريات", "Purchase Return Note"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = lang.tr(
                        "مردودات المشتريات تخصم من ذمة المورد (${supplier.name(lang)}) وتعيد البضاعة من المخزون إلى المورد.",
                        "Purchase returns credit supplier balance (${supplier.name(lang)}) and remove inventory."
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = lang.tr(
                            "مردود المشتريات مرتبط بالفاتورة الأصلية ورقم التشغيلة المعتمد.",
                            "Purchase return is linked to original bill and verified batch number."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إغلاق", "Close"))
            }
        }
    )
}

@Composable
fun PurchaseBillRow(
    bill: PurchaseBill,
    lang: AppLanguage,
    onOpenBill: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("purchase_bill_${bill.billNumber}")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = StitchBidiUtils.formatBillCode(bill.billNumber),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                    val hasExpectedSku = bill.effectiveLines.isNotEmpty()
                    val pending = bill.effectiveLines.joinToString(" • ") {
                        "${it.pendingQuantityExact.stripTrailingZeros().toPlainString()} ${it.documentUnitName.orEmpty()}".trim()
                    }

                    StitchBadge(
                        text = when {
                            !bill.isPosted -> lang.billStatus(bill.status)
                            bill.isReceived -> lang.tr("تم استلام البضاعة (GRN)", "Goods Received (GRN)")
                            bill.isPartiallyReceived -> lang.tr(
                                "استلام جزئي (المتبقي $pending)",
                                "Partial GRN ($pending pending)"
                            )
                            bill.summaryOnly -> lang.tr("افتح الفاتورة لتفاصيل الاستلام", "Open bill for receipt details")
                            hasExpectedSku -> lang.tr(
                                "بانتظار استلام ($pending)",
                                "Pending GRN ($pending)"
                            )
                            else -> lang.tr("قيد مالي فقط", "Financial only")
                        },
                        tone = when {
                            !bill.isPosted -> StitchBadgeTone.NEUTRAL
                            bill.isReceived -> StitchBadgeTone.SUCCESS
                            bill.isPartiallyReceived -> StitchBadgeTone.WARNING
                            hasExpectedSku -> StitchBadgeTone.WARNING
                            else -> StitchBadgeTone.NEUTRAL
                        },
                        shape = RoundedCornerShape(6.dp)
                    )
                }

                Text(
                    text = bill.date,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = bill.itemsSummary,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!bill.isPosted) return@Column
            if (bill.lines.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    bill.lines.forEach { line ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "• ${line.name(lang)} (×${line.quantityExact.stripTrailingZeros().toPlainString()})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${(line.unitCostExact?.toPlainString() ?: "—")}/${line.documentUnitName ?: lang.tr("وحدة", "unit")}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${lang.tr("القيمة:", "Total:")} ${StitchBidiUtils.formatHumanMoney2dp(bill.totalExact, bill.currency, lang)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${lang.tr("دُفع نقداً:", "Paid Cash:")} ${StitchBidiUtils.formatHumanMoney2dp(bill.paidExact, bill.currency, lang)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (bill.paidExact > BigDecimal.ZERO) TraderTheme.financial.income else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${lang.tr("ذمة للمورد:", "Payable:")} ${StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang)}",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (bill.remainingPayableExact > BigDecimal.ZERO) TraderTheme.financial.debit else TraderTheme.financial.income
                )
            }

            OutlinedButton(
                onClick = onOpenBill,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("open_bill_${bill.id}")
            ) {
                Text(lang.tr("عرض تفاصيل الفاتورة", "View bill details"))
            }
        }
    }
}

@Composable
fun SupplierPaymentRow(
    payment: SupplierPayment,
    lang: AppLanguage
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("supplier_payment_${payment.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Payments,
                            contentDescription = null,
                            tint = TraderTheme.financial.income,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = payment.id,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = payment.note.ifBlank { lang.tr("سداد نقدي للمورد", "Cash Payment to Supplier") },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = StitchBidiUtils.formatHumanMoney2dp(payment.amountExact, payment.currency, lang),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = TraderTheme.financial.income
                )
                Text(
                    text = payment.date,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun PurchaseRecoveryDialog(
    state: TraderUiState,
    check: () -> Unit,
    acknowledge: () -> Unit,
    dismiss: () -> Unit
) {
    val lang = state.language
    if (!state.currentSession.canRecordPurchase()) {
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(lang.tr("الشراء السابق", "Previous purchase")) },
            text = {
                Text(lang.tr(
                    "حُفظ طلب الشراء على هذا الجهاز. اطلب من المسؤول استعادة صلاحيات الشراء وعرض التكلفة قبل المتابعة. لا تُدخل الشراء مرة أخرى.",
                    "The purchase request is saved on this device. Ask an administrator to restore purchase and cost access before continuing. Do not enter it again."
                ))
            },
            confirmButton = { TextButton(onClick = dismiss) { Text(lang.tr("إغلاق", "Close")) } }
        )
        return
    }
    val bill = state.recoveredPurchase
    val review = state.purchaseReview
    AlertDialog(
        onDismissRequest = { if (!state.checkingPurchase) dismiss() },
        title = { Text(lang.tr("الشراء السابق", "Previous purchase")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (review != null) {
                    if (review.requiresReentry) {
                        Text(lang.tr("لم يُرسل هذا الشراء. لم تُحفظ بيانات المورد والدفع. سنحتفظ بالبنود مشفّرة عند بدء إدخال جديد.",
                            "This purchase was never sent. Supplier and payment details weren’t saved. Starting over keeps the saved lines encrypted."))
                    } else {
                        Text(lang.tr("أعد إرسال نفس الطلب فقط إذا كانت التفاصيل صحيحة.", "Retry this same purchase only if these terms are correct."))
                    }
                    Text(lang.tr("الشركة", "Company") + " · " + review.company)
                    review.supplier?.let { supplier ->
                        Text(lang.tr("المورد", "Supplier") + " · " + supplier)
                        state.suppliers.find { it.id == supplier }?.let { Text(lang.tr(it.nameAr, it.nameEn)) }
                    }
                    Text(lang.tr("الصنف · الكمية × تكلفة الوحدة", "Product · quantity × unit cost"))
                    val products = state.products.associateBy { it.id }
                    review.lines.forEach { line ->
                        products[line.product]?.let { Text(lang.tr(it.nameAr, it.nameEn)) }
                        Text("\u2066${line.product} · ${line.quantity} × ${line.unitCost}\u2069")
                    }
                    review.paid?.let { Text(lang.tr("المدفوع", "Paid now") + " · " + it) }
                    review.account?.let { Text(lang.tr("الحساب", "Account") + " · " + it) }
                }
                Text(when {
                    bill != null -> lang.tr("تم تسجيل الفاتورة رقم ${bill.billNumber}", "Bill ${bill.billNumber} was recorded.")
                    state.checkingPurchase -> lang.tr("جارٍ التحقق…", "Checking…")
                    state.purchaseCheckFailed -> lang.tr("تعذّر تأكيد التفاصيل. حاول لاحقًا.", "Couldn’t confirm details. Try later.")
                    review != null -> ""
                    else -> lang.tr("تحقق من الفاتورة السابقة قبل بدء شراء جديد.", "Check the previous bill before starting another purchase.")
                })
            }
        },
        confirmButton = {
            TextButton(onClick = if (bill == null) check else acknowledge, enabled = !state.checkingPurchase) {
                Text(when {
                    review?.requiresReentry == true -> lang.tr("بدء إدخال جديد", "Start over")
                    review != null -> lang.tr("تأكيد وإعادة المحاولة", "Confirm and retry")
                    bill == null -> lang.tr("تحقق", "Check")
                    else -> lang.tr("فهمت", "Understood")
                })
            }
        },
        dismissButton = { TextButton(enabled = !state.checkingPurchase, onClick = dismiss) { Text(lang.tr("لاحقًا", "Later")) } }
    )
}

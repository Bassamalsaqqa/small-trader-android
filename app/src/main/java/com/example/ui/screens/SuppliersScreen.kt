package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.SupplierPayment
import com.example.model.PaymentAllocationInput
import com.example.model.TraderScreen
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.ui.navigation.canVerifyPayment
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import kotlin.math.abs

@Composable
fun SuppliersScreen(
    state: TraderUiState,
    onSupplierClick: (Supplier) -> Unit,
    onOpenReceivePurchaseDialog: () -> Unit,
    onDismissFeedback: (() -> Unit)? = null,
    onSaveSupplier: ((supplierId: String?, name: String, company: String, phone: String) -> Unit)? = null,
    onSaveSupplierWithResult: ((supplierId: String?, name: String, company: String, phone: String, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    onSearchSuppliers: ((String) -> Unit)? = null,
    launchCreate: Boolean = false,
    onLaunchConsumed: () -> Unit = {},
    onPrepareSupplierCreateDraft: (() -> Unit)? = null,
    onRetryRefresh: (() -> Unit)? = null,
    onVerifyPayment: (() -> Unit)? = null
) {
    val createDraft = rememberSaveableStateHolder()
    val lang = state.language
    val canManageSuppliers = state.currentSession.canManageSuppliers()
    val canEdit = MerchantAction.SUPPLIER.allowed(state.currentSession)
    val canReadAmounts = state.currentSession.canReadVendorBalances()
    var isAddSupplierOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(launchCreate) {
        if (launchCreate && canEdit) {
            isAddSupplierOpen = true
            onLaunchConsumed()
        }
    }
    LaunchedEffect(isAddSupplierOpen) {
        if (isAddSupplierOpen && canEdit) {
            onPrepareSupplierCreateDraft?.invoke()
        }
    }
    if (!canManageSuppliers) return

    fun contacts(rows: List<Supplier>) = rows.map { row ->
        val supplier = if (canReadAmounts) row else row.copy(balanceOwedExact = null, advancesExact = null)
        DirectoryContact(
            supplier, supplier.id, supplier.name(lang), supplier.phone, supplier.company(lang).takeIf { it.isNotBlank() },
            supplier.code, supplier.netBalanceExact, listOf(supplier.nameAr, supplier.nameEn, supplier.companyAr, supplier.companyEn)
        )
    }
    PartyDirectory(
        party = TradeParty.Supplier, state = state, status = state.readStatusFor(TraderScreen.SUPPLIERS),
        contacts = remember(state.suppliers, lang, canReadAmounts) { contacts(state.suppliers) },
        results = remember(state.supplierSearchResults, lang, canReadAmounts) { state.supplierSearchResults?.let(::contacts) },
        serverQuery = state.supplierSearchQuery, searching = state.isSearchingSuppliers, searchFailed = state.supplierSearchError != null,
        partial = state.suppliersHasMore, canReadBalance = canReadAmounts,
        feedback = state.supplierPaymentCheck?.text(lang) ?: lang.tr(state.lastSupplierActionMessageAr.orEmpty(), state.lastSupplierActionMessageEn.orEmpty()),
        onOpen = onSupplierClick, onSearch = onSearchSuppliers, onRetry = onRetryRefresh, onDismiss = onDismissFeedback,
        onCreate = if (canEdit && (onSaveSupplierWithResult != null || onSaveSupplier != null)) ({ isAddSupplierOpen = true }) else null,
        onBill = onOpenReceivePurchaseDialog.takeIf { state.currentSession.canRecordPurchase() || state.restrictedPurchasePending },
        onVerify = onVerifyPayment.takeIf { state.isSupplierPaymentRecovering && state.currentSession.canVerifyPayment(supplier = true) }
    )

    if (canEdit && isAddSupplierOpen && (onSaveSupplierWithResult != null || onSaveSupplier != null)) {
        createDraft.SaveableStateProvider("new_supplier_form") {
            SupplierEditorDialog(
                companyEditable = state.currentSession.isDemoSession,
                initialSupplier = null,
                lang = lang,
                onDismiss = { isAddSupplierOpen = false },
                initialDraft = state.activeSupplierCreateDraft,
                isRecovering = state.isSupplierCreateRecovering,
                onSave = { name, company, phone ->
                    if (onSaveSupplierWithResult != null) {
                        onSaveSupplierWithResult(null, name, company, phone) { success ->
                            if (success) {
                                isAddSupplierOpen = false
                            }
                        }
                    } else {
                        onSaveSupplier?.invoke(null, name, company, phone)
                        isAddSupplierOpen = false
                    }
                },
                onSaveWithResult = if (onSaveSupplierWithResult != null) {
                    { name, company, phone, onComplete ->
                        onSaveSupplierWithResult(null, name, company, phone) { success ->
                            if (success) {
                                isAddSupplierOpen = false
                            }
                            onComplete(success)
                        }
                    }
                } else null
            )
        }
    }
}

@Composable
fun SupplierDetailScreen(
    state: TraderUiState,
    onBack: () -> Unit,
    onPaySupplier: ((Supplier, Double) -> Boolean)? = null,
    onOpenReceivePurchaseDialog: () -> Unit,
    onDismissFeedback: (() -> Unit)? = null,
    onSaveSupplier: ((supplierId: String?, name: String, company: String, phone: String) -> Unit)? = null,
    onSaveSupplierWithResult: ((supplierId: String?, name: String, company: String, phone: String, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    launchPayment: Boolean = false,
    onLaunchConsumed: () -> Unit = {},
    onConfirmGoodsReceipt: ((billId: String, productId: String, receivedQty: Int, batchNote: String) -> Boolean)? = null,
    onPaySupplierResult: ((supplier: Supplier, amount: Double, paymentId: String) -> Result<SupplierPayment>)? = null,
    onPaySupplierWithResult: ((supplier: Supplier, amount: Double, paymentId: String, onComplete: (Result<SupplierPayment>) -> Unit) -> Unit)? = null,
    onConfirmGoodsReceiptResult: ((billId: String, productId: String, receivedQty: Int, batchNote: String, operationId: String, lineId: String?) -> Result<StockMovement>)? = null,
    onConfirmGoodsReceiptWithResult: ((billId: String, productId: String, receivedQty: BigDecimal, batchNote: String, operationId: String, lineId: String?, onComplete: (Result<StockMovement>) -> Unit) -> Unit)? = null,
    onPaySupplierExactWithResult: ((supplier: Supplier, amount: BigDecimal, note: String, paymentId: String, allocations: List<PaymentAllocationInput>, onComplete: (Result<SupplierPayment>) -> Unit) -> Unit)? = null,
    onLoadSupplierTargets: ((supplierId: String, resetPagination: Boolean) -> Unit)? = null,
    onLoadMoreSupplierTargets: ((supplierId: String) -> Unit)? = null,
    onPrepareSupplierPaymentDraft: (() -> Unit)? = null,
    onRetryPurchaseHistory: () -> Unit = {}
) {
    val paymentDraft = rememberSaveableStateHolder()
    val lang = state.language
    val current = state.selectedSupplierForDetail ?: return
    val canPay = MerchantAction.PAY.allowed(state.currentSession)
    val canReadAmounts = state.currentSession.canReadVendorBalances()
    val canEdit = MerchantAction.SUPPLIER.allowed(state.currentSession)
    val supplier = if (canReadAmounts) current else current.copy(balanceOwedExact = null, advancesExact = null)
    val canManageSuppliers = state.currentSession.canManageSuppliers()

    val bills = if (!state.canViewPurchaseHistory) emptyList() else remember(state.purchaseBills, supplier.id) {
        state.purchaseBills.filter { it.supplierId == supplier.id }
    }
    val payments = if (!canReadAmounts) emptyList() else remember(state.supplierPayments, supplier.id) {
        state.supplierPayments.filter { it.supplierId == supplier.id }
    }

    var isPayDialogOpen by rememberSaveable(supplier.id) { mutableStateOf(false) }
    LaunchedEffect(launchPayment, supplier.id) {
        if (launchPayment && canPay) {
            isPayDialogOpen = true
            onLaunchConsumed()
        }
    }
    LaunchedEffect(isPayDialogOpen, supplier.id) {
        if (isPayDialogOpen && canPay) {
            onPrepareSupplierPaymentDraft?.invoke()
            onLoadSupplierTargets?.invoke(supplier.id, true)
        }
    }
    if (!canManageSuppliers) return

    var isEditSupplierOpen by rememberSaveable(supplier.id) { mutableStateOf(false) }
    var isPurchaseReturnPreviewOpen by rememberSaveable(supplier.id) { mutableStateOf(false) }
    var selectedBillId by rememberSaveable(state.currentSession.id, supplier.id) { mutableStateOf<String?>(null) }

    val currency = state.businessInfo.defaultCurrency
    val owedExact = supplier.balanceOwedExact
    val advExact = supplier.advancesExact
    val effectiveAdvanceExact: BigDecimal? = when {
        advExact != null && advExact > BigDecimal.ZERO -> advExact
        owedExact != null && owedExact < BigDecimal.ZERO -> owedExact.abs()
        else -> null
    }
    val isStoreAdvance = effectiveAdvanceExact != null
    val isPayableOwed = !isStoreAdvance && owedExact != null && owedExact > BigDecimal.ZERO

    val feedbackMessage = lang.tr(
        state.lastSupplierActionMessageAr ?: "",
        state.lastSupplierActionMessageEn ?: ""
    ).takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("supplier_detail_screen")
    ) {
        // Sticky Header with Back Button
        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = lang.tr("رجوع", "Back"),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = supplier.name(lang),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = supplier.phone ?: "",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (supplier.company(lang).isNotBlank() && supplier.company(lang) != supplier.name(lang)) {
                            Text("•", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = supplier.company(lang),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (feedbackMessage != null) {
                item {
                    val isError = state.isSupplierActionError
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isError) MaterialTheme.colorScheme.errorContainer else TraderTheme.financial.incomeContainer,
                        border = BorderStroke(
                            1.dp,
                            if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                            else TraderTheme.financial.income.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supplier_detail_feedback_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (isError) Icons.Default.Warning else Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else TraderTheme.financial.income,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = feedbackMessage,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isError) MaterialTheme.colorScheme.onErrorContainer else TraderTheme.financial.income
                                )
                            }
                            if (onDismissFeedback != null) {
                                IconButton(
                                    onClick = onDismissFeedback,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = lang.tr("إغلاق", "Dismiss"),
                                        tint = if (isError) MaterialTheme.colorScheme.onErrorContainer else TraderTheme.financial.income,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1. Outstanding Payable Summary Card (ST-37 Specification)
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr(
                                    "إجمالي المستحق للمورد (علينا)",
                                    "Total Payable Owed to Supplier"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            StitchBadge(
                                text = when {
                                    isStoreAdvance -> lang.tr("دفعة مقدمة لنا", "Store Advance")
                                    owedExact == null -> lang.tr("غير متاح", "Unavailable")
                                    isPayableOwed -> lang.tr("قيد الاستحقاق", "Payable Due")
                                    else -> lang.tr("خالص", "Settled")
                                },
                                tone = when {
                                    isStoreAdvance -> StitchBadgeTone.SUCCESS
                                    owedExact == null -> StitchBadgeTone.NEUTRAL
                                    isPayableOwed -> StitchBadgeTone.WARNING
                                    else -> StitchBadgeTone.NEUTRAL
                                },
                                shape = RoundedCornerShape(8.dp)
                            )
                        }

                        // Big Dominant Amount
                        Text(
                            text = when {
                                isStoreAdvance -> StitchBidiUtils.formatHumanMoney2dp(effectiveAdvanceExact, currency, lang)
                                owedExact == null -> lang.tr("غير متاح", "Unavailable")
                                else -> StitchBidiUtils.formatHumanMoney2dp(owedExact, currency, lang)
                            },
                            style = MaterialTheme.typography.displayLarge.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            color = when {
                                isStoreAdvance -> TraderTheme.financial.income
                                owedExact == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                isPayableOwed -> TraderTheme.financial.warning
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.testTag("supplier_detail_balance_value")
                        )

                    }
                }
            }

            // 2. Primary Fast Actions (>= 48dp Touch Targets)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (canPay) Button(
                        onClick = { isPayDialogOpen = true },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_pay_supplier_dialog_button")
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = lang.tr("دفع للمورّد", "Pay supplier"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }

                    OutlinedButton(
                        onClick = onOpenReceivePurchaseDialog,
                        enabled = state.currentSession.canRecordPurchase() || state.restrictedPurchasePending,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("supplier_new_bill_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (state.restrictedPurchasePending) lang.tr("الشراء السابق", "Previous purchase")
                                else lang.tr("فاتورة شراء جديدة", "New Bill"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }

            // 3. Secondary Utility Actions (Edit & Return Preview)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (canEdit && (onSaveSupplier != null || onSaveSupplierWithResult != null)) {
                        OutlinedButton(
                            onClick = { isEditSupplierOpen = true },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("edit_supplier_button")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = lang.tr("تعديل بيانات المورد", "Edit Info"),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { isPurchaseReturnPreviewOpen = true },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_purchase_return_preview_button")
                    ) {
                        Text(
                            text = lang.tr("معاينة إرجاع بضاعة", "Return Preview"),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }

            // 4. Financial Purchase Bills Section
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lang.tr("فواتير الشراء المسجلة", "Purchase Bills"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (state.hasCompletePurchaseHistory) StitchBadge(
                        text = "${WesternFormatters.formatInt(bills.size)} ${lang.tr("فاتورة", "bills")}",
                        tone = StitchBadgeTone.NEUTRAL,
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            }

            if (state.canViewPurchaseHistory && !state.hasCompletePurchaseHistory) {
                item { PurchaseHistoryNotice(state, onRetryPurchaseHistory) }
            }
            if (bills.isEmpty() && (!state.canViewPurchaseHistory || state.hasCompletePurchaseHistory)) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (!state.canViewPurchaseHistory) {
                                lang.tr("عرض الفواتير غير متاح", "Bill access restricted")
                            } else lang.tr(
                                "لا توجد فواتير شراء سابقة مسجلة لهذا المورد.",
                                "No purchase bills recorded for this supplier yet."
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(bills, key = { it.id }) { bill ->
                    PurchaseBillRow(
                        bill = bill,
                        lang = lang,
                        onOpenBill = { selectedBillId = bill.id }
                    )
                }
            }

            // 5. Cash Disbursements History Section
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lang.tr("سندات الصرف والدفعات النقدية", "Disbursement Payments"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    StitchBadge(
                        text = "${WesternFormatters.formatInt(payments.size)} ${lang.tr("سند", "receipts")}",
                        tone = StitchBadgeTone.NEUTRAL,
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            }

            if (payments.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lang.tr(
                                "لا توجد سندات صرف نقدية مسجلة لهذا المورد بعد.",
                                "No cash disbursements recorded for this supplier yet."
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(payments, key = { it.id }) { pay ->
                    SupplierPaymentRow(payment = pay, lang = lang)
                }
            }
        }
    }

    if (canEdit && isEditSupplierOpen && (onSaveSupplierWithResult != null || onSaveSupplier != null)) {
        SupplierEditorDialog(
            companyEditable = state.currentSession.isDemoSession,
            initialSupplier = supplier,
            lang = lang,
            onDismiss = { isEditSupplierOpen = false },
            onSave = { name, company, phone ->
                onSaveSupplier?.invoke(supplier.id, name, company, phone)
                isEditSupplierOpen = false
            },
            onSaveWithResult = if (onSaveSupplierWithResult != null) {
                { name, company, phone, onComplete ->
                    onSaveSupplierWithResult(supplier.id, name, company, phone, onComplete)
                }
            } else null
        )
    }

    if (isPurchaseReturnPreviewOpen) {
        PurchaseReturnPreviewDialog(
            supplier = supplier,
            lang = lang,
            onDismiss = { isPurchaseReturnPreviewOpen = false }
        )
    }

    bills.firstOrNull { it.id == selectedBillId }?.let { summary ->
        BillDialog(summary, state, { selectedBillId = null }) { detail ->
            PurchaseBillDetailView(
                bill = detail,
                supplier = supplier,
                state = state,
                lang = lang,
                onBack = { selectedBillId = null },
                onSupplier = { selectedBillId = null },
                onConfirmPhysicalGoodsReceipt = onConfirmGoodsReceipt,
                onConfirmPhysicalGoodsReceiptResult = onConfirmGoodsReceiptResult,
                onConfirmPhysicalGoodsReceiptWithResult = onConfirmGoodsReceiptWithResult
            )
        }
    }

    if (isPayDialogOpen && canPay) {
        paymentDraft.SaveableStateProvider("payment_${state.currentSession.id}_${supplier.id}") {
            PaySupplierDialog(
                supplier = supplier,
                lang = lang,
                onDismiss = { isPayDialogOpen = false },
                onPaySupplier = { sup, amount, paymentId ->
                    if (onPaySupplierResult != null) {
                        val res = onPaySupplierResult(sup, amount, paymentId)
                        if (res.isSuccess) {
                            isPayDialogOpen = false
                        }
                        res
                    } else {
                        val ok = onPaySupplier?.invoke(sup, amount) == true
                        if (ok) {
                            isPayDialogOpen = false
                            Result.success(SupplierPayment("sp_legacy", sup.id, "today", amount, ""))
                        } else {
                            Result.failure(Exception(state.supplierActionMessage(lang).ifBlank { "Supplier payment failed" }))
                        }
                    }
                },
                onPaySupplierWithResult = if (onPaySupplierWithResult != null) {
                    { sup, amount, paymentId, onComplete ->
                        onPaySupplierWithResult(sup, amount, paymentId) { res ->
                            if (res.isSuccess) {
                                isPayDialogOpen = false
                            }
                            onComplete(res)
                        }
                    }
                } else null,
                onPaySupplierExactWithResult = if (onPaySupplierExactWithResult != null) {
                    { sup, amount, note, paymentId, allocations, onComplete ->
                        onPaySupplierExactWithResult(sup, amount, note, paymentId, allocations) { res ->
                            if (res.isSuccess) {
                                isPayDialogOpen = false
                            }
                            onComplete(res)
                        }
                    }
                } else null,
                settlementTargets = state.supplierSettlementTargets,
                isLoadingTargets = state.isLoadingSupplierSettlementTargets,
                targetsError = state.supplierSettlementTargetsError,
                targetsHasMore = state.supplierSettlementTargetsHasMore,
                onLoadMoreTargets = { onLoadMoreSupplierTargets?.invoke(supplier.id) },
                onRetryTargets = { onLoadSupplierTargets?.invoke(supplier.id, true) },
                currency = state.businessInfo.defaultCurrency,
                minorUnits = state.businessInfo.defaultCurrencyMinorUnits,
                operationId = state.draftSupplierPaymentOperationId.takeIf { it.isNotBlank() },
                initialDraft = state.activeSupplierPaymentDraft,
                isRecovering = state.isSupplierPaymentRecovering,
                isSubmitting = state.isSupplierPaymentSubmitting,
                inlineError = state.supplierPaymentError
            )
        }
    }
}

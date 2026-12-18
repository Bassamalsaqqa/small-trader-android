package com.example.ui.screens

import com.example.data.PurchaseHistoryStatus
import java.math.BigDecimal
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppLanguage
import com.example.model.PurchaseBill
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState

internal fun openPayablesByCurrency(bills: List<PurchaseBill>): Map<String, BigDecimal> {
    val totals = sortedMapOf<String, BigDecimal>()
    for (bill in bills) {
        val due = bill.remainingPayableExact
        if (due.signum() > 0) totals[bill.currency] = (totals[bill.currency] ?: BigDecimal.ZERO) + due
    }
    return totals
}

enum class PurchasesFilter {
    ALL,
    AWAITING_RECEIPT,
    OPEN_PAYABLES,
    UNPAID,
    PARTIALLY_PAID,
    RECEIVED,
    TEXT_ONLY;

    fun matches(bill: PurchaseBill): Boolean = (bill.isPosted || this == ALL) && when (this) {
        PurchasesFilter.ALL -> true
        PurchasesFilter.AWAITING_RECEIPT -> !bill.isReceived && (bill.summaryOnly || bill.effectiveLines.any { it.pendingQuantityExact.signum() > 0 })
        PurchasesFilter.OPEN_PAYABLES -> bill.remainingPayableExact > BigDecimal.ZERO
        PurchasesFilter.UNPAID -> bill.paidExact <= BigDecimal.ZERO && bill.remainingPayableExact.signum() > 0
        PurchasesFilter.PARTIALLY_PAID -> bill.paidExact > BigDecimal.ZERO && bill.remainingPayableExact > BigDecimal.ZERO
        PurchasesFilter.RECEIVED -> bill.isReceived
        PurchasesFilter.TEXT_ONLY -> !bill.summaryOnly && bill.effectiveLines.isEmpty()
    }
}

/**
 * Native Purchases Screen (ST-19 & ST-23).
 *
 * Implements Google Stitch Canonical Direction (Project 15641450350510420845):
 * - ST-19: Dedicated merchant bill ledger, search, multi-axis filtering, dual-state status
 *          (strictly separated financial paid/partial/credit vs physical receipt status).
 * - ST-23: Bill Detail view dynamically derived from current state.purchaseBills (no stale snapshot),
 *          concise supplier identity, 3-column financial ledger, SKU goods receipt tracking,
 *          and direct PhysicalGoodsReceiptDialog reuse.
 */
@Composable
fun PurchasesScreen(
    state: TraderUiState,
    onNewPurchase: () -> Unit,
    onSupplier: (Supplier) -> Unit,
    onConfirmPhysicalGoodsReceipt: ((String, String, Int, String) -> Boolean)? = null,
    onConfirmPhysicalGoodsReceiptResult: ((billId: String, productId: String, receivedQty: Int, batchNote: String, operationId: String, lineId: String?) -> Result<StockMovement>)? = null,
    onConfirmPhysicalGoodsReceiptWithResult: ((billId: String, productId: String, receivedQty: BigDecimal, batchNote: String, operationId: String, lineId: String?, onComplete: (Result<StockMovement>) -> Unit) -> Unit)? = null,
    onRetryPurchaseHistory: () -> Unit = {}
) {
    if (state.isScopeInvalidated || !state.currentSession.canManageSuppliers()) return
    if (!state.currentSession.canReadBills()) {
        if (state.restrictedPurchasePending) {
            Button(onClick = onNewPurchase) { Text(state.language.tr("مراجعة الشراء", "Review purchase")) }
        } else {
            Text(state.language.tr("عرض الفواتير غير متاح", "Bill access restricted"))
        }
        return
    }
    val lang = state.language

    // Selected bill ID is preserved across orientation/navigation; the bill itself is derived
    // dynamically from state.purchaseBills so receipts immediately reflect without stale snapshots.
    var selectedBillId by rememberSaveable(state.currentSession.id) { mutableStateOf<String?>(null) }
    val currentBill = remember(state.purchaseBills, selectedBillId) {
        state.purchaseBills.firstOrNull { it.id == selectedBillId }
    }

    BackHandler(enabled = selectedBillId != null && currentBill != null) { selectedBillId = null }
    if (selectedBillId != null && currentBill != null) {
        val linkedSupplier = remember(state.suppliers, currentBill.supplierId) {
            state.suppliers.firstOrNull { it.id == currentBill.supplierId }
        }
        BillDialog(currentBill, state, { selectedBillId = null }) { detail ->
            PurchaseBillDetailView(
                bill = detail,
                supplier = linkedSupplier,
                state = state,
                lang = lang,
                onBack = { selectedBillId = null },
                onSupplier = { supplier -> selectedBillId = null; onSupplier(supplier) },
                onConfirmPhysicalGoodsReceipt = onConfirmPhysicalGoodsReceipt,
                onConfirmPhysicalGoodsReceiptResult = onConfirmPhysicalGoodsReceiptResult,
                onConfirmPhysicalGoodsReceiptWithResult = onConfirmPhysicalGoodsReceiptWithResult
            )
        }
    } else {
        PurchasesListView(
            state = state,
            lang = lang,
            onNewPurchase = onNewPurchase,
            onRetryPurchaseHistory = onRetryPurchaseHistory,
            onSelectBill = { bill -> selectedBillId = bill.id }
        )
    }
}

/**
 * ST-19: Purchases Ledger List View.
 */
@Composable
private fun PurchasesListView(
    state: TraderUiState,
    lang: AppLanguage,
    onNewPurchase: () -> Unit,
    onRetryPurchaseHistory: () -> Unit,
    onSelectBill: (PurchaseBill) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(PurchasesFilter.ALL) }

    val counts = remember(state.purchaseBills) {
        PurchasesFilter.entries.associateWith { filter -> state.purchaseBills.count(filter::matches) }
    }
    fun countSuffix(filter: PurchasesFilter) =
        if (state.hasCompletePurchaseHistory) " (${WesternFormatters.formatInt(counts.getValue(filter))})" else ""
    val countAwaitingReceipt = counts.getValue(PurchasesFilter.AWAITING_RECEIPT)
    val countTextOnly = counts.getValue(PurchasesFilter.TEXT_ONLY)
    val payables = remember(state.purchaseBills, state.businessInfo.defaultCurrency) {
        openPayablesByCurrency(state.purchaseBills).ifEmpty { mapOf(state.businessInfo.defaultCurrency to BigDecimal.ZERO) }
    }

    // Active filtering & search logic
    val displayedBills = remember(state.purchaseBills, state.suppliers, searchQuery, selectedFilter) {
        val query = searchQuery.trim()
        state.purchaseBills.filter { bill ->
            if (!selectedFilter.matches(bill)) return@filter false
            if (query.isEmpty()) return@filter true

            val supplier = state.suppliers.firstOrNull { it.id == bill.supplierId }
            bill.itemsSummary.contains(query, ignoreCase = true) ||
                bill.billNumber.toString().contains(query) ||
                bill.date.contains(query) ||
                (supplier?.nameAr?.contains(query, ignoreCase = true) == true) ||
                (supplier?.nameEn?.contains(query, ignoreCase = true) == true) ||
                (supplier?.companyAr?.contains(query, ignoreCase = true) == true) ||
                (supplier?.companyEn?.contains(query, ignoreCase = true) == true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("purchases_screen")
    ) {
        // Sticky Header with Title, Action & Metric Strip
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Top Row: Title & New Purchase Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = lang.tr("فواتير المشتريات والتوريد", "Purchases & Inward Bills"),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = lang.tr("سجل فواتير الموردين ومتابعة استلام البضائع", "Supplier bills and physical stock receiving"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Button(
                        onClick = onNewPurchase,
                        enabled = state.currentSession.canRecordPurchase() || state.restrictedPurchasePending,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("new_purchase_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (state.restrictedPurchasePending) lang.tr("الشراء السابق", "Previous purchase")
                                else lang.tr("فاتورة جديدة", "New Bill"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }

                if (!state.hasCompletePurchaseHistory) {
                    PurchaseHistoryNotice(state, onRetryPurchaseHistory)
                } else Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Card 1: Awaiting goods receipt bottleneck
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (countAwaitingReceipt > 0) TraderTheme.financial.warningContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, if (countAwaitingReceipt > 0) TraderTheme.financial.warning.copy(alpha = 0.3f) else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedFilter = PurchasesFilter.AWAITING_RECEIPT }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = lang.tr("بانتظار الاستلام", "Awaiting Receipt"),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (countAwaitingReceipt > 0) TraderTheme.financial.warning else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = lang.tr(
                                    "${WesternFormatters.formatInt(countAwaitingReceipt)} فاتورة",
                                    "${WesternFormatters.formatInt(countAwaitingReceipt)} bills"
                                ),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (countAwaitingReceipt > 0) TraderTheme.financial.warning else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Card 2: Open supplier payables
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selectedFilter == PurchasesFilter.OPEN_PAYABLES) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, if (selectedFilter == PurchasesFilter.OPEN_PAYABLES) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedFilter = PurchasesFilter.OPEN_PAYABLES }
                            .testTag("purchases_metric_open_payables")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = lang.tr("الذمم المعلقة", "Open Payables"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            payables.forEach { (currency, amount) ->
                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(amount, currency, lang),
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (amount.signum() > 0) TraderTheme.financial.debit else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                // Search Bar
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("purchases_search_input"),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = lang.tr("ابحث برقم الفاتورة، اسم المورد أو بيان البضاعة...", "Search by bill code, supplier or items..."),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = lang.tr("مسح البحث", "Clear search")
                                )
                            }
                        }
                    },
                    shape = RoundedCornerShape(10.dp)
                )

                // Filter Chips (Every filter genuinely affects data)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedFilter == PurchasesFilter.ALL,
                            onClick = { selectedFilter = PurchasesFilter.ALL },
                            label = { Text(lang.tr("الكل", "All") + countSuffix(PurchasesFilter.ALL)) },
                            modifier = Modifier.testTag("purchases_filter_ALL")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == PurchasesFilter.AWAITING_RECEIPT,
                            onClick = { selectedFilter = PurchasesFilter.AWAITING_RECEIPT },
                            label = { Text(lang.tr("بانتظار الاستلام", "Awaiting Receipt") + countSuffix(PurchasesFilter.AWAITING_RECEIPT)) },
                            modifier = Modifier.testTag("purchases_filter_AWAITING_RECEIPT")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == PurchasesFilter.OPEN_PAYABLES,
                            onClick = { selectedFilter = PurchasesFilter.OPEN_PAYABLES },
                            label = { Text(lang.tr("ذمم معلقة", "Open Payables") + countSuffix(PurchasesFilter.OPEN_PAYABLES)) },
                            modifier = Modifier.testTag("purchases_filter_OPEN_PAYABLES")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == PurchasesFilter.UNPAID,
                            onClick = { selectedFilter = PurchasesFilter.UNPAID },
                            label = { Text(lang.tr("غير مدفوعة", "Unpaid") + countSuffix(PurchasesFilter.UNPAID)) },
                            modifier = Modifier.testTag("purchases_filter_UNPAID")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == PurchasesFilter.PARTIALLY_PAID,
                            onClick = { selectedFilter = PurchasesFilter.PARTIALLY_PAID },
                            label = { Text(lang.tr("سداد جزئي", "Partially Paid") + countSuffix(PurchasesFilter.PARTIALLY_PAID)) },
                            modifier = Modifier.testTag("purchases_filter_PARTIALLY_PAID")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == PurchasesFilter.RECEIVED,
                            onClick = { selectedFilter = PurchasesFilter.RECEIVED },
                            label = { Text(lang.tr("مستلمة بالكامل", "Received") + countSuffix(PurchasesFilter.RECEIVED)) },
                            modifier = Modifier.testTag("purchases_filter_RECEIVED")
                        )
                    }
                    if (countTextOnly > 0) {
                        item {
                            FilterChip(
                                selected = selectedFilter == PurchasesFilter.TEXT_ONLY,
                                onClick = { selectedFilter = PurchasesFilter.TEXT_ONLY },
                                label = { Text(lang.tr("فواتير نصية", "Text-Only") + countSuffix(PurchasesFilter.TEXT_ONLY)) },
                                modifier = Modifier.testTag("purchases_filter_TEXT_ONLY")
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

        // Scannable Bill Ledger List
        if (displayedBills.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.hasCompletePurchaseHistory) Text(
                        text = lang.tr(
                            "لا توجد فواتير مطابقة للبحث أو التصفية المحددة",
                            "No purchase bills match the selected filter or search"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (searchQuery.isNotBlank() || selectedFilter != PurchasesFilter.ALL) {
                        TextButton(
                            onClick = {
                                searchQuery = ""
                                selectedFilter = PurchasesFilter.ALL
                            }
                        ) {
                            Text(lang.tr("إزالة عوامل التصفية", "Clear filters"))
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(displayedBills, key = { it.id }) { bill ->
                    val supplier = remember(state.suppliers, bill.supplierId) {
                        state.suppliers.firstOrNull { it.id == bill.supplierId }
                    }
                    PurchaseBillLedgerCard(
                        bill = bill,
                        supplier = supplier,
                        lang = lang,
                        onClick = { onSelectBill(bill) }
                    )
                }
            }
        }
    }
}

/**
 * Bill Row Card within Purchases Ledger (ST-19).
 * Features strictly separated physical receipt badge vs financial payment badge.
 */
@Composable
private fun PurchaseBillLedgerCard(
    bill: PurchaseBill,
    supplier: Supplier?,
    lang: AppLanguage,
    onClick: () -> Unit
) {
    val supplierName = supplier?.name(lang) ?: lang.tr("مورد تجاري", "Supplier")
    val supplierCompany = supplier?.company(lang) ?: ""

    Surface(
        onClick = onClick,
        enabled = bill.isPosted,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("purchase_bill_${bill.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Supplier Identity & Total Amount
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Storefront,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = supplierName,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (supplierCompany.isNotBlank()) {
                            Text(
                                text = supplierCompany,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = StitchBidiUtils.formatHumanMoney2dp(bill.totalExact, bill.currency, lang),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = bill.date,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Alphanumeric Code & Items Summary
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lang.tr("رقم الفاتورة:", "Bill Number:"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = StitchBidiUtils.formatBillCode(bill.billNumber),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontFamily = MonoFontFamily
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bill.itemsSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            if (!bill.isPosted) {
                StitchBadge(text = lang.billStatus(bill.status), tone = StitchBadgeTone.NEUTRAL, shape = RoundedCornerShape(6.dp))
                return@Column
            }

            // Dual-State Separated Badges
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                // 1. Physical Goods Receipt Status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (physicalText, physicalTone) = when {
                        bill.isReceived -> lang.tr(
                            "اكتمل الاستلام", "Receiving complete"
                        ) to StitchBadgeTone.SUCCESS
                        bill.summaryOnly ->
                            lang.tr("افتح الفاتورة لتفاصيل الاستلام", "Open bill for receipt details") to StitchBadgeTone.NEUTRAL
                        bill.effectiveLines.isNotEmpty() && bill.pendingQuantityExact.signum() > 0 -> lang.tr(
                            "بانتظار استلام البضاعة", "Awaiting stock receipt"
                        ) to StitchBadgeTone.WARNING
                        else -> lang.tr(
                            "فاتورة نصية • استلام المخزون غير متاح",
                            "Text bill • stock receiving unavailable"
                        ) to StitchBadgeTone.NEUTRAL
                    }
                    StitchBadge(
                        text = physicalText,
                        tone = physicalTone,
                        shape = RoundedCornerShape(6.dp)
                    )
                }

                // 2. Financial Payable Status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (financialText, financialTone) = when {
                        bill.remainingPayableExact.signum() == 0 && (bill.paidExact < bill.totalExact || bill.totalExact.signum() == 0) -> lang.tr("لا يوجد رصيد مستحق", "Nothing due") to StitchBadgeTone.SUCCESS
                        bill.remainingPayableExact <= BigDecimal.ZERO -> lang.tr("مدفوعة بالكامل", "Fully Paid") to StitchBadgeTone.SUCCESS
                        bill.paidExact > BigDecimal.ZERO -> lang.tr(
                            "سداد جزئي (مدفوع ${StitchBidiUtils.formatHumanMoney2dp(bill.paidExact, bill.currency, lang)} • متبقي ${StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang)})",
                            "Partial (Paid ${StitchBidiUtils.formatHumanMoney2dp(bill.paidExact, bill.currency, lang)} • Rem: ${StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang)})"
                        ) to StitchBadgeTone.PRIMARY
                        else -> lang.tr(
                            "غير مدفوعة (ذمة: ${StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang)})",
                            "Unpaid (Due: ${StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang)})"
                        ) to StitchBadgeTone.DANGER
                    }
                    StitchBadge(
                        text = financialText,
                        tone = financialTone,
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Footer navigation hint
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = lang.tr("اضغط لعرض السند وحركة الاستلام", "Tap to view bill & stock receiving"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = lang.tr("تفاصيل الفاتورة ←", "Bill Details →"),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * ST-23: Purchase Bill Detail Screen.
 *
 * Provides deep operational inspection for a specific bill:
 * - Dynamic derivation from current state.purchaseBills (no stale snapshot).
 * - Supplier contact and balance context.
 * - 3-column financial ledger grid.
 * - Single-SKU physical receipt status (or concise financial badge for text-only bills).
 * - Direct PhysicalGoodsReceiptDialog reuse.
 */
@Composable
internal fun PurchaseBillDetailView(
    bill: PurchaseBill,
    supplier: Supplier?,
    state: TraderUiState,
    lang: AppLanguage,
    onBack: () -> Unit,
    onSupplier: (Supplier) -> Unit,
    onConfirmPhysicalGoodsReceipt: ((String, String, Int, String) -> Boolean)?,
    onConfirmPhysicalGoodsReceiptResult: ((billId: String, productId: String, receivedQty: Int, batchNote: String, operationId: String, lineId: String?) -> Result<StockMovement>)? = null,
    onConfirmPhysicalGoodsReceiptWithResult: ((String, String, BigDecimal, String, String, String?, (Result<StockMovement>) -> Unit) -> Unit)? = null
) {
    var isGrnDialogOpen by rememberSaveable(bill.id) { mutableStateOf(false) }
    var reviewLine by rememberSaveable(bill.id) { mutableStateOf<String?>(null) }
    val canReview = state.currentSession.canReceiveBills() && LocalReceiptSession.current != null &&
        onConfirmPhysicalGoodsReceiptWithResult != null

    val context = androidx.compose.ui.platform.LocalContext.current
    val linkedProduct = remember(state.products, bill.expectedProductId) {
        state.products.firstOrNull { it.id == bill.expectedProductId }
    }
    val hasLinkedSku = bill.effectiveLines.isNotEmpty()
    val pendingDisplay = bill.effectiveLines.joinToString(" • ") { line ->
        val unit = line.documentUnitName ?: state.products.firstOrNull { it.id == line.productId }?.unit(lang).orEmpty()
        "${line.pendingQuantityExact.stripTrailingZeros().toPlainString()} $unit".trim()
    }
    val canReceiveGoods = !bill.isReceived && bill.pendingQuantityExact.signum() > 0 && hasLinkedSku && state.currentSession.canReceiveBills() &&
        (onConfirmPhysicalGoodsReceiptWithResult != null || onConfirmPhysicalGoodsReceiptResult != null || onConfirmPhysicalGoodsReceipt != null)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("purchase_bill_detail_${bill.id}")
    ) {
        // Sticky Top App Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("back_from_bill_detail_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = lang.tr("رجوع", "Back")
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = StitchBidiUtils.formatBillCode(bill.billNumber, lang.tr("فاتورة شراء", "Purchase Bill")),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = bill.date,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

        // Scrollable Detail Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val feedback = lang.tr(state.lastSupplierActionMessageAr.orEmpty(), state.lastSupplierActionMessageEn.orEmpty())
            if (feedback.isNotBlank()) {
                Text(
                    text = feedback,
                    color = if (state.isSupplierActionError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("purchase_receipt_feedback")
                )
            }
            // 1. Supplier Profile Card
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
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = lang.tr("بيانات المورد التجاري", "Supplier Information"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = supplier?.name(lang) ?: lang.tr("مورد تجاري غير مقيد", "Unlinked Supplier"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!supplier?.company(lang).isNullOrBlank()) {
                                Text(
                                    text = supplier?.company(lang) ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!supplier?.phone.isNullOrBlank()) {
                            Surface(
                                onClick = {
                                    val phone = supplier?.phone.orEmpty()
                                    if (phone.isNotBlank()) context.startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", phone, null)))
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Call,
                                        contentDescription = lang.tr("اتصال بالمورد", "Call supplier"),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.tr("رصيد حساب المورد الإجمالي:", "Supplier Total Account Balance:"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (supplier != null) {
                                val supAdvExact = when {
                                    supplier.advancesExact != null && supplier.advancesExact > BigDecimal.ZERO -> supplier.advancesExact
                                    supplier.balanceOwedExact != null && supplier.balanceOwedExact < BigDecimal.ZERO -> supplier.balanceOwedExact.abs()
                                    else -> null
                                }
                                when {
                                    supAdvExact != null -> "${lang.tr("رصيد مقدم:", "Advance:")} ${StitchBidiUtils.formatHumanMoney2dp(supAdvExact, state.businessInfo.defaultCurrency, lang)}"
                                    supplier.balanceOwedExact != null -> StitchBidiUtils.formatHumanMoney2dp(supplier.balanceOwedExact, state.businessInfo.defaultCurrency, lang)
                                    else -> lang.tr("الرصيد غير متاح", "Balance unavailable")
                                }
                            } else {
                                StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang)
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = if ((supplier?.balanceOwedExact ?: bill.remainingPayableExact) > BigDecimal.ZERO) TraderTheme.financial.debit else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // 2. Financial Payable Section & 3-Column Bento Grid
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.tr("الذمة المالية للفاتورة", "Financial Payable Breakdown"),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val (pillText, pillTone) = when {
                            bill.remainingPayableExact.signum() == 0 && (bill.paidExact < bill.totalExact || bill.totalExact.signum() == 0) -> lang.tr("لا يوجد رصيد مستحق", "Nothing due") to StitchBadgeTone.SUCCESS
                            bill.remainingPayableExact <= BigDecimal.ZERO -> lang.tr("مدفوعة بالكامل", "Paid") to StitchBadgeTone.SUCCESS
                            bill.paidExact > BigDecimal.ZERO -> lang.tr("سداد جزئي", "Partial") to StitchBadgeTone.PRIMARY
                            else -> lang.tr("غير مدفوعة", "Unpaid") to StitchBadgeTone.DANGER
                        }
                        StitchBadge(text = pillText, tone = pillTone)
                    }

                    // 3-Column Bento Grid
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Total
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = lang.tr("قيمة الفاتورة", "Total Bill"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(bill.totalExact, bill.currency, lang),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Paid
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = lang.tr("المدفوع حالياً", "Paid Now"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(bill.paidExact, bill.currency, lang),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (bill.paidExact > BigDecimal.ZERO) TraderTheme.financial.income else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Remaining
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (bill.remainingPayableExact > BigDecimal.ZERO) TraderTheme.financial.debitContainer.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, if (bill.remainingPayableExact > BigDecimal.ZERO) TraderTheme.financial.debit.copy(alpha = 0.3f) else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = lang.tr("ذمة معلقة", "Remaining Due"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (bill.remainingPayableExact > BigDecimal.ZERO) TraderTheme.financial.debit else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(bill.remainingPayableExact, bill.currency, lang),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (bill.remainingPayableExact > BigDecimal.ZERO) TraderTheme.financial.debit else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Account type footer
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr("نوع التعامل المحاسبي", "Accounting Category"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (bill.remainingPayableExact > BigDecimal.ZERO) {
                                    lang.tr("أجل (ذمم دائنة للمورد)", "Credit (Supplier Payable)")
                                } else {
                                    lang.tr("لا يوجد مبلغ مستحق", "No balance due")
                                },
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // 3. Physical Goods Receipt (GRN) Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.tr("حركة الاستلام المستودعي", "Physical Stock Receipt"),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val (receiptBadgeText, receiptBadgeTone) = when {
                            bill.isReceived -> lang.tr("تم الاستلام بالكامل", "Received") to StitchBadgeTone.SUCCESS
                            hasLinkedSku -> lang.tr("بانتظار الاستلام", "Awaiting") to StitchBadgeTone.WARNING
                            else -> lang.tr("فاتورة مالية نصية", "Text-Only") to StitchBadgeTone.NEUTRAL
                        }
                        StitchBadge(text = receiptBadgeText, tone = receiptBadgeTone)
                    }

                    if (hasLinkedSku) {
                        // Linked Product Identity
                        val productName = linkedProduct?.name(lang) ?: bill.itemsSummary
                        val productBarcode = linkedProduct?.barcode ?: ""

                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = lang.tr("الصنف المرتبط المؤهل للاستلام بالمستودع:", "Linked Product Eligible for Receiving:"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = productName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (productBarcode.isNotBlank()) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = "${lang.tr("الباركود:", "Barcode:")} $productBarcode",
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Quantity & Cost Box
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = lang.tr("المتبقي للاستلام:", "Pending receipt:"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "$pendingDisplay",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = lang.tr("إجمالي تكلفة الشحنة:", "Total Bill Cost:"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = StitchBidiUtils.formatHumanMoney2dp(bill.totalExact, bill.currency, lang),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        if (canReview) {
                            bill.lines.forEachIndexed { index, line ->
                                if (bill.isReceived || line.isReceived) {
                                    OutlinedButton(
                                        onClick = { reviewLine = line.id; isGrnDialogOpen = true },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            .testTag("review_grn_${line.id}")
                                    ) {
                                        Text(lang.tr("مراجعة الاستلام السابق للسطر ${index + 1}", "Review original receipt for line ${index + 1}") +
                                            " • " + line.name(lang))
                                    }
                                }
                            }
                        }

                        // Warehouse Delivery State Highlight
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (bill.isReceived) TraderTheme.financial.incomeContainer.copy(alpha = 0.5f) else TraderTheme.financial.warningContainer.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, if (bill.isReceived) TraderTheme.financial.income.copy(alpha = 0.4f) else TraderTheme.financial.warning.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (bill.isReceived) Icons.Default.CheckCircle else Icons.Default.PendingActions,
                                    contentDescription = null,
                                    tint = if (bill.isReceived) TraderTheme.financial.income else TraderTheme.financial.warning,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = if (bill.isReceived) {
                                            lang.tr("لا توجد كمية متبقية للاستلام", "No quantity left to receive")
                                        } else {
                                            lang.tr("بانتظار الاستلام المخزني الفعلي", "Awaiting physical warehouse receipt")
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (bill.isReceived) TraderTheme.financial.income else TraderTheme.financial.warning
                                    )
                                }
                            }
                        }
                    } else {
                        // Concise note for financial-only bills (no lecture, no fake receive button)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = lang.tr(
                                    "قيد مالي عام غير خاضع للاستلام المخزني.",
                                    "General financial record, no physical stock receiving."
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }

        // Fixed Mobile Action Dock
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Primary Action: Receive Goods (Only if eligible, linked, unreceived, and user authorized)
                if (canReceiveGoods) {
                    Button(
                        onClick = { reviewLine = null; isGrnDialogOpen = true },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("receive_goods_button")
                    ) {
                        Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = lang.tr(
                                "استلام البضاعة في المخزون${if (bill.effectiveLines.size == 1) " ($pendingDisplay)" else ""}",
                                "Receive Stock in Warehouse${if (bill.effectiveLines.size == 1) " ($pendingDisplay)" else ""}"
                            ),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }

                // Secondary Action: Pay Supplier / Open Supplier Account
                if (supplier != null) {
                    OutlinedButton(
                        onClick = { onSupplier(supplier) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("pay_supplier_button")
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = lang.tr("حساب المورد / تسجيل دفعة", "Supplier Account / Record Payment"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }
        }
    }

    // Direct PhysicalGoodsReceiptDialog reuse via internal visibility in SuppliersScreen
    if (isGrnDialogOpen && (if (reviewLine == null) canReceiveGoods else canReview)) {
        if (onConfirmPhysicalGoodsReceiptWithResult != null || onConfirmPhysicalGoodsReceiptResult != null) {
            PhysicalGoodsReceiptDialog(
                reviewLineId = reviewLine,
                bill = bill,
                products = state.products,
                lang = lang,
                onDismiss = { isGrnDialogOpen = false },
                errorMessage = if (state.isSupplierActionError) lang.tr(state.lastSupplierActionMessageAr.orEmpty(), state.lastSupplierActionMessageEn.orEmpty()).takeIf { it.isNotBlank() } else null,
                onConfirmGrnResult = { operationId, productId, receivedQty, batchNote, lineId ->
                    if (onConfirmPhysicalGoodsReceiptResult != null) {
                        val res = onConfirmPhysicalGoodsReceiptResult(bill.id, productId, receivedQty, batchNote, operationId, lineId)
                        if (res.isSuccess) {
                            isGrnDialogOpen = false
                        }
                        res
                    } else {
                        Result.failure(Exception("Handler not provided"))
                    }
                },
                onConfirmGrnExactWithResult = if (onConfirmPhysicalGoodsReceiptWithResult != null) {
                    { operationId, productId, receivedQty, batchNote, lineId, onComplete ->
                        onConfirmPhysicalGoodsReceiptWithResult(bill.id, productId, receivedQty, batchNote, operationId, lineId, onComplete)
                    }
                } else null
            )
        } else {
            PhysicalGoodsReceiptDialog(
                bill = bill,
                products = state.products,
                lang = lang,
                onDismiss = { isGrnDialogOpen = false },
                errorMessage = if (state.isSupplierActionError) lang.tr(state.lastSupplierActionMessageAr.orEmpty(), state.lastSupplierActionMessageEn.orEmpty()).takeIf { it.isNotBlank() } else null,
                onConfirmGrn = { productId, receivedQty, batchNote ->
                    val success = onConfirmPhysicalGoodsReceipt?.invoke(bill.id, productId, receivedQty, batchNote) == true
                    if (success) {
                        isGrnDialogOpen = false
                    }
                    success
                }
            )
        }
    }
}

internal fun AppLanguage.purchaseHistoryMessage(status: PurchaseHistoryStatus): String? = when (status) {
    PurchaseHistoryStatus.LOADING -> tr("جارٍ تحميل سجل المشتريات…", "Loading purchase history…")
    PurchaseHistoryStatus.INCOMPLETE -> tr("سجل المشتريات غير مكتمل. قد لا تظهر بعض الفواتير.", "Purchase history is incomplete. Some bills may be missing.")
    PurchaseHistoryStatus.FAILED -> tr("تعذّر تحميل سجل المشتريات. قد لا تظهر بعض الفواتير.", "Couldn’t load purchase history. Some bills may be missing.")
    PurchaseHistoryStatus.COMPLETE -> null
}

@Composable
internal fun PurchaseHistoryNotice(state: TraderUiState, onRetry: () -> Unit) {
    if (!state.canViewPurchaseHistory) return
    val message = state.language.purchaseHistoryMessage(state.purchaseHistoryStatus) ?: return
    Row(
        modifier = Modifier.fillMaxWidth().testTag("purchase_history_notice"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(message, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        if (state.canRetryPurchaseHistory) {
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("retry_purchase_history")) {
                Text(state.language.tr("إعادة المحاولة", "Retry"))
            }
        }
    }
}

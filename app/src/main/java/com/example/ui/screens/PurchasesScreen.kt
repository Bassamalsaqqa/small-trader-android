package com.example.ui.screens

import com.example.ui.components.TraderFilter
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.TraderField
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.PurchaseBill
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.ListControls
import com.example.ui.components.ListHeader
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.SupplierFeedback
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.purchaseNotice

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
    onRetryPurchaseHistory: () -> Unit = {},
    listState: LazyListState = rememberLazyListState()
) {
    if (state.isScopeInvalidated || !state.currentSession.canManageSuppliers()) return
    if (!state.currentSession.canReadBills()) {
        if (state.restrictedPurchasePending) {
            StitchPrimaryButton(onClick = onNewPurchase) { Text(state.language.tr("مراجعة الشراء", "Review purchase")) }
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
            listState = listState,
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
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PurchasesListView(
    listState: LazyListState,
    state: TraderUiState,
    lang: AppLanguage,
    onNewPurchase: () -> Unit,
    onRetryPurchaseHistory: () -> Unit,
    onSelectBill: (PurchaseBill) -> Unit
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(PurchasesFilter.ALL) }

    val compactFilters = com.example.ui.components.compactDirectory()
    var filtersOpen by rememberSaveable { mutableStateOf(false) }
    var searchOffset by remember { mutableIntStateOf(0) }
    fun selectFilter(filter: PurchasesFilter) {
        selectedFilter = filter
        filtersOpen = false
        // Collapsing the chip grid can otherwise reset the list to the summary above search.
        if (compactFilters) listState.requestScrollToItem(0, searchOffset)
    }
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

    // Preserve the first match if supplier pages overlap.
    val suppliersById = remember(state.suppliers) { state.suppliers.asReversed().associateBy { it.id } }
    val displayedBills = remember(state.purchaseBills, suppliersById, searchQuery, selectedFilter) {
        val query = searchQuery.trim()
        state.purchaseBills.filter { bill ->
            if (!selectedFilter.matches(bill)) return@filter false
            if (query.isEmpty()) return@filter true

            val supplier = suppliersById[bill.supplierId]
            bill.itemsSummary.contains(query, ignoreCase = true) ||
                bill.billNumber.toString().contains(query) ||
                bill.date.contains(query) ||
                (supplier?.nameAr?.contains(query, ignoreCase = true) == true) ||
                (supplier?.nameEn?.contains(query, ignoreCase = true) == true) ||
                (supplier?.companyAr?.contains(query, ignoreCase = true) == true) ||
                (supplier?.companyEn?.contains(query, ignoreCase = true) == true)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("purchases_screen"),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ListControls(compact = compactFilters) {
            state.purchaseNotice()?.let { notice ->
                Text(
                    notice.text(lang),
                    color = if (notice.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("purchase_action_feedback")
                )
            }
            ListHeader(title = {
                Column {
                    Text(
                        text = lang.tr("فواتير الموردين", "Supplier bills"),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }) {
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
            } else androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val amountStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                val formatted = payables.mapValues { (currency, amount) ->
                    StitchBidiUtils.formatHumanMoney2dp(amount, currency, lang)
                }
                val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                val cellWidth = with(androidx.compose.ui.platform.LocalDensity.current) {
                    ((maxWidth - 8.dp) / 2 - 24.dp).toPx()
                }
                val stackMetrics = formatted.values.any {
                    measurer.measure(it, style = amountStyle, softWrap = false).size.width > cellWidth
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (stackMetrics) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Card 1: Awaiting goods receipt bottleneck
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (countAwaitingReceipt > 0) TraderTheme.financial.warningContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .weight(1f)
                            .semantics { selected = selectedFilter == PurchasesFilter.AWAITING_RECEIPT }
                            .clickable { selectFilter(PurchasesFilter.AWAITING_RECEIPT) }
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
                                text = purchaseBillCount(lang, countAwaitingReceipt),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (countAwaitingReceipt > 0) TraderTheme.financial.warning else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Card 2: Open supplier payables
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selectedFilter == PurchasesFilter.OPEN_PAYABLES) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .weight(1f)
                            .semantics { selected = selectedFilter == PurchasesFilter.OPEN_PAYABLES }
                            .clickable { selectFilter(PurchasesFilter.OPEN_PAYABLES) }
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
                                    text = formatted.getValue(currency),
                                    modifier = Modifier.fillMaxWidth(),
                                    style = amountStyle,
                                    color = if (amount.signum() > 0) TraderTheme.financial.warning else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            // Search Bar
            TraderField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { searchOffset = it.positionInParent().y.toInt().coerceAtLeast(0) }
                    .testTag("purchases_search_input"),
                singleLine = true,
                label = { Text(lang.tr("بحث المشتريات", "Find a purchase")) },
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
                        tint = androidx.compose.material3.LocalContentColor.current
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

            )

            fun filterLabel(filter: PurchasesFilter) = when (filter) {
                PurchasesFilter.ALL -> lang.tr("الكل", "All")
                PurchasesFilter.AWAITING_RECEIPT -> lang.tr("بانتظار الاستلام", "Awaiting Receipt")
                PurchasesFilter.OPEN_PAYABLES -> lang.tr("ذمم معلقة", "Open Payables")
                PurchasesFilter.UNPAID -> lang.tr("غير مدفوعة", "Unpaid")
                PurchasesFilter.PARTIALLY_PAID -> lang.tr("سداد جزئي", "Partially Paid")
                PurchasesFilter.RECEIVED -> lang.tr("مستلمة بالكامل", "Received")
                PurchasesFilter.TEXT_ONLY -> lang.tr("فواتير نصية", "Text-Only")
            } + countSuffix(filter)
            if (compactFilters) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { filtersOpen = !filtersOpen },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("purchase_filters")
                    ) {
                        val action = if (filtersOpen) lang.tr("إخفاء الفلاتر", "Hide filters") else lang.tr("تصفية", "Filter")
                        Text("$action · ${filterLabel(selectedFilter)}", Modifier.weight(1f, fill = false))
                        Icon(if (filtersOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
                    }
                    if (selectedFilter != PurchasesFilter.ALL) {
                        IconButton(onClick = { selectFilter(PurchasesFilter.ALL) },
                            modifier = Modifier.size(48.dp).testTag("clear_purchase_filter")) {
                            Icon(Icons.Default.Clear, lang.tr("مسح التصفية", "Clear filter"))
                        }
                    }
                }
            }
            if (!compactFilters || filtersOpen) FlowRow(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PurchasesFilter.entries.forEach { filter ->
                    if (filter != PurchasesFilter.TEXT_ONLY || countTextOnly > 0) {
                        TraderFilter(
                            selected = selectedFilter == filter,
                            onClick = { selectFilter(filter) },
                            label = { Text(filterLabel(filter)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("purchases_filter_${filter.name}")
                        )
                    }
                }
            }
        }


        // Scannable Bill Ledger List
        if (displayedBills.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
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
            }
        } else {
            items(displayedBills, key = { it.id }) { bill ->
                val supplier = suppliersById[bill.supplierId]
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
            ListHeader(title = {
                Row(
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
                            color = MaterialTheme.colorScheme.onSurface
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
            }) { alignment ->
                Column(horizontalAlignment = alignment) {
                    Text(
                        text = StitchBidiUtils.formatHumanMoney2dp(bill.totalExact, bill.currency, lang),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = bill.date,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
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
                        text = "\u2066${bill.billNumber.toString().removePrefix("#")}\u2069",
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
                        style = MaterialTheme.typography.bodySmall.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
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
                    fun amountLabel(amount: BigDecimal) =
                        StitchBidiUtils.formatHumanMoney2dp(amount, bill.currency, lang).let { label ->
                            if (bill.currency.isNullOrBlank()) label else label.replace(' ', '\u00A0')
                        }
                    val (financialText, financialTone) = when {
                        bill.remainingPayableExact.signum() == 0 && (bill.paidExact < bill.totalExact || bill.totalExact.signum() == 0) -> lang.tr("لا يوجد رصيد مستحق", "Nothing due") to StitchBadgeTone.SUCCESS
                        bill.remainingPayableExact <= BigDecimal.ZERO -> lang.tr("مدفوعة بالكامل", "Fully Paid") to StitchBadgeTone.SUCCESS
                        bill.paidExact > BigDecimal.ZERO -> lang.tr(
                            "سداد جزئي (مدفوع ${amountLabel(bill.paidExact)} • متبقي ${amountLabel(bill.remainingPayableExact)})",
                            "Partial (Paid ${amountLabel(bill.paidExact)} • Rem: ${amountLabel(bill.remainingPayableExact)})"
                        ) to StitchBadgeTone.WARNING
                        else -> lang.tr(
                            "غير مدفوعة (ذمة: ${amountLabel(bill.remainingPayableExact)})",
                            "Unpaid (Due: ${amountLabel(bill.remainingPayableExact)})"
                        ) to StitchBadgeTone.WARNING
                    }
                    StitchBadge(
                        text = financialText,
                        tone = financialTone,
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            }

            if (bill.isPosted) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    Text(lang.tr("تفاصيل الفاتورة", "Bill details"), style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary)
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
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
 * - Aligned financial summary with large-text stacking.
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
    if (!state.canViewPurchaseHistory || !bill.isPosted) return
    val party = supplier?.takeIf { it.id == bill.supplierId && state.currentSession.canManageSuppliers() }
    val canReadAccount = state.currentSession.canReadVendorBalances()
    val notice = state.purchaseNotice(bill.id)
    val receiptError = notice?.takeIf { it.action == SupplierFeedback.Action.RECEIPT && it.isError }?.text(lang)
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
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr),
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
            if (notice != null) {
                Text(
                    text = notice.text(lang),
                    color = if (notice.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("purchase_receipt_feedback")
                )
            }
            // 1. Supplier Profile Card
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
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
                                text = party?.name(lang) ?: lang.tr("بيانات المورّد غير متاحة", "Supplier details unavailable"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (!party?.company(lang).isNullOrBlank()) {
                                Text(
                                    text = party?.company(lang) ?: "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!party?.phone.isNullOrBlank()) {
                            Surface(
                                onClick = {
                                    val phone = party?.phone.orEmpty()
                                    if (phone.isNotBlank()) context.startActivity(android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", phone, null)))
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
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

                    if (canReadAccount) {
                        val balance = party?.netBalanceExact
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Text(
                            text = when {
                                balance == null -> lang.tr("رصيد المورّد غير متاح", "Balance unavailable")
                                balance.signum() < 0 -> lang.tr("لنا عند المورّد", "Our credit with supplier")
                                balance.signum() > 0 -> lang.tr("علينا للمورّد", "We owe the supplier")
                                else -> lang.tr("حساب المورّد مسدّد", "Supplier account settled")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (balance != null) {
                            Text(
                                text = StitchBidiUtils.formatHumanMoney2dp(balance.abs(), state.businessInfo.defaultCurrency, lang),
                                style = MaterialTheme.typography.titleMedium,
                                color = when {
                                    balance.signum() < 0 -> TraderTheme.financial.income
                                    balance.signum() > 0 -> TraderTheme.financial.warning
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }

            // 2. Financial Payable Section & 3-Column Bento Grid
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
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
                            bill.paidExact > BigDecimal.ZERO -> lang.tr("سداد جزئي", "Partial") to StitchBadgeTone.WARNING
                            else -> lang.tr("غير مدفوعة", "Unpaid") to StitchBadgeTone.WARNING
                        }
                        StitchBadge(text = pillText, tone = pillTone)
                    }

                    PostedBillAmounts(bill, lang)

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
                            }
                        }

                        if (canReview) {
                            bill.lines.forEachIndexed { index, line ->
                                if (bill.isReceived || line.isReceived) {
                                    StitchTonalButton(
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
                    StitchTonalButton(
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
                errorMessage = receiptError,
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
                errorMessage = receiptError,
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

internal fun purchaseBillCount(lang: AppLanguage, size: Int): String = when (size) {
    1 -> lang.tr("فاتورة واحدة", "1 bill")
    2 -> lang.tr("فاتورتان", "2 bills")
    else -> {
        val count = WesternFormatters.formatInt(size)
        lang.tr(if (size % 100 in 3..10) "$count فواتير" else "$count فاتورة", "$count bills")
    }
}

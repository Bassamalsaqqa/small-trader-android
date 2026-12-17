package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.PurchaseBill
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.SupplierPayment
import com.example.model.PaymentAllocationInput
import com.example.model.TraderScreen
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

private enum class SupplierBalanceFilter {
    ALL,
    PAYABLES,
    ADVANCES,
    SETTLED
}

/**
 * Native Supplier Directory & Accounts Payable Ledger Screen (سجل الموردين والذمم).
 *
 * Implements Stitch Design System (ST-33, ST-37, ST-38, ST-40 / DESIGN_LOCK.md):
 * 1. Role Protection: Only Owner/Manager can view or interact with suppliers. Cashier is
 *    immediately gated out.
 * 2. Truthful Directional Balances:
 *    - Supplier Payable (علينا للمورد): Warning pill `#A15C00` / `#FFF5DF`
 *    - Supplier Advance (لنا رصيد مقدم): Success pill `#14804A` / `#E8F5E9`
 *    - Settled: Success checkmark pill
 * 3. Separation of Concerns: Clear boundary between Financial Bills (debts & cash payments)
 *    and Physical Goods Receipts (GRN - stock addition).
 * 4. Microtype Safety & Spacing: 12sp floor, 12dp card radii, 10dp buttons, 48dp touch bounds.
 */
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
    onRetryRefresh: (() -> Unit)? = null
) {
    val createDraft = rememberSaveableStateHolder()
    val lang = state.language
    val canManageSuppliers = state.currentSession.canManageSuppliers()
    val readStatus = state.readStatusFor(TraderScreen.SUPPLIERS)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(SupplierBalanceFilter.ALL) }
    var isAddSupplierOpen by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(launchCreate) {
        if (launchCreate && canManageSuppliers) {
            onPrepareSupplierCreateDraft?.invoke()
            isAddSupplierOpen = true
            onLaunchConsumed()
        }
    }
    LaunchedEffect(isAddSupplierOpen) {
        if (isAddSupplierOpen) {
            onPrepareSupplierCreateDraft?.invoke()
        }
    }
    if (!canManageSuppliers) return

    val payablesCount = remember(state.suppliers) { state.suppliers.count { it.balanceOwedExact != null && it.balanceOwedExact > BigDecimal.ZERO } }
    val advancesCount = remember(state.suppliers) { state.suppliers.count { (it.advancesExact != null && it.advancesExact > BigDecimal.ZERO) || (it.balanceOwedExact != null && it.balanceOwedExact < BigDecimal.ZERO) } }
    val settledCount = remember(state.suppliers) { state.suppliers.count { (it.balanceOwedExact != null && it.balanceOwedExact.compareTo(BigDecimal.ZERO) == 0) && (it.advancesExact == null || it.advancesExact.compareTo(BigDecimal.ZERO) == 0) } }

    val filteredSuppliers = remember(state.suppliers, state.supplierSearchResults, state.supplierSearchQuery, searchQuery, selectedFilter) {
        val q = TraderUiState.normalizeForSearch(WesternFormatters.sanitizeWesternDigits(searchQuery.trim()))
        val sourceList = if (searchQuery.isNotBlank()) {
            if (state.supplierSearchQuery.trim().equals(searchQuery.trim(), ignoreCase = true)) {
                state.supplierSearchResults ?: emptyList()
            } else {
                emptyList()
            }
        } else {
            state.suppliers
        }
        sourceList.filter { s ->
            val matchesFilter = when (selectedFilter) {
                SupplierBalanceFilter.ALL -> true
                SupplierBalanceFilter.PAYABLES -> s.balanceOwedExact != null && s.balanceOwedExact > BigDecimal.ZERO
                SupplierBalanceFilter.ADVANCES -> (s.advancesExact != null && s.advancesExact > BigDecimal.ZERO) || (s.balanceOwedExact != null && s.balanceOwedExact < BigDecimal.ZERO)
                SupplierBalanceFilter.SETTLED -> s.balanceOwedExact != null && s.balanceOwedExact.compareTo(BigDecimal.ZERO) == 0 && (s.advancesExact == null || s.advancesExact.compareTo(BigDecimal.ZERO) == 0)
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true

            TraderUiState.normalizeForSearch(s.nameAr).contains(q) ||
                TraderUiState.normalizeForSearch(s.nameEn).contains(q) ||
                TraderUiState.normalizeForSearch(s.companyAr ?: "").contains(q) ||
                TraderUiState.normalizeForSearch(s.companyEn ?: "").contains(q) ||
                (s.code ?: "").lowercase().contains(q) ||
                (s.phone ?: "").replace("-", "").contains(q.replace("-", "")) ||
                (s.phone ?: "").contains(q)
        }
    }

    val feedbackMessage = lang.tr(
        state.lastSupplierActionMessageAr ?: "",
        state.lastSupplierActionMessageEn ?: ""
    ).takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("suppliers_screen")
    ) {
        // Sticky Summary, Search & Balance Filter Header
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Payables vs Prepayments Summary Strip + New Bill & New Supplier CTAs
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val dirCurrency = state.businessInfo.defaultCurrency
                    val payablesExact = state.totalSupplierPayablesExact
                    val advancesExact = state.totalSupplierAdvancesExact
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = lang.tr("علينا للموردين (ذمم)", "We Owe Suppliers"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = when {
                                    state.suppliersHasMore -> lang.tr("غير متاح (دليل جزئي)", "Unavailable (partial)")
                                    payablesExact == null -> lang.tr("غير متاح", "Unavailable")
                                    else -> StitchBidiUtils.formatHumanMoney2dp(payablesExact, dirCurrency, lang)
                                },
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = TraderTheme.financial.debit,
                                modifier = Modifier.testTag("total_supplier_payables_value")
                            )
                        }

                        Column {
                            Text(
                                text = lang.tr("لنا عند الموردين (مقدم)", "Supplier Advances"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = when {
                                    state.suppliersHasMore -> lang.tr("غير متاح (دليل جزئي)", "Unavailable (partial)")
                                    advancesExact == null -> lang.tr("غير متاح", "Unavailable")
                                    else -> StitchBidiUtils.formatHumanMoney2dp(advancesExact, dirCurrency, lang)
                                },
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = if (advancesExact != null && advancesExact > BigDecimal.ZERO) {
                                    TraderTheme.financial.income
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.testTag("total_supplier_advances_value")
                            )
                        }
                    }

                    if (canManageSuppliers) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (onSaveSupplierWithResult != null || onSaveSupplier != null) {
                                OutlinedButton(
                                    onClick = {
                                        onPrepareSupplierCreateDraft?.invoke()
                                        isAddSupplierOpen = true
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("add_supplier_button")
                                ) {
                                    Text(
                                        text = lang.tr("+ مورد", "+ Vendor"),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                    )
                                }
                            }
                            Button(
                                onClick = onOpenReceivePurchaseDialog,
                                enabled = state.currentSession.canRecordPurchase() || state.restrictedPurchasePending,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("record_purchase_bill_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (state.restrictedPurchasePending) lang.tr("الشراء السابق", "Previous purchase")
                                        else lang.tr("فاتورة شراء", "New Bill"),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }

                if (feedbackMessage != null) {
                    val isError = state.isSupplierActionError
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            TraderTheme.financial.incomeContainer
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isError) MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
                            else TraderTheme.financial.income.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("supplier_action_feedback_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                    modifier = Modifier.size(18.dp)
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

                // Instant Search by Supplier Name, Representative or Phone
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        onSearchSuppliers?.invoke(it)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("supplier_search_input"),
                    placeholder = {
                        Text(
                            text = lang.tr(
                                "ابحث باسم المورد، الشركة، أو رقم الهاتف...",
                                "Search by supplier name, company, or phone..."
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    searchQuery = ""
                                    onSearchSuppliers?.invoke("")
                                },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = lang.tr("مسح", "Clear"),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    )
                )

                // Balance Filter Chips (All / Payables / Advances / Settled)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            FilterChip(
                                selected = selectedFilter == SupplierBalanceFilter.ALL,
                                onClick = { selectedFilter = SupplierBalanceFilter.ALL },
                                label = {
                                    val countSuffix = if (state.suppliersHasMore) "+" else ""
                                    Text(
                                        text = lang.tr(
                                            "الكل (${WesternFormatters.formatInt(state.suppliers.size)}$countSuffix)",
                                            "All (${WesternFormatters.formatInt(state.suppliers.size)}$countSuffix)"
                                        ),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selectedFilter == SupplierBalanceFilter.ALL) FontWeight.Bold else FontWeight.Medium
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.testTag("supplier_filter_ALL")
                            )
                        }
                    }
                    item {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            FilterChip(
                                selected = selectedFilter == SupplierBalanceFilter.PAYABLES,
                                onClick = { selectedFilter = SupplierBalanceFilter.PAYABLES },
                                label = {
                                    Text(
                                        text = lang.tr(
                                            "علينا ذمة (${WesternFormatters.formatInt(payablesCount)})",
                                            "Payable (${WesternFormatters.formatInt(payablesCount)})"
                                        ),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selectedFilter == SupplierBalanceFilter.PAYABLES) FontWeight.Bold else FontWeight.Medium
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TraderTheme.financial.debit,
                                    selectedLabelColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier.testTag("supplier_filter_PAYABLES")
                            )
                        }
                    }
                    item {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            FilterChip(
                                selected = selectedFilter == SupplierBalanceFilter.ADVANCES,
                                onClick = { selectedFilter = SupplierBalanceFilter.ADVANCES },
                                label = {
                                    Text(
                                        text = lang.tr(
                                            "لنا رصيد مقدم (${WesternFormatters.formatInt(advancesCount)})",
                                            "Advance (${WesternFormatters.formatInt(advancesCount)})"
                                        ),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selectedFilter == SupplierBalanceFilter.ADVANCES) FontWeight.Bold else FontWeight.Medium
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = TraderTheme.financial.income,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier.testTag("supplier_filter_ADVANCES")
                            )
                        }
                    }
                    item {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.heightIn(min = 48.dp)) {
                            FilterChip(
                                selected = selectedFilter == SupplierBalanceFilter.SETTLED,
                                onClick = { selectedFilter = SupplierBalanceFilter.SETTLED },
                                label = {
                                    Text(
                                        text = lang.tr(
                                            "خالص (${WesternFormatters.formatInt(settledCount)})",
                                            "Settled (${WesternFormatters.formatInt(settledCount)})"
                                        ),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selectedFilter == SupplierBalanceFilter.SETTLED) FontWeight.Bold else FontWeight.Medium
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onSecondary
                                ),
                                modifier = Modifier.testTag("supplier_filter_SETTLED")
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

        val isDebouncingOrSearching = searchQuery.isNotBlank() && (
            state.isSearchingSuppliers || !state.supplierSearchQuery.trim().equals(searchQuery.trim(), ignoreCase = true)
        )

        if (isDebouncingOrSearching) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("supplier_search_progress"),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = lang.tr("جاري البحث في الموردين...", "Searching suppliers..."),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (searchQuery.isNotBlank() && state.supplierSearchError != null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = lang.tr(
                            "فشل البحث في الموردين: ${state.supplierSearchError}",
                            "Supplier search failed: ${state.supplierSearchError}"
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = { onSearchSuppliers?.invoke(searchQuery) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("supplier_search_retry_button")
                    ) {
                        Text(lang.tr("إعادة المحاولة", "Retry"))
                    }
                }
            }
        } else if (filteredSuppliers.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!state.currentSession.isDemoSession &&
                        searchQuery.isBlank() &&
                        selectedFilter == SupplierBalanceFilter.ALL &&
                        state.suppliers.isEmpty() &&
                        readStatus == ReadStatus.LOADING
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = lang.tr("جارٍ تحميل الموردين...", "Loading suppliers..."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (!state.currentSession.isDemoSession &&
                        searchQuery.isBlank() &&
                        selectedFilter == SupplierBalanceFilter.ALL &&
                        state.suppliers.isEmpty() &&
                        readStatus == ReadStatus.FAILED
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = lang.tr("تعذر تحديث الموردين من الخادم", "Could not refresh suppliers from server"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                        if (onRetryRefresh != null) {
                            OutlinedButton(
                                onClick = onRetryRefresh,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("suppliers_directory_retry_button")
                            ) {
                                Text(
                                    text = lang.tr("إعادة المحاولة", "Retry"),
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    } else {
                        Icon(
                            imageVector = Icons.Default.Store,
                            contentDescription = null,
                            modifier = Modifier.size(42.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Text(
                            text = if (searchQuery.isNotBlank() || selectedFilter != SupplierBalanceFilter.ALL) {
                                lang.tr("لا يوجد موردين مطابقين للبحث أو التصفية", "No matching suppliers found")
                            } else {
                                lang.tr("لا يوجد موردين مسجلين حالياً", "No registered suppliers yet")
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (searchQuery.isNotBlank() || selectedFilter != SupplierBalanceFilter.ALL) {
                            TextButton(
                                onClick = {
                                    searchQuery = ""
                                    onSearchSuppliers?.invoke("")
                                    selectedFilter = SupplierBalanceFilter.ALL
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(
                                    text = lang.tr("عرض كل الموردين", "Show All Suppliers"),
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("suppliers_directory_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filteredSuppliers, key = { it.id }) { supplier ->
                    SupplierDirectoryRow(
                        supplier = supplier,
                        lang = lang,
                        currency = state.businessInfo.defaultCurrency,
                        onClick = { onSupplierClick(supplier) }
                    )
                }
                if (searchQuery.isBlank() && state.suppliersHasMore) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .testTag("suppliers_has_more_indicator")
                        ) {
                            Text(
                                text = lang.tr(
                                    "يتم عرض أول 30 مورد • تتوفر نتائج إضافية عبر البحث",
                                    "Showing first 30 suppliers • Search to find additional suppliers"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }

    if (isAddSupplierOpen && (onSaveSupplierWithResult != null || onSaveSupplier != null)) {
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

/**
 * Calm compact supplier list row (ST-33 Stitch Specification).
 * Displays trade name, representative phone, directional balance pill, and detail click.
 */
@Composable
private fun SupplierDirectoryRow(
    supplier: Supplier,
    lang: AppLanguage,
    currency: String = "ILS",
    onClick: () -> Unit
) {
    val owedExact = supplier.balanceOwedExact
    val advExact = supplier.advancesExact
    val effectiveAdvanceExact: BigDecimal? = when {
        advExact != null && advExact > BigDecimal.ZERO -> advExact
        owedExact != null && owedExact < BigDecimal.ZERO -> owedExact.abs()
        else -> null
    }
    val hasAdvance = effectiveAdvanceExact != null
    val isPayableOwed = !hasAdvance && owedExact != null && owedExact > BigDecimal.ZERO

    val statusBadgeTone = when {
        hasAdvance -> StitchBadgeTone.SUCCESS
        isPayableOwed -> StitchBadgeTone.WARNING
        owedExact == null -> StitchBadgeTone.NEUTRAL
        else -> StitchBadgeTone.NEUTRAL
    }

    val statusLabel = when {
        hasAdvance -> "${lang.tr("لنا رصيد مقدم", "Store Advance")} ${StitchBidiUtils.formatHumanMoney2dp(effectiveAdvanceExact, currency, lang)}"
        isPayableOwed -> "${lang.tr("مستحق للمورد", "Owed to Supplier")} ${StitchBidiUtils.formatHumanMoney2dp(owedExact, currency, lang)}"
        owedExact == null -> lang.tr("الرصيد غير متاح", "Balance unavailable")
        else -> lang.tr("خالص", "Settled")
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("supplier_row_${supplier.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left/Start: Trade Name + LTR Phone + Company
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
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

                // Balance Directional Badge
                StitchBadge(
                    text = statusLabel,
                    tone = statusBadgeTone,
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Right/End: Action button indicator
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = lang.tr("التفاصيل", "Details"),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

/**
 * Supplier Detail Screen (ST-37 Specification).
 *
 * Implements Stitch ST-37 (Outstanding Payable 850.00 ₪) and ST-38 (Disburse 200.00 ₪):
 * - Outstanding payable display with clear "علينا للمورد" semantic
 * - Cash disbursement trigger from drawer funds (850 - 200 = 650 ₪)
 * - Clear separation between Financial Purchase Bills and Physical Goods Receipts (GRN)
 * - Dynamic SKU-linked GRN inspection without hardcoded values
 */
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
    onPrepareSupplierPaymentDraft: (() -> Unit)? = null
) {
    val paymentDraft = rememberSaveableStateHolder()
    val lang = state.language
    val supplier = state.selectedSupplierForDetail ?: return
    val canManageSuppliers = state.currentSession.canManageSuppliers()

    val bills = remember(state.purchaseBills, supplier.id) {
        state.purchaseBills.filter { it.supplierId == supplier.id }
    }
    val payments = remember(state.supplierPayments, supplier.id) {
        state.supplierPayments.filter { it.supplierId == supplier.id }
    }

    var isPayDialogOpen by rememberSaveable(supplier.id) { mutableStateOf(false) }
    LaunchedEffect(launchPayment, supplier.id) {
        if (launchPayment && canManageSuppliers) {
            isPayDialogOpen = true
            onLaunchConsumed()
        }
    }
    LaunchedEffect(isPayDialogOpen, supplier.id) {
        if (isPayDialogOpen && canManageSuppliers) {
            onPrepareSupplierPaymentDraft?.invoke()
            onLoadSupplierTargets?.invoke(supplier.id, true)
        }
    }
    if (!canManageSuppliers) return

    var isEditSupplierOpen by rememberSaveable(supplier.id) { mutableStateOf(false) }
    var isPurchaseReturnPreviewOpen by rememberSaveable(supplier.id) { mutableStateOf(false) }
    var activeBillForGrn by remember(supplier.id) { mutableStateOf<PurchaseBill?>(null) }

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

                        Text(
                            text = lang.tr(
                                "ذمم دائنة واجبة السداد من صندوق المحل لصالح المورد.",
                                "Monetary obligation payable from shop cash drawer."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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
                    Button(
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
                            text = lang.tr("صرف ودفع دفعة للمورد", "Pay Supplier"),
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
                    if (onSaveSupplier != null) {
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
                    StitchBadge(
                        text = "${WesternFormatters.formatInt(bills.size)} ${lang.tr("فاتورة", "bills")}",
                        tone = StitchBadgeTone.NEUTRAL,
                        shape = RoundedCornerShape(6.dp)
                    )
                }
            }

            if (bills.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lang.tr(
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
                        canReceiveStock = canManageSuppliers && (onConfirmGoodsReceiptResult != null || onConfirmGoodsReceipt != null),
                        onOpenReceiveGoodsDialog = { activeBillForGrn = bill }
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

    if (isEditSupplierOpen && (onSaveSupplierWithResult != null || onSaveSupplier != null)) {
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

    // Physical Goods Receipt (GRN) Dialog
    if (activeBillForGrn != null && (onConfirmGoodsReceiptWithResult != null || onConfirmGoodsReceiptResult != null || onConfirmGoodsReceipt != null)) {
        val currentGrnBill = activeBillForGrn!!
        PhysicalGoodsReceiptDialog(
            bill = currentGrnBill,
            products = state.products,
            lang = lang,
            onDismiss = { activeBillForGrn = null },
            onConfirmGrnResult = { operationId, productId, receivedQty, batchNote, lineId ->
                if (onConfirmGoodsReceiptResult != null) {
                    val res = onConfirmGoodsReceiptResult(currentGrnBill.id, productId, receivedQty, batchNote, operationId, lineId)
                    if (res.isSuccess) {
                        activeBillForGrn = null
                    }
                    res
                } else {
                    val ok = onConfirmGoodsReceipt!!(currentGrnBill.id, productId, receivedQty, batchNote)
                    if (ok) {
                        activeBillForGrn = null
                        Result.success(
                            StockMovement(
                                id = "sm_grn",
                                productId = productId,
                                date = "today",
                                delta = receivedQty,
                                reasonAr = batchNote,
                                reasonEn = batchNote,
                                resultingStock = 0
                            )
                        )
                    } else {
                        Result.failure(Exception(state.supplierActionMessage(lang).ifBlank { "Goods receipt failed" }))
                    }
                }
            },
            onConfirmGrnExactWithResult = if (onConfirmGoodsReceiptWithResult != null) {
                { operationId, productId, receivedQty, batchNote, lineId, onComplete ->
                    onConfirmGoodsReceiptWithResult(currentGrnBill.id, productId, receivedQty, batchNote, operationId, lineId) { res ->
                        if (res.isSuccess) {
                            activeBillForGrn = null
                        }
                        onComplete(res)
                    }
                }
            } else null,
            errorMessage = if (state.isSupplierActionError) state.supplierActionMessage(lang) else null
        )
    }

    // Supplier Cash Disbursement Dialog (ST-38 Specification: 850 - 200 = 650 ₪)
    if (isPayDialogOpen && canManageSuppliers) {
        paymentDraft.SaveableStateProvider("payment_${supplier.id}_${state.supplierPayments.size}") {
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

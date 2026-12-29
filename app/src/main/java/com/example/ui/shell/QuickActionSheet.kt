package com.example.ui.shell

import com.example.ui.components.TraderDialog
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.TraderField
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.PartySearch
import com.example.ui.screens.PartySearchContinuation
import com.example.model.Customer
import com.example.model.Supplier
import com.example.model.TraderScreen
import com.example.ui.components.StitchBidiUtils
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.canOpen
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickActionSheet(
    state: TraderUiState,
    onDismiss: () -> Unit,
    onAction: (MerchantAction) -> Unit
) {
    val lang = state.language
    val session = state.currentSession
    val actions = MerchantAction.entries.filter {
        !state.isScopeInvalidated && it.canOpen(session) && !(it == MerchantAction.CUSTOMER && state.customerCreationDenied)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small)
                .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(lang.tr("إجراء سريع", "Quick action"), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = lang.tr("إغلاق", "Close"))
                }
            }
            val assistant = com.example.ui.assistant.LocalAssistant.current
            if (assistant != null && !state.isScopeInvalidated) {
                TextButton(onClick = { onDismiss(); assistant(lang, state.isDarkTheme, null) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(lang.tr("مساعد التاجر", "Merchant assistant"))
                }
            }
            if (actions.isEmpty()) {
                Text(lang.tr("لا توجد إجراءات متاحة لحسابك.", "No actions available for this account."))
            }
            actions.forEach { action ->
                val (title, icon) = when (action) {
                    MerchantAction.SALE -> lang.tr("بيع جديد", "New sale") to Icons.Default.ShoppingCart
                    MerchantAction.PURCHASE -> lang.tr("شراء جديد", "New purchase") to Icons.AutoMirrored.Filled.ReceiptLong
                    MerchantAction.COLLECT -> lang.tr("قبض من زبون", "Receive customer payment") to Icons.Default.Payments
                    MerchantAction.PAY -> lang.tr("دفع لمورد", "Pay supplier") to Icons.Default.AccountBalanceWallet
                    MerchantAction.PRODUCT -> lang.tr("صنف جديد", "New product") to Icons.Default.Inventory2
                    MerchantAction.CUSTOMER -> lang.tr("زبون جديد", "New customer") to Icons.Default.PersonAdd
                    MerchantAction.SUPPLIER -> lang.tr("مورد جديد", "New supplier") to Icons.Default.LocalShipping
                    MerchantAction.EXPENSE -> lang.tr("مصروف جديد", "New expense") to Icons.Default.Receipt
                }
                val primary = action == MerchantAction.SALE
                Surface(
                    onClick = { onAction(action) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("quick_${action.name.lowercase()}"),
                    shape = MaterialTheme.shapes.medium,
                    color = if (primary) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                ) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null,
                            modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun QuickPartyPickerDialog(
    state: TraderUiState,
    action: MerchantAction,
    onDismiss: () -> Unit,
    onSearchCustomers: (String) -> Unit,
    onSearchSuppliers: (String) -> Unit,
    onSelectCustomer: (Customer) -> Unit,
    onSelectSupplier: (Supplier) -> Unit,
    onCreateCustomer: (() -> Unit)? = null,
    onCreateSupplier: (() -> Unit)? = null,
    onRetryDirectory: (() -> Unit)? = null,
    onLoadMoreCustomers: (() -> Unit)? = null
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val currency = state.businessInfo.defaultCurrency
    val isCollect = action == MerchantAction.COLLECT
    val isDemo = state.currentSession.isDemoSession
    var localQuery by rememberSaveable(action, state.currentSession.id) {
        mutableStateOf(if (isCollect) state.customerSearchQuery else state.supplierSearchQuery)
    }

    val trimmedQuery = localQuery.trim()
    val search = remember(trimmedQuery) { PartySearch(trimmedQuery) }
    val activeServerQuery = if (isCollect) state.customerSearchQuery else state.supplierSearchQuery
    val current = activeServerQuery.trim().equals(trimmedQuery, ignoreCase = true)
    val searchError = if (!current) null else if (isCollect) state.customerSearchError else state.supplierSearchError
    val pending = if (isCollect) state.isSearchingCustomers else state.isSearchingSuppliers
    val isSearching = !state.isScopeInvalidated && trimmedQuery.isNotEmpty() && (pending || (!isDemo && !current))
    val directoryStatus = state.readStatusFor(if (isCollect) TraderScreen.CUSTOMERS else TraderScreen.SUPPLIERS)
    val hasMoreDirectory = if (isCollect) state.customersHasMore else state.suppliersHasMore
    val customers = when {
        !isCollect || !state.currentSession.canReadCustomers() || state.isScopeInvalidated -> emptyList()
        trimmedQuery.isEmpty() -> state.customers
        isSearching || searchError != null -> emptyList()
        current && state.customerSearchResults != null -> state.customerSearchResults
        isDemo -> state.customers.filter(search::matches)
        else -> emptyList()
    }
    val suppliers = when {
        isCollect || !state.currentSession.canManageSuppliers() || state.isScopeInvalidated -> emptyList()
        trimmedQuery.isEmpty() -> state.suppliers
        isSearching || searchError != null -> emptyList()
        current && state.supplierSearchResults != null -> state.supplierSearchResults
        isDemo -> state.suppliers.filter(search::matches)
        else -> emptyList()
    }

    val retrySearch: () -> Unit = {
        if (isCollect) onSearchCustomers(localQuery) else onSearchSuppliers(localQuery)
    }

    TraderDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isCollect) {
                    lang.tr("قبض من زبون — اختر الحساب", "Receive Payment — Choose Customer")
                } else {
                    lang.tr("دفع لمورد — اختر الحساب", "Pay Supplier — Choose Account")
                },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TraderField(
                    value = localQuery,
                    onValueChange = { next ->
                        localQuery = next
                        if (isCollect) onSearchCustomers(next) else onSearchSuppliers(next)
                    },
                    singleLine = true,
                    label = { Text(lang.tr("البحث", "Search")) },
                    placeholder = {
                        Text(
                            text = lang.tr(
                                "ابحث بالاسم، رقم الهاتف، أو الكود...",
                                "Search by name, phone, or code..."
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = androidx.compose.material3.LocalContentColor.current,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (isSearching || localQuery.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isSearching) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp)
                                            .size(18.dp)
                                            .testTag("quick_party_search_progress"),
                                        strokeWidth = 2.dp,
                                        color = androidx.compose.material3.LocalContentColor.current
                                    )
                                }
                                if (localQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            localQuery = ""
                                            if (isCollect) onSearchCustomers("") else onSearchSuppliers("")
                                        },
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = lang.tr("مسح", "Clear"),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("quick_party_search_input")
                )

                if (trimmedQuery.isBlank() && hasMoreDirectory && !isDemo) {
                    Text(
                        text = lang.tr(
                            "هذه قائمة جزئية. ابحث بالاسم أو الهاتف أو الرمز.",
                            "Partial list. Search by name, phone or code."
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val isListEmpty = if (isCollect) customers.isEmpty() else suppliers.isEmpty()
                val baseListEmpty = if (isCollect) state.customers.isEmpty() else state.suppliers.isEmpty()

                if (state.isScopeInvalidated) {
                    Text(
                        text = lang.tr("انتهت صلاحية الجلسة أو تغير نطاق الشركة", "Session expired or company scope changed"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp)
                    )
                } else if (trimmedQuery.isBlank() && baseListEmpty && !isDemo && directoryStatus == ReadStatus.LOADING) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = lang.tr("جارٍ تحميل الحسابات...", "Loading accounts..."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (trimmedQuery.isBlank() && baseListEmpty && !isDemo && directoryStatus == ReadStatus.FAILED) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = lang.tr("تعذر تحميل قائمة الحسابات من الخادم", "Could not load accounts from server"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                        if (onRetryDirectory != null) {
                            StitchTonalButton(
                                onClick = onRetryDirectory,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("quick_party_directory_retry")
                            ) {
                                Text(lang.tr("إعادة المحاولة", "Retry"))
                            }
                        }
                    }
                } else if (!isSearching && trimmedQuery.isNotBlank() && searchError != null && isListEmpty) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = lang.tr("تعذر البحث عن الحسابات", "Account search failed"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center
                        )
                        StitchTonalButton(
                            onClick = retrySearch,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("quick_party_search_retry")
                        ) {
                            Text(lang.tr("إعادة المحاولة", "Retry"))
                        }
                    }
                } else if (isSearching && isListEmpty) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = lang.tr("جاري البحث في الحسابات...", "Searching accounts..."),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (isListEmpty) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = when {
                                trimmedQuery.isNotBlank() -> lang.tr("لا توجد حسابات مطابقة للبحث", "No accounts match this search")
                                isCollect -> lang.tr("لا يوجد زبائن مسجلون", "No registered customers")
                                else -> lang.tr("لا يوجد موردون مسجلون", "No registered suppliers")
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (trimmedQuery.isBlank() && isCollect && onCreateCustomer != null) {
                            TextButton(
                                onClick = onCreateCustomer,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(lang.tr("إضافة زبون جديد", "Add new customer"))
                            }
                        } else if (trimmedQuery.isBlank() && !isCollect && onCreateSupplier != null) {
                            TextButton(
                                onClick = onCreateSupplier,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(lang.tr("إضافة مورد جديد", "Add new supplier"))
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isCollect) {
                            items(customers, key = { it.id }) { customer ->
                                val bal = customer.balanceExact
                                val balText = StitchBidiUtils.formatHumanMoney2dp(bal, currency, lang)
                                val balColor = when {
                                    bal == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    bal > BigDecimal.ZERO -> financial.debit
                                    bal < BigDecimal.ZERO -> financial.income
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                val subParts = buildList {
                                    customer.phone?.takeIf { it.isNotBlank() }?.let { add("\u2066$it\u2069") }
                                    customer.address(lang).takeIf { it.isNotBlank() }?.let { add(it) }
                                    if (customer.code.isNullOrBlank()) {
                                        add("\u2066#${customer.id.takeLast(6)}\u2069")
                                    }
                                }.joinToString(" • ")
                                QuickPartyRow(
                                    id = customer.id,
                                    name = customer.name(lang),
                                    code = customer.code,
                                    subtitle = subParts,
                                    balanceText = balText,
                                    balanceColor = balColor,
                                    onClick = { onSelectCustomer(customer) }
                                )
                            }
                        } else {
                            items(suppliers, key = { it.id }) { supplier ->
                                val effectiveBal = supplier.netBalanceExact.takeIf { state.currentSession.canReadVendorBalances() }
                                val balText = when {
                                    effectiveBal == null -> lang.tr("غير متاح", "Unavailable")
                                    effectiveBal.signum() < 0 -> lang.tr("لنا ", "Our credit ") +
                                        StitchBidiUtils.formatHumanMoney2dp(effectiveBal.abs(), currency, lang)
                                    effectiveBal.signum() > 0 -> lang.tr("علينا ", "We owe ") +
                                        StitchBidiUtils.formatHumanMoney2dp(effectiveBal, currency, lang)
                                    else -> lang.tr("خالص", "Settled")
                                }
                                val balColor = when {
                                    effectiveBal == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    effectiveBal > BigDecimal.ZERO -> financial.warning
                                    effectiveBal < BigDecimal.ZERO -> financial.income
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                val subParts = buildList {
                                    supplier.phone?.takeIf { it.isNotBlank() }?.let { add("\u2066$it\u2069") }
                                    supplier.company(lang).takeIf { it.isNotBlank() }?.let { add(it) }
                                    if (supplier.code.isNullOrBlank()) {
                                        add("\u2066#${supplier.id.takeLast(6)}\u2069")
                                    }
                                }.joinToString(" • ")
                                QuickPartyRow(
                                    id = supplier.id,
                                    name = supplier.name(lang),
                                    code = supplier.code,
                                    subtitle = subParts,
                                    balanceText = balText,
                                    balanceColor = balColor,
                                    onClick = { onSelectSupplier(supplier) }
                                )
                            }
                        }
                        if (trimmedQuery.isNotBlank()) item {
                            PartySearchContinuation(state, isCollect, onLoadMoreCustomers)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

@Composable
private fun QuickPartyRow(
    id: String,
    name: String,
    code: String?,
    subtitle: String,
    balanceText: String,
    balanceColor: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag("quick_party_option_$id")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!code.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = code,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = balanceText,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    fontFamily = MonoFontFamily
                ),
                color = balanceColor
            )
        }
    }
}

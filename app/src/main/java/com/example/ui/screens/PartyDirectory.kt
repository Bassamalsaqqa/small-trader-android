package com.example.ui.screens

import com.example.ui.components.TraderFilter
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.SearchPaper
import com.example.ui.components.TraderField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.data.PartySearch
import com.example.model.AppLanguage
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchBadge
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal

internal data class DirectoryContact<T>(
    val party: T,
    val id: String,
    val name: String,
    val phone: String?,
    val detail: String?,
    val code: String?,
    val balance: BigDecimal?,
    val aliases: List<String?>
)

/** Keep the account reference visible while long names and addresses scroll with the ledger. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartyReferenceBar(
    reference: String, phone: String?, lang: AppLanguage, onBack: (() -> Unit)?
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, lang.tr("رجوع", "Back"), tint = MaterialTheme.colorScheme.primary)
                }
            }
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = MonoFontFamily, fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Ltr
                )
                Text(reference, Modifier.testTag("party_reference"), style = style)
                if (!phone.isNullOrBlank()) {
                    Text(phone, Modifier.testTag("party_phone"), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun PartyIdentity(name: String, detail: String) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (detail.isNotBlank() && detail != name) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartyLedgerHeading(title: String, count: String?) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface
        )
        if (count != null) StitchBadge(count, shape = RoundedCornerShape(6.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PartyActions(content: @Composable RowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        FlowRow(
            Modifier.fillMaxWidth(),
            maxItemsInEachRow = if (maxWidth < 272.dp * LocalDensity.current.fontScale) 1 else 2,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) { content() }
    }
}

internal fun partyReference(id: String, code: String?, phone: String? = null, demo: Boolean = false): String = listOfNotNull(
    "\u2066${code?.takeIf { it.isNotBlank() } ?: "#${if (demo) id else id.takeLast(6)}"}\u2069",
    phone?.takeIf { it.isNotBlank() }?.let { "\u2066${WesternFormatters.sanitizeWesternDigits(it)}\u2069" }
).joinToString(" · ")

@Composable
internal fun PartySearchContinuation(state: TraderUiState, customer: Boolean, onMore: (() -> Unit)?) {
    val lang = state.language
    if (customer && state.customerSearchHasMore && state.customerSearchNextCursor != null && onMore != null) {
        TextButton(
            onClick = onMore, enabled = !state.isLoadingMoreCustomers,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("more_customer_matches")
        ) {
            Text(if (state.isLoadingMoreCustomers) lang.tr("جارٍ البحث…", "Searching…")
                else lang.tr("عرض المزيد من الزبائن", "Show more customers"))
        }
    } else if (if (customer) state.customerSearchHasMore else state.supplierSearchHasMore) {
        Text(
            lang.tr("هناك نتائج أخرى. أضف جزءًا من الاسم أو الرقم.", "More matches available. Enter more of the name or number."),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

private enum class BalanceGroup(val sign: Int?) { ALL(null), DUE(1), CREDIT(-1), SETTLED(0) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> PartyDirectory(
    party: TradeParty,
    state: TraderUiState,
    status: ReadStatus?,
    contacts: List<DirectoryContact<T>>,
    results: List<DirectoryContact<T>>?,
    serverQuery: String,
    searching: Boolean,
    searchFailed: Boolean,
    partial: Boolean,
    canReadBalance: Boolean,
    feedback: String?,
    onOpen: (T) -> Unit,
    onSearch: ((String) -> Unit)?,
    onRetry: (() -> Unit)?,
    onDismiss: (() -> Unit)?,
    onCreate: (() -> Unit)?,
    onCollect: ((T) -> Unit)? = null,
    onBill: (() -> Unit)? = null,
    onVerify: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null
) {
    val lang = state.language
    val tag = party.tag
    val customer = party == TradeParty.Customer
    val currency = state.businessInfo.defaultCurrency
    val list = rememberLazyListState()
    val focus = LocalFocusManager.current
    var query by rememberSaveable(tag, state.currentSession.id) { mutableStateOf(serverQuery) }
    var selected by rememberSaveable(tag, canReadBalance) { mutableStateOf(BalanceGroup.ALL) }
    val remote = onSearch != null && query.isNotBlank()
    val current = serverQuery.trim().equals(query.trim(), ignoreCase = true)
    val loading = remote && (searching || !current)
    val failed = remote && current && searchFailed
    val filter = if (canReadBalance) selected else BalanceGroup.ALL
    val filtered = filter != BalanceGroup.ALL || query.isNotBlank()
    val showTotals = canReadBalance && !filtered && (!customer || state.currentSession.canViewReports())
    val matches = remember(contacts, query, remote, results, loading, failed) {
        when {
            loading || failed -> emptyList()
            remote -> results.orEmpty()
            query.isBlank() -> contacts
            else -> {
                val search = PartySearch(query)
                contacts.filter { search.matches(it.phone, it.code, it.aliases) }
            }
        }
    }
    val rows = remember(matches, filter) {
        if (filter == BalanceGroup.ALL) matches else matches.filter { it.balance?.signum() == filter.sign }
    }
    // The bill picker borrows supplier search. Restore the directory query only after it closes.
    val billOpen = !customer && state.isReceivePurchaseDialogOpen
    LaunchedEffect(state.pendingAction, state.currentSession.id, billOpen) {
        if (!billOpen && !state.isScopeInvalidated && state.pendingAction == null && remote && !current) {
            onSearch?.invoke(query)
        }
    }
    fun search(value: String) {
        query = value
        onSearch?.invoke(value)
        list.requestScrollToItem(0)
    }
    val header: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchPaper {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TraderField(
                        value = query, onValueChange = ::search, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                        modifier = Modifier.weight(1f).testTag("${tag}_search_input"),
                        label = { Text(lang.tr("الاسم أو الهاتف", "Name or phone")) },
                        placeholder = { Text(lang.tr("ابحث", "Search")) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else ({
                            IconButton(onClick = { search("") }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Default.Close, lang.tr("مسح البحث", "Clear search"))
                            }
                        }),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
                    )
                    if (onCreate != null) {
                        FilledIconButton(onClick = onCreate, modifier = Modifier.size(48.dp).testTag("add_${tag}_button")) {
                            Icon(Icons.Default.Add, if (customer) lang.tr("إضافة زبون", "Add customer")
                                else lang.tr("إضافة مورد", "Add supplier"))
                        }
                    }
                }
            }
            if (canReadBalance) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (group in BalanceGroup.entries) {
                    val suffix = when (group) {
                        BalanceGroup.ALL -> "ALL"
                        BalanceGroup.DUE -> if (customer) "DEBTORS" else "PAYABLES"
                        BalanceGroup.CREDIT -> if (customer) "ADVANCE" else "ADVANCES"
                        BalanceGroup.SETTLED -> "SETTLED"
                    }
                    val label = when (group) {
                        BalanceGroup.ALL -> lang.tr("الكل", "All")
                        BalanceGroup.DUE -> if (customer) lang.tr("عليهم", "Owe us") else lang.tr("علينا", "We owe")
                        BalanceGroup.CREDIT -> if (customer) lang.tr("لهم رصيد", "In credit") else lang.tr("لنا رصيد", "Prepaid")
                        BalanceGroup.SETTLED -> lang.tr("خالص", "Settled")
                    }
                    TraderFilter(
                        selected = group == filter, label = { Text(label) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("${tag}_filter_$suffix"),
                        onClick = { selected = group; list.requestScrollToItem(0) }
                    )
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().testTag("${tag}s_screen")) {
        // Keep search nearby on ordinary phones. At large type or with a keyboard, let the entire header scroll away.
        val scrollingHeader = LocalDensity.current.fontScale > 1.3f || maxHeight < 420.dp
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            if (!scrollingHeader) header()
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxWidth().weight(1f).testTag("${tag}s_directory_list"),
                contentPadding = PaddingValues(top = 6.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (scrollingHeader) item(key = "directory:search") { header() }
                if (!feedback.isNullOrBlank()) item(key = "directory:feedback") {
                    Row(Modifier.fillMaxWidth().testTag("${tag}_action_feedback_banner"),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(feedback, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodyMedium)
                        if (onDismiss != null) IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, lang.tr("إغلاق", "Dismiss"))
                        }
                    }
                }
                if (onVerify != null) item(key = "directory:verify") {
                    val busy = if (customer) state.isCustomerPaymentSubmitting else state.isSupplierPaymentSubmitting
                    StitchTonalButton(onClick = onVerify, enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("${tag}_verify_pending")) {
                        Text(if (busy) lang.tr("جارٍ التحقق…", "Checking…")
                            else lang.tr("تحقّق من الدفعة المعلّقة", "Verify pending payment"))
                    }
                }
                if (onBill != null) item(key = "directory:bill") {
                    StitchTonalButton(onClick = onBill, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .testTag("record_purchase_bill_button")) {
                        Text(if (state.restrictedPurchasePending) lang.tr("الشراء السابق", "Previous purchase")
                            else lang.tr("فاتورة شراء", "New bill"))
                    }
                }
                if (showTotals && contacts.isNotEmpty()) item(key = "directory:totals") {
                    DirectoryBalances(party, state, partial)
                }
                val refreshing = !remote && status == ReadStatus.LOADING
                val refreshFailed = !remote && status == ReadStatus.FAILED
                if (loading || refreshing) item(key = "directory:loading") {
                    LinearProgressIndicator(Modifier.fillMaxWidth().testTag(
                        if (loading) "${tag}_search_progress" else "${tag}_directory_progress"
                    ))
                }
                if (failed || refreshFailed) item(key = "directory:retry") {
                    Column {
                        Text(
                            if (failed) lang.tr("تعذر البحث الآن.", "Search unavailable.")
                            else if (customer) lang.tr("تعذّر تحديث الزبائن.", "Couldn’t refresh customers.")
                            else lang.tr("تعذّر تحديث الموردين.", "Couldn’t refresh suppliers."),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error
                        )
                        val retry = if (failed) ({ onSearch?.invoke(query); Unit }) else onRetry
                        if (retry != null) TextButton(onClick = retry, modifier = Modifier.testTag(
                            if (failed) "${tag}_search_retry_button" else "${tag}s_directory_retry_button"
                        )) { Text(lang.tr("إعادة المحاولة", "Retry")) }
                    }
                }
                if (!loading && !failed) {
                    items(rows, key = { it.id }) { contact ->
                        ContactRow(contact, party, lang, currency, state.currentSession.isDemoSession, canReadBalance, onOpen, onCollect)
                    }
                    if (rows.isEmpty() && !refreshing && !refreshFailed) item(key = "directory:none") {
                        Column(Modifier.testTag("${tag}_zero_results")) {
                            Text(when {
                                filtered -> lang.tr("لا توجد نتائج مطابقة.", "No matches.")
                                customer -> lang.tr("لا يوجد زبائن بعد.", "No customers yet.")
                                else -> lang.tr("لا يوجد موردون بعد.", "No suppliers yet.")
                            })
                            if (filtered) TextButton(onClick = { selected = BalanceGroup.ALL; search("") }) {
                                Text(lang.tr("عرض الكل", "Show all"))
                            }
                        }
                    }
                    if (remote) item(key = "directory:next") {
                        PartySearchContinuation(state, customer, onMore)
                    }
                    if (partial && query.isBlank()) item(key = "directory:more") {
                        Text(lang.tr("هذه قائمة جزئية. ابحث بالاسم أو الهاتف للعثور على بقية الأسماء.",
                            "This list is partial. Search by name or phone to find others."),
                            Modifier.testTag("${tag}s_has_more_indicator"), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun DirectoryBalances(party: TradeParty, state: TraderUiState, partial: Boolean) {
    val lang = state.language
    val customer = party == TradeParty.Customer
    val due = if (customer) state.totalCustomerDebtsExact else state.totalSupplierPayablesExact
    val prepaid = if (customer) state.totalCustomerAdvancesExact else state.totalSupplierAdvancesExact
    val wideText = LocalDensity.current.fontScale > 1.3f
    val figures: @Composable (Modifier) -> Unit = { size ->
        fun formatted(amount: BigDecimal?): String = when {
            partial -> lang.tr("غير متاح (قائمة جزئية)", "Unavailable (partial)")
            amount == null -> lang.tr("غير متاح", "Unavailable")
            else -> StitchBidiUtils.formatHumanMoney2dp(amount, state.businessInfo.defaultCurrency, lang)
        }
        Column(size) {
            Text(if (customer) lang.tr("لنا عند الزبائن", "Customers owe us") else lang.tr("علينا للموردين", "We owe suppliers"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatted(due), Modifier.testTag(if (customer) "total_customer_debts_value" else "total_supplier_payables_value"),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Column(size) {
            Text(if (customer) lang.tr("رصيد للزبائن", "Customer credit") else lang.tr("لنا عند الموردين", "Supplier credit"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatted(prepaid), Modifier.testTag("total_${party.tag}_advances_value"),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
    if (wideText) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { figures(Modifier.fillMaxWidth()) }
    else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { figures(Modifier.weight(1f)) }
}

@Composable
private fun <T> ContactRow(
    contact: DirectoryContact<T>,
    party: TradeParty,
    lang: AppLanguage,
    currency: String,
    demo: Boolean,
    canReadBalance: Boolean,
    onOpen: (T) -> Unit,
    onCollect: ((T) -> Unit)?
) {
    val customer = party == TradeParty.Customer
    val balance = contact.balance
    val collect = if (customer && balance != null && balance.signum() > 0) onCollect else null
    val large = LocalDensity.current.fontScale > 1.3f
    val details = listOfNotNull(
        partyReference(contact.id, contact.code, contact.phone, demo),
        contact.detail?.takeIf(String::isNotBlank)
    ).joinToString(" · ")
    Surface(onClick = { onOpen(contact.party) }, color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().testTag("${party.tag}_row_${contact.id}")) {
        val identity: @Composable (Modifier) -> Unit = { width ->
            Column(width, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(contact.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (canReadBalance) {
                    val amount = balance?.let { StitchBidiUtils.formatHumanMoney2dp(it.abs(), currency, lang) }
                    val label = when {
                        balance == null -> lang.tr("الرصيد غير متاح", "Balance unavailable")
                        balance.signum() == 0 -> lang.tr("خالص", "Settled")
                        balance.signum() > 0 && customer -> lang.tr("عليه: $amount", "Owes: $amount")
                        balance.signum() > 0 -> lang.tr("علينا للمورد $amount", "Owed to supplier $amount")
                        customer -> lang.tr("له رصيد مقدم $amount", "In credit $amount")
                        else -> lang.tr("لنا رصيد مقدم $amount", "Store advance $amount")
                    }
                    val tone = when (balance?.signum()) {
                        1 -> if (customer) TraderTheme.financial.debit else TraderTheme.financial.warning
                        -1 -> TraderTheme.financial.income
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = tone)
                }
            }
        }
        val action: @Composable () -> Unit = {
            if (collect != null) StitchTonalButton(onClick = { collect(contact.party) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("quick_collect_${contact.id}")) {
                Text(lang.tr("قبض دفعة", "Collect"))
            }
        }
        val padding = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        if (large) Column(padding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            identity(Modifier.fillMaxWidth())
            action()
        } else Row(padding, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            identity(Modifier.weight(1f))
            action()
        }
    }
}

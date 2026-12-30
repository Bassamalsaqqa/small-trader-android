package com.example.ui.screens

import com.example.ui.components.DetailLine
import com.example.ui.components.ListHeader
import com.example.ui.components.TraderFilter
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.SearchPaper
import com.example.ui.components.TraderField
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.example.ui.theme.TraderTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.InvoicePaymentStatus
import com.example.model.InvoiceRecord
import com.example.model.TraderScreen
import com.example.model.WesternFormatters
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.ui.components.AmountLine
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal

internal enum class InvoiceFilter(val ar: String, val en: String) {
    ALL("الكل", "All"), PAID("مدفوعة", "Paid"), PARTIAL("دفع جزئي", "Partial"),
    CREDIT("آجلة", "On credit"), SETTLED("مسوّاة", "Settled")
}

/** Kept only in the active workspace, including while reviewing an invoice. */
internal class InvoiceHistoryControls {
    var query by mutableStateOf("")
    var filter by mutableStateOf(InvoiceFilter.ALL)
    val scroll = LazyListState()
    // Store an identity, never a customer name or a copy of the document.
    var openedId: String? = null
    var openedIndex = 0
    fun select(value: InvoiceFilter, text: String = query) {
        openedId = null
        filter = value
        query = text
        scroll.requestScrollToItem(0)
    }
}

private fun InvoiceRecord.posted(demo: Boolean): Boolean =
    serverLifecycleStatus == "posted" ||
        (demo && serverLifecycleStatus == null && serverInvoiceUlid == null && outboxStatus == null && localReceiptNumber == null)

private fun InvoiceRecord.filterGroup(): InvoiceFilter = when (paymentStatus) {
    InvoicePaymentStatus.PAID_CASH, InvoicePaymentStatus.PAID -> InvoiceFilter.PAID
    InvoicePaymentStatus.PARTIAL -> InvoiceFilter.PARTIAL
    InvoicePaymentStatus.ON_CREDIT -> InvoiceFilter.CREDIT
    InvoicePaymentStatus.SETTLED -> InvoiceFilter.SETTLED
}

private fun normalized(text: String) =
    TraderUiState.normalizeForSearch(WesternFormatters.sanitizeWesternDigits(text.trim()))

private fun InvoiceRecord.matches(query: String, lang: AppLanguage, demo: Boolean): Boolean =
    query.isEmpty() || normalized(documentReference(lang, demo)).contains(query) ||
        normalized(customerNote).contains(query) || normalized(timestamp).contains(query) ||
        items.any { normalized(it.product.nameAr).contains(query) || normalized(it.product.nameEn).contains(query) }

@Composable
internal fun InvoicesHistoryScreen(
    state: TraderUiState,
    onOpenInvoice: (InvoiceRecord) -> Unit,
    onStartNewSale: () -> Unit,
    onLoadMore: () -> Unit = {},
    onRetry: () -> Unit = {},
    controls: InvoiceHistoryControls = remember(state.currentSession) { InvoiceHistoryControls() }
) {
    val lang = state.language
    val session = state.currentSession
    val demo = session.isDemoSession
    val allowed = session.canReadInvoices() && !state.isScopeInvalidated && !state.invoiceAccessDenied
    val status = state.readStatusFor(TraderScreen.INVOICES_HISTORY)
    val records = if (allowed && status == ReadStatus.READY) state.invoices else emptyList()
    val filtered = remember(records, controls.query, controls.filter, lang, demo) {
        val query = normalized(controls.query)
        records.filter {
            (controls.filter == InvoiceFilter.ALL || it.posted(demo) && it.filterGroup() == controls.filter) &&
                it.matches(query, lang, demo)
        }
    }
    val posted = remember(filtered, demo) { filtered.filter { it.posted(demo) } }
    val counts = remember(records, demo) {
        records.asSequence().filter { it.posted(demo) }.groupingBy { it.filterGroup() }.eachCount()
    }
    val more = state.liveInvoicesHasMore
    val returnFocus = remember(controls) { FocusRequester() }
    var targetIndex by remember(controls, allowed, status, filtered) { mutableStateOf(
        if (!allowed || status != ReadStatus.READY) null else controls.openedId?.let { id ->
            filtered.indexOfFirst { it.id == id }.takeIf { it >= 0 }
                ?: controls.openedIndex.coerceAtMost(filtered.lastIndex)
        }
    ) }
    val restore = targetIndex
    LaunchedEffect(restore) {
        if (restore != null) {
            // Header, search, then keyed documents. Leave the old scroll offset intact if possible.
            val target = if (restore < 0) 1 else restore + 2
            if (controls.scroll.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                controls.scroll.scrollToItem(target)
            }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("invoices_history_screen"),
        state = controls.scroll,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item("header") {
            ListHeader(title = {
                Text(lang.tr("فواتير البيع", "Sales invoices"), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
            }) {
                if (MerchantAction.SALE.allowed(session)) {
                    StitchPrimaryButton(onClick = onStartNewSale, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(lang.tr("بيع جديد", "New sale"))
                    }
                }
            }
        }
        if (!allowed) {
            item { Text(lang.tr("لا تملك صلاحية عرض الفواتير.", "You don’t have access to invoices."),
                Modifier.testTag("invoice_history_restricted")) }
            return@LazyColumn
        }
        when (status) {
            ReadStatus.LOADING -> {
                item { LinearProgressIndicator(Modifier.fillMaxWidth().testTag("invoice_history_loading")) }
                return@LazyColumn
            }
            ReadStatus.FAILED -> {
                item {
                    Text(lang.tr("تعذّر تحميل الفواتير.", "Couldn’t load invoices."))
                    StitchTonalButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp).testTag("invoice_history_retry")) {
                        Text(lang.tr("أعد المحاولة", "Try again"))
                    }
                }
                return@LazyColumn
            }
            ReadStatus.READY -> Unit
        }
        item("search") {
            if (restore == -1) LaunchedEffect(restore) {
                returnFocus.requestFocus()
                controls.openedId = null
                targetIndex = null
            }
            SearchPaper {
                TraderField(
                    value = controls.query,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                    onValueChange = { controls.select(controls.filter, it) },
                    modifier = Modifier.fillMaxWidth().then(if (restore == -1) Modifier.focusRequester(returnFocus) else Modifier)
                        .testTag("invoice_search_input"),
                    label = { Text(lang.tr("رقم الفاتورة أو الزبون", "Invoice or customer")) },
                    placeholder = { Text(lang.tr("ابحث", "Search")) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = if (controls.query.isNotEmpty()) ({
                        IconButton(onClick = { controls.select(controls.filter, "") }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Clear, lang.tr("مسح البحث", "Clear search"))
                        }
                    }) else null,
                    singleLine = true
                )
            }
            DetailLine {
                for (filter in InvoiceFilter.entries) {
                    val count = if (filter == InvoiceFilter.ALL) records.size else counts[filter] ?: 0
                    if (count == 0 && filter != controls.filter && filter != InvoiceFilter.ALL) continue
                    TraderFilter(
                        selected = controls.filter == filter,
                        onClick = { controls.select(filter) },
                        label = { Text(lang.tr(filter.ar, filter.en) + " (\u2066$count\u2069)") },
                        modifier = Modifier.testTag("invoice_filter_${filter.name}")
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            if (more) Text(lang.tr("البحث والمبالغ ضمن الفواتير المحمّلة فقط.",
                "Search and totals cover loaded invoices only."), style = MaterialTheme.typography.bodyMedium)
            if (posted.isNotEmpty()) PostedTotals(posted, lang)
        }
        if (filtered.isEmpty()) item {
            val searching = controls.query.isNotEmpty() || controls.filter != InvoiceFilter.ALL
            Text(when {
                searching || more -> lang.tr("لا تطابق في الفواتير المحمّلة.", "No match in loaded invoices.")
                else -> lang.tr("لا توجد فواتير مسجلة", "No invoices recorded")
            }, Modifier.padding(vertical = 12.dp))
            if (searching) TextButton(onClick = { controls.select(InvoiceFilter.ALL, "") }) {
                Text(lang.tr("عرض الكل", "Show all"))
            }
        }
        itemsIndexed(filtered, key = { _, row -> "invoice-${row.id}" }) { index, invoice ->
            val returning = index == restore
            if (returning) LaunchedEffect(restore) {
                returnFocus.requestFocus()
                controls.openedId = null
                targetIndex = null
            }
            RecentInvoiceRow(invoice, lang, onClick = {
                controls.openedId = invoice.id
                controls.openedIndex = index
                onOpenInvoice(invoice)
            }, demo = demo, alternate = index % 2 == 1,
                modifier = if (returning) Modifier.focusRequester(returnFocus) else Modifier)
        }
        if (more) item("next") {
            if (state.invoicePageFailed) Text(lang.tr("تعذّر تحميل بقية الفواتير.", "Couldn’t load more invoices."))
            StitchTonalButton(
                onClick = onLoadMore, enabled = !state.isLiveInvoicesLoading,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("invoice_history_load_more_button")
            ) {
                Text(if (state.isLiveInvoicesLoading) lang.tr("جارٍ التحميل…", "Loading…")
                    else lang.tr("تحميل المزيد من الفواتير", "Load more invoices"))
            }
        }
    }
}

@Composable
private fun PostedTotals(invoices: List<InvoiceRecord>, lang: AppLanguage) {
    val currency = remember(invoices) { invoices.map { it.normalizedCurrency }.distinct().singleOrNull() }
    if (currency == null) {
        Text(lang.tr("لم نجمع المبالغ لأن العملات مختلفة أو غير محددة.",
            "Totals are unavailable for mixed or missing currencies."))
        return
    }
    val totals = remember(invoices) { InvoiceViewTotals(invoices) }
    fun money(value: BigDecimal) = WesternFormatters.formatReceiptMoneyBidi(value, currency, lang)
    Surface(Modifier.fillMaxWidth().testTag("invoice_history_posted_totals"),
        color = TraderTheme.palette.tray, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(lang.tr("إجمالي الفواتير المرحّلة المعروضة", "Posted invoices in view"), style = MaterialTheme.typography.bodyMedium)
            Text(money(totals.gross), modifier = Modifier.testTag("invoice_history_posted_total"),
                style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            AmountLine(lang.tr("المسدّد:", "Paid in View:"), money(totals.paid))
            totals.due.takeIf { it.signum() > 0 }?.let { AmountLine(lang.tr("المتبقي:", "Unpaid in View:"), money(it)) }
            totals.returned?.takeIf { it.signum() > 0 }?.let { AmountLine(lang.tr("المرتجع:", "Returned in View:"), money(it)) }
        }
    }
}

internal class InvoiceViewTotals(invoices: List<InvoiceRecord>) {
    val gross = invoices.sumOf { it.netTotalExact }
    val paid = invoices.sumOf { it.settledPaidExact }
    val due = invoices.sumOf { it.remainingDebitExact }
    val returned = invoices.takeIf { rows -> rows.all { it.serverReturnedExact != null } }
        ?.sumOf { requireNotNull(it.serverReturnedExact) }
}

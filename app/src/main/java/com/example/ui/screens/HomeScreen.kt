package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.model.*
import com.example.ui.components.basketPreview
import com.example.ui.components.basketSummary
import com.example.ui.components.pendingAmount
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal

@Composable
fun HomeScreen(
    state: TraderUiState,
    onStartNewSale: () -> Unit,
    onOpenScanner: () -> Unit,
    onOpenCustomItem: () -> Unit,
    onReviewBasket: () -> Unit,
    onOpenInvoice: (InvoiceRecord) -> Unit,
    onViewAllInvoices: () -> Unit,
    onNavigateToCatalog: () -> Unit,
    onNavigateToCustomers: () -> Unit,
    onNavigateToSuppliers: () -> Unit,
    onNavigateToExpenses: () -> Unit,
    onNavigateToReports: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenPurchase: () -> Unit = onNavigateToSuppliers,
    onRetryRefresh: () -> Unit = {}
) {
    val session = state.currentSession
    if (state.isScopeInvalidated) return
    val lang = state.language
    val demo = session.isDemoSession
    val sale = MerchantAction.SALE.allowed(session)
    val activeBasket = state.basket.isNotEmpty()
    val status = state.readStatus[TraderScreen.HOME]
    val live = if (demo || status == ReadStatus.LOADING || status == ReadStatus.FAILED) null else state.liveHomeMetrics
    val recent = remember(live, state.invoices, session) {
        when {
            !session.canReadInvoices() -> emptyList()
            demo -> state.invoices.sortedByDescending { it.timestamp }.take(2)
            else -> live?.recentInvoices.orEmpty().take(2).map { MerchantReadAdapter.toDomainInvoiceRecord(it) }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("home_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!sale && session.canRecordPurchase()) item("buy") {
            Button(onClick = onOpenPurchase, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .testTag("home_purchase_button")) { Text(lang.tr("فاتورة شراء", "Purchase invoice")) }
        }
        if (!sale && !demo && !session.canRecordPurchase()) item("role") {
            val grants = session.permissions.orEmpty()
            val job = when {
                "inventory.stock.view" in grants || session.canEditProducts() -> lang.tr("الأصناف والمخزون", "Products and stock") to onNavigateToCatalog
                "customers.view" in grants -> lang.tr("الزبائن", "Customers") to onNavigateToCustomers
                session.canManageSuppliers() -> lang.tr("المورّدون", "Suppliers") to onNavigateToSuppliers
                session.canManageExpenses() -> lang.tr("المصروفات", "Expenses") to onNavigateToExpenses
                else -> null
            }
            if (job != null) Button(onClick = job.second,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("home_role_action")) {
                Text(job.first, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (sale) item("sale") {
            if (activeBasket) {
                Button(onClick = onReviewBasket, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
                    .testTag("home_resume_review_button"), shape = MaterialTheme.shapes.medium) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val count = state.basket.basketSummary(lang)
                        Text(lang.tr("متابعة البيع ($count)", "Resume Sale ($count)"), style = MaterialTheme.typography.titleMedium)
                        Text(state.basketPreview(state.basketNetTotalExact, state.basket.pendingAmount()),
                            style = MaterialTheme.typography.titleLarge)
                    }
                }
            } else {
                Button(onClick = onStartNewSale, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("hero_new_sale_button")) {
                    Text(lang.tr("بيع جديد", "New sale"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onOpenScanner, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .testTag("hero_scan_barcode_button"), contentPadding = PaddingValues(8.dp)) {
                    Text(lang.tr("إدخال باركود", "Enter barcode"))
                }
                if (demo || session.canEditProducts() && !state.isNetworkOffline) {
                    OutlinedButton(onClick = onOpenCustomItem, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .testTag(if (demo) "home_quick_custom_item_button" else "home_create_product_button"),
                        contentPadding = PaddingValues(8.dp)) {
                        Text(if (demo) lang.tr("صنف سريع", "Quick item") else lang.tr("إضافة صنف", "Add product"))
                    }
                }
            }
        }
        if (!demo && status == ReadStatus.LOADING) item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!demo && status == ReadStatus.FAILED) item("retry") {
            Column(Modifier.testTag("home_refresh_error_banner")) {
                Text(lang.tr("تعذّر تحديث ملخّص اليوم.", "Couldn’t update today’s summary."))
                TextButton(onClick = onRetryRefresh) { Text(lang.tr("أعد المحاولة", "Try again")) }
            }
        }
        if (session.canViewReports()) item("today") {
            Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TodayHeader(lang.tr("اليوم", "Today"), if (demo) state.todayDate else live?.today)
                    if (demo || (live != null && !state.reportAccessDenied)) {
                        var expanded by rememberSaveable(session.id) { mutableStateOf(false) }
                        val currency = live?.businessInfo?.defaultCurrency
                        val sales = if (demo) WesternFormatters.formatIls(state.todaySalesTotalIls)
                            else live?.salesTodayTotal?.takeIf { session.canReadInvoices() }
                                ?.let { WesternFormatters.formatReceiptMoneyBidi(it, currency, lang) }
                        val count = if (demo) state.todayInvoiceCount else live?.salesTodayCount?.takeIf { session.canReadInvoices() }
                        Text(lang.tr("إجمالي فواتير البيع قبل المرتجعات", "Sales invoices before returns"),
                            style = MaterialTheme.typography.bodyMedium)
                        Text(sales ?: "—", Modifier.testTag("home_sales_total"), style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold)
                        if (count != null) Text(lang.tr("عدد الفواتير \u2066$count\u2069", "$count invoices"))
                        if (expanded) {
                            HorizontalDivider()
                            if (demo) {
                                HomeAmount(lang.tr("مبيعات نقدية", "Cash sales"), WesternFormatters.formatIls(state.shiftCashSalesIls))
                                HomeAmount(lang.tr("مبيعات آجلة", "Credit sales"), WesternFormatters.formatIls(state.shiftCreditSalesIls))
                            } else {
                                val canViewCash = "money.cash.view" in session.permissions.orEmpty()
                                val dues = live?.totalReceivables?.takeIf { "customers.view" in session.permissions.orEmpty() }
                                if (canViewCash) {
                                    val cash = live?.cashInDrawer
                                    if (cash == null) Text(lang.tr("الرصيد النقدي غير متاح.", "Cash balance unavailable."))
                                    else HomeAmount(lang.tr("الرصيد النقدي", "Cash balance"),
                                        WesternFormatters.formatReceiptMoneyBidi(cash, currency, lang))
                                }
                                if (dues != null) HomeAmount(lang.tr("على الزبائن", "Customers owe"),
                                    WesternFormatters.formatReceiptMoneyBidi(dues, currency, lang))
                                if (!canViewCash && dues == null) Text(lang.tr("لا توجد أرصدة متاحة للعرض.", "Balances unavailable."))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { expanded = !expanded },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_summary_toggle")) {
                                Text(if (expanded) lang.tr("أقل", "Less") else lang.tr("التفاصيل", "Details"),
                                    Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                            }
                            OutlinedButton(onClick = onNavigateToReports, modifier = Modifier.weight(1.3f).heightIn(min = 48.dp)
                                .testTag("home_reports_button"), contentPadding = PaddingValues(8.dp)) {
                                Text(lang.tr("التقارير", "Reports"), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                            }
                        }
                    } else {
                        OutlinedButton(onClick = onNavigateToReports, modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp).testTag("home_reports_button")) { Text(lang.tr("التقارير", "Reports")) }
                    }
                }
            }
        }
        if (sale && session.canRecordPurchase()) item("purchase") {
            OutlinedButton(onClick = onOpenPurchase, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("home_purchase_button")) { Text(lang.tr("فاتورة شراء", "Purchase invoice")) }
        }
        val low = live?.lowStockCount?.takeIf { "inventory.stock.view" in session.permissions.orEmpty() }
        if (low != null && low > 0) item("low") {
            Text(lang.tr("عدد الأصناف منخفضة المخزون: $low", "Low stock items: $low"),
                Modifier.padding(vertical = 4.dp).testTag("home_live_low_stock"))
        } else if (demo && state.lowStockProducts.isNotEmpty()) item("demo-low") {
            TextButton(onClick = onNavigateToCatalog, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("home_catalog_button")) {
                val count = state.lowStockProducts.size
                Text(lang.tr("أصناف قاربت على النفاد ($count)", "Low stock items ($count)"))
            }
        }
        if (session.canReadInvoices()) {
            item("recent") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(lang.tr("آخر الفواتير", "Recent invoices"),
                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onViewAllInvoices, modifier = Modifier.heightIn(min = 48.dp)
                        .testTag("view_all_invoices_button")) { Text(lang.tr("عرض الكل", "View all")) }
                }
                if (recent.isEmpty()) {
                    when {
                        demo || live != null -> Text(lang.tr("لا توجد فواتير بعد.", "No invoices yet."))
                        status != ReadStatus.LOADING -> Text(lang.tr("تعذّر عرض آخر الفواتير.", "Recent invoices unavailable."))
                    }
                }
            }
            items(recent, key = { it.id }) { row ->
                RecentInvoiceRow(row, lang, onClick = { onOpenInvoice(row) }, demo = demo)
                HorizontalDivider()
            }
        }
        if (!sale && !session.canViewReports() && !session.canReadInvoices() && !session.canRecordPurchase()) {
            item("workspace") {
                Text(state.businessInfo.name(lang), style = MaterialTheme.typography.titleLarge)
                Text(session.name)
                TextButton(onClick = onNavigateToSettings, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(lang.tr("إعدادات الحساب", "Account settings"))
                }
            }
        }
    }
}

@Composable
private fun TodayHeader(title: String, date: String?) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = LocalDensity.current.fontScale > 1.25f || maxWidth < 240.dp
        val content: @Composable (Modifier, TextAlign) -> Unit = { dateModifier, dateAlign ->
            val headingModifier = if (stacked) Modifier.fillMaxWidth() else Modifier
            Text(title, headingModifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (date != null) {
                Text("\u2066$date\u2069", dateModifier.testTag("home_date_text"), textAlign = dateAlign)
            }
        }

        if (stacked) {
            Column(Modifier.fillMaxWidth()) {
                content(Modifier.fillMaxWidth(), TextAlign.Start)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                content(Modifier.weight(1f), TextAlign.End)
            }
        }
    }
}

@Composable
private fun HomeAmount(label: String, amount: String) {
    if (LocalDensity.current.fontScale > 1.25f || amount.length > 16) {
        Text(label)
        Text(amount, fontWeight = FontWeight.SemiBold)
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f))
            Text(amount, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun RecentInvoiceRow(invoice: InvoiceRecord, lang: AppLanguage, onClick: () -> Unit, demo: Boolean = true) {
    val amounts = resolveReceiptAmounts(invoice, null)
    val status = amounts.unissuedLabel(lang)
        ?: saleDeliveryLabel(lang, invoice.outboxStatus, invoice.localReceiptNumber != null)
        ?: when {
            amounts.isVoid -> lang.tr("ملغاة", "Void")
            amounts.hasReturns && amounts.remainingDueExact.signum() == 0 -> lang.tr("مسوّاة مع مرتجع", "Settled with a return")
            amounts.isCashFull -> lang.tr("مدفوعة نقداً", "Paid Cash")
            amounts.isPaidInFull -> lang.tr("مدفوعة", "Paid")
            amounts.isPartial -> lang.tr("دفع جزئي", "Partial")
            amounts.settlementKind == ReceiptSettlementKind.ON_CREDIT -> lang.tr("آجلة", "On credit")
            else -> lang.tr("مسوّاة", "Settled")
        }
    fun money(n: BigDecimal) = WesternFormatters.formatReceiptMoneyBidi(n, invoice.normalizedCurrency, lang)
    val reference = invoice.documentReference(lang, demo)
    val date = displayDocumentDate(invoice.timestamp)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp).testTag("recent_invoice_${invoice.invoiceNumber}"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        HomeAmount(invoice.customerNote.ifBlank { reference }, money(invoice.netTotalExact))
        val info = listOfNotNull(reference.takeIf { invoice.customerNote.isNotBlank() }, date.takeIf { it.isNotBlank() })
        if (info.isNotEmpty()) Text(info.joinToString(" · ") { "\u2066$it\u2069" }, style = MaterialTheme.typography.bodyMedium)
        Text(status, style = MaterialTheme.typography.bodyMedium)
        if (amounts.documentLifecycle == ReceiptDocumentLifecycle.POSTED || demo && invoice.outboxStatus == null && amounts.canIssueDocument) {
            if (!amounts.isVoid && (amounts.isPartial || amounts.hasReturns || amounts.remainingDueExact.signum() > 0)) {
                if (amounts.paidExact.signum() > 0) HomeAmount(lang.tr("المسدّد", "Paid"), money(amounts.paidExact))
                if (amounts.hasReturns) HomeAmount(lang.tr("المرتجع", "Returned"), money(requireNotNull(amounts.returnedExact)))
                if (amounts.remainingDueExact.signum() > 0) HomeAmount(lang.tr("المتبقي", "Due"), money(amounts.remainingDueExact))
            }
        }
    }
}

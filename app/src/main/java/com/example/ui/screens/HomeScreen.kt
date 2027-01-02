package com.example.ui.screens

import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Timelapse
import com.example.R
import com.example.ui.theme.TraderTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.model.*
import com.example.ui.components.basketPreview
import com.example.ui.components.basketSummary
import com.example.ui.components.pendingAmount
import com.example.ui.components.AmountLine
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
    val invoiceMetrics = live?.takeIf { session.canReadInvoices() && !state.invoiceAccessDenied }
    val recent = remember(invoiceMetrics, state.invoices, session) {
        when {
            !session.canReadInvoices() -> emptyList()
            // Preserve posting order for demo sales recorded in the same minute.
            demo -> state.invoices.take(2)
            else -> invoiceMetrics?.recentInvoices.orEmpty().take(2).map { MerchantReadAdapter.toDomainInvoiceRecord(it) }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("home_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!sale && session.canRecordPurchase()) item("buy") {
            StitchPrimaryButton(onClick = onOpenPurchase, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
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
            if (job != null) StitchPrimaryButton(onClick = job.second,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("home_role_action")) {
                Text(job.first, style = MaterialTheme.typography.titleMedium)
            }
        }
        if (sale) item("sale") {
            val canPurchase = session.canRecordPurchase()
            val sideBySide = canPurchase && !activeBasket && LocalDensity.current.fontScale <= 1.15f
            val purchaseAction: @Composable (Modifier) -> Unit = { size ->
                StitchTonalButton(onClick = onOpenPurchase, modifier = size.heightIn(min = 52.dp)
                    .testTag("home_purchase_button")) { Text(lang.tr("فاتورة شراء", "Purchase invoice")) }
            }
            if (sideBySide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StitchPrimaryButton(onClick = onStartNewSale, modifier = Modifier.weight(1f).heightIn(min = 52.dp)
                        .testTag("hero_new_sale_button")) {
                        Text(lang.tr("بيع جديد", "New sale"), fontWeight = FontWeight.Bold)
                    }
                    purchaseAction(Modifier.weight(1f))
                }
            } else if (activeBasket) {
                StitchPrimaryButton(onClick = onReviewBasket, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
                    .testTag("home_resume_review_button"), shape = MaterialTheme.shapes.medium) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val count = state.basket.basketSummary(lang)
                        Text(lang.tr("متابعة البيع ($count)", "Resume Sale ($count)"), style = MaterialTheme.typography.titleMedium)
                        Text(state.basketPreview(state.basketNetTotalExact, state.basket.pendingAmount()),
                            style = MaterialTheme.typography.titleLarge)
                    }
                }
            } else {
                StitchPrimaryButton(onClick = onStartNewSale, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("hero_new_sale_button")) {
                    Text(lang.tr("بيع جديد", "New sale"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            }
            if (canPurchase && !sideBySide) {
                Spacer(Modifier.height(8.dp))
                purchaseAction(Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StitchTonalButton(onClick = onOpenScanner, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .testTag("hero_scan_barcode_button"), contentPadding = PaddingValues(8.dp)) {
                    Text(lang.tr("إدخال باركود", "Enter barcode"))
                }
                if (demo || session.canEditProducts() && !state.isNetworkOffline) {
                    StitchTonalButton(onClick = onOpenCustomItem, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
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
            Surface(color = TraderTheme.palette.canvas, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(if (demo) 10.dp else 4.dp)) {
                    TodayHeader(lang.tr("اليوم", "Today"), if (demo) state.todayDate else live?.today)
                    if (demo || (live != null && !state.reportAccessDenied)) {
                        var expanded by rememberSaveable(session.id) { mutableStateOf(false) }
                        val currency = live?.businessInfo?.defaultCurrency
                        val sales = if (demo) com.example.ui.components.StitchBidiUtils.formatIls(state.todaySalesTotalIls)
                            else invoiceMetrics?.salesTodayTotal
                                ?.let { WesternFormatters.formatReceiptMoneyBidi(it, currency, lang) }
                        val count = if (demo) state.todayInvoiceCount else invoiceMetrics?.salesTodayCount
                        SalesMetric(lang, sales, count)
                        if (expanded) {
                            if (demo) {
                                HorizontalDivider()
                                AmountLine(lang.tr("مبيعات نقدية", "Cash sales"), com.example.ui.components.StitchBidiUtils.formatIls(state.shiftCashSalesIls))
                                AmountLine(lang.tr("مبيعات آجلة", "Credit sales"), com.example.ui.components.StitchBidiUtils.formatIls(state.shiftCreditSalesIls))
                            } else {
                                Text(lang.tr("الأرصدة الحالية", "Current balances"), Modifier.semantics { heading() },
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                val receivable = live?.totalReceivables?.takeIf { "customers.view" in session.permissions.orEmpty() }
                                val payable = live?.totalPayables?.takeIf { session.canReadVendorBalances() }
                                BalanceMetrics(lang, payable?.let { WesternFormatters.formatReceiptMoneyBidi(it, currency, lang) },
                                    receivable?.let { WesternFormatters.formatReceiptMoneyBidi(it, currency, lang) })
                                val canViewCash = "money.cash.view" in session.permissions.orEmpty()
                                if (canViewCash) {
                                    val cash = live?.cashInDrawer
                                    if (cash == null) Text(lang.tr("الرصيد النقدي غير متاح.", "Cash balance unavailable."))
                                    else AmountLine(lang.tr("الرصيد النقدي", "Cash balance"),
                                        WesternFormatters.formatReceiptMoneyBidi(cash, currency, lang))
                                }
                                if (!canViewCash && receivable == null && payable == null) Text(lang.tr("لا تتوفر أرصدة.", "Balances unavailable."))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { expanded = !expanded },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("home_summary_toggle")) {
                                Text(if (expanded) lang.tr("أقل", "Less") else lang.tr("التفاصيل", "Details"),
                                    Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                            }
                            StitchTonalButton(onClick = onNavigateToReports, modifier = Modifier.weight(1.3f).heightIn(min = 48.dp)
                                .testTag("home_reports_button"), contentPadding = PaddingValues(8.dp)) {
                                Text(lang.tr("التقارير", "Reports"), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                            }
                        }
                    } else {
                        StitchTonalButton(onClick = onNavigateToReports, modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp).testTag("home_reports_button")) { Text(lang.tr("التقارير", "Reports")) }
                    }
                }
            }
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
                        demo -> Text(lang.tr("لا توجد فواتير بعد.", "No invoices yet."))
                        invoiceMetrics?.salesTodayCount == 0 && invoiceMetrics.salesTodayTotal?.signum() == 0 ->
                            Text(lang.tr("لا توجد فواتير حديثة.", "No recent invoices."))
                        status != ReadStatus.LOADING -> Text(lang.tr("تعذّر عرض آخر الفواتير.", "Recent invoices unavailable."))
                    }
                }
            }
            itemsIndexed(recent, key = { _, row -> row.id }) { index, row ->
                RecentInvoiceRow(row, lang, onClick = { onOpenInvoice(row) }, demo = demo, alternate = index % 2 == 1)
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
internal fun RecentInvoiceRow(
    invoice: InvoiceRecord, lang: AppLanguage, onClick: () -> Unit, demo: Boolean = true,
    modifier: Modifier = Modifier, alternate: Boolean = false
) {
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
        modifier.fillMaxWidth().background(if (alternate) TraderTheme.palette.rowAlt else TraderTheme.palette.paper,
            MaterialTheme.shapes.medium).heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp).testTag("recent_invoice_${invoice.invoiceNumber}"),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AmountLine(invoice.customerNote.ifBlank { reference }, money(invoice.netTotalExact))
        val info = listOfNotNull(reference.takeIf { invoice.customerNote.isNotBlank() }, date.takeIf { it.isNotBlank() })
        if (info.isNotEmpty()) Text(info.joinToString(" · ") { "\u2066$it\u2069" }, style = MaterialTheme.typography.bodyMedium)
        val p = TraderTheme.palette
        val issued = amounts.documentLifecycle == ReceiptDocumentLifecycle.POSTED ||
            demo && invoice.outboxStatus == null && amounts.canIssueDocument
        val (background, foreground, icon) = when {
            !issued || invoice.outboxStatus != null || amounts.isVoid -> Triple(p.tray, p.secondary, null)
            amounts.isPartial -> Triple(p.partial, p.onPartial, Icons.Default.Timelapse)
            amounts.isPaidInFull -> Triple(p.paid, p.onPaid, Icons.Default.CheckCircle)
            else -> Triple(p.unpaid, p.onUnpaid, Icons.Default.Schedule)
        }
        Surface(color = background, contentColor = foreground, shape = MaterialTheme.shapes.small) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) Icon(icon, null, Modifier.size(16.dp))
                Text(status, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (issued) {
            if (!amounts.isVoid && (amounts.isPartial || amounts.hasReturns || amounts.remainingDueExact.signum() > 0)) {
                if (amounts.paidExact.signum() > 0) AmountLine(lang.tr("المسدّد", "Paid"), money(amounts.paidExact))
                if (amounts.hasReturns) AmountLine(lang.tr("المرتجع", "Returned"), money(requireNotNull(amounts.returnedExact)))
                if (amounts.remainingDueExact.signum() > 0) AmountLine(lang.tr("المتبقي", "Due"), money(amounts.remainingDueExact))
            }
        }
    }
}

@Composable
private fun SalesMetric(lang: AppLanguage, sales: String?, count: Int?) {
    val p = TraderTheme.palette
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Surface(shape = MaterialTheme.shapes.medium, color = p.sales, contentColor = p.onSales) {
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = 136.dp)) {
            val amount = sales ?: "—"
            val amountStyle = MaterialTheme.typography.displayLarge.copy(fontWeight = FontWeight.Bold)
            val measurer = rememberTextMeasurer()
            val textFraction = 0.65f
            val available = with(LocalDensity.current) { (maxWidth * textFraction - 32.dp).toPx() }
            val illustrated = maxWidth >= 280.dp && LocalDensity.current.fontScale <= 1.15f &&
                measurer.measure(amount, style = amountStyle, softWrap = false).size.width <= available
            if (illustrated) {
                val width = maxWidth * 0.44f
                val fade = listOf(p.sales, p.sales.copy(alpha = 0f))
                Box(Modifier.align(Alignment.BottomEnd).width(width).aspectRatio(216f / 168f)) {
                    Image(painterResource(R.drawable.trader_shop), null,
                        Modifier.fillMaxSize().scale(if (rtl) 1f else -1f, 1f))
                    Box(Modifier.matchParentSize().background(Brush.horizontalGradient(if (rtl) fade.reversed() else fade)))
                }
            }
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(if (illustrated) textFraction else 1f).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(lang.tr("إجمالي فواتير البيع قبل المرتجعات", "Sales invoices before returns"),
                    style = MaterialTheme.typography.titleSmall)
                Text(amount, Modifier.testTag("home_sales_total"), style = amountStyle)
                if (count != null) Text(lang.tr("عدد الفواتير \u2066$count\u2069", "$count invoices"),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** These are all-date balances. The mobile contract has no period purchase total. */
@Composable
private fun BalanceMetrics(lang: AppLanguage, payable: String?, receivable: String?) {
    if (payable == null || receivable == null) {
        if (payable != null) AmountLine(lang.tr("علينا للموردين", "We owe suppliers"), payable)
        if (receivable != null) AmountLine(lang.tr("على الزبائن", "Customers owe"), receivable)
        return
    }
    val p = TraderTheme.palette
    val content: @Composable (Modifier) -> Unit = { size ->
        Surface(size, color = p.purchases, contentColor = p.onPurchases, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                Text(lang.tr("علينا للموردين", "We owe suppliers"), style = MaterialTheme.typography.bodySmall)
                Text(payable, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
        }
        Surface(size, color = p.receivable, contentColor = p.onReceivable, shape = MaterialTheme.shapes.medium) {
            Column(Modifier.padding(12.dp)) {
                Text(lang.tr("على الزبائن", "Customers owe"), style = MaterialTheme.typography.bodySmall)
                Text(receivable, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f ||
            maxOf(payable.length, receivable.length) > 12) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content(Modifier.fillMaxWidth()) }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { content(Modifier.weight(1f)) }
        }
    }
}

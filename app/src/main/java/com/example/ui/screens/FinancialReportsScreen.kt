package com.example.ui.screens

import com.example.ui.components.StitchPrimaryButton
import com.example.ui.theme.TraderTheme
import androidx.compose.foundation.background
import com.example.ui.components.AmountLine
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.model.*
import com.example.viewmodel.CountFeedback
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.SavedCount
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal

@Composable
fun FinancialReportsScreen(
    state: TraderUiState,
    onUpdateOpeningCash: (Double) -> Unit = {},
    onUpdateCountedCashText: (String) -> Unit = {},
    onToggleShiftClose: (Boolean) -> Unit = {},
    onOpenShiftCloseDialog: (Boolean) -> Unit = {},
    onRetry: () -> Unit = {}
) {
    val lang = state.language
    val session = state.currentSession
    if (state.isScopeInvalidated || state.reportAccessDenied || !session.canViewReports()) {
        Text(lang.tr("لا تملك صلاحية عرض تقارير المال.", "You don’t have access to financial reports."),
            Modifier.padding(24.dp).testTag("financial_reports_screen"))
        return
    }
    if (session.isDemoSession) {
        DemoReports(state, onUpdateOpeningCash, onUpdateCountedCashText, onToggleShiftClose)
        return
    }
    val loading = state.readStatus[TraderScreen.FINANCIAL_REPORTS] == ReadStatus.LOADING
    val failure = state.readStatus[TraderScreen.FINANCIAL_REPORTS] == ReadStatus.FAILED
    // Never pair a new result with totals retained after a failed read.
    val home = state.liveHomeMetrics.takeUnless { loading || failure }
    val shift = state.liveShiftSummary.takeUnless { loading || failure }
    val treasury = state.liveTreasurySummary.takeUnless { loading || failure }
    val currency = home?.businessInfo?.defaultCurrency
    val grants = session.permissions.orEmpty()
    val sales = home?.salesTodayTotal?.takeIf { session.canReadInvoices() }
    val receivable = home?.totalReceivables?.takeIf { "customers.view" in grants }
    val payable = home?.totalPayables?.takeIf { session.canReadVendorBalances() }
    fun money(value: BigDecimal, code: String?) = WesternFormatters.formatReceiptMoneyBidi(value, code, lang)
    val retry = failure || (!loading && home == null && shift == null && treasury == null)
    val dues = receivable != null || payable != null
    val feedback = state.countFeedback.takeUnless { state.isShiftCloseDialogOpen }
    val list = rememberLazyListState()
    // A refresh can move the count off screen or remove the entire cash section.
    if (feedback != null) {
        val countIndex = listOf(loading, retry, sales != null, !loading && !failure, dues).count { it }
        LaunchedEffect(feedback, countIndex) { list.scrollToItem(countIndex) }
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag("financial_reports_screen"),
        state = list,
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (retry) item("retry") {
            Column {
                Text(if (failure) lang.tr("تعذّر تحديث التقارير.", "Couldn’t update reports.")
                    else lang.tr("لا تتوفر تقارير حالياً.", "Reports are currently unavailable."))
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(lang.tr("أعد المحاولة", "Try again"))
                }
            }
        }
        if (sales != null) item("sales") {
            ReportSection(lang.tr("فواتير البيع قبل المرتجعات", "Sales before returns"), home.today) {
                ReportValue(money(sales, currency), "reports_today_sales_total")
                home.salesTodayCount?.let { Text(lang.tr("عدد الفواتير \u2066$it\u2069", "$it invoices")) }
            }
        }
        if (!loading && !failure) item("cash") {
            ReportSection(lang.tr("حركة النقد", "Cash activity"), shift?.shiftDate) {
                if (shift == null || !shift.hasCashActivityData) {
                    Text(lang.tr("تعذّر عرض حركة الصندوق. راجع إعدادات الصندوق مع المسؤول.",
                        "Cash activity unavailable. Check the drawer settings with a manager."))
                    return@ReportSection
                }
                val code = shift.currency
                if (shift.expectedCash == null) {
                    Text(lang.tr("الرصيد الدفتري غير متاح.", "Book balance unavailable."))
                } else {
                    Text(lang.tr("الرصيد الدفتري للصندوق", "Expected cash in drawer"))
                    ReportValue(money(shift.expectedCash, code), "expected_drawer_cash_value")
                }
                ReportLine(lang.tr("رصيد البداية", "Opening cash"),
                    shift.openingFloat?.let { money(it, code) } ?: lang.tr("غير متاح", "Unavailable"))
                ReportLine(lang.tr("قبض نقدي من مبيعات اليوم", "Cash from today’s sales"), money(shift.cashSales, code))
                ReportLine(lang.tr("مقبوضات نقدية أخرى", "Other cash collected"), money(shift.cashCollections, code))
                ReportLine(lang.tr("دفع نقدي للمورّدين", "Cash paid to suppliers"), money(shift.cashDisbursements, code))
                ReportLine(lang.tr("مصروفات نقدية", "Cash expenses"), money(shift.operatingExpenses, code))
            }
        }
        if (dues) item("dues") {
            ReportSection(lang.tr("الذمم القائمة", "Outstanding balances")) {
                receivable?.let {
                    ReportLine(lang.tr("لنا على الزبائن", "Customers owe us"), money(it, currency), "reports_customer_receivables")
                }
                payable?.let {
                    ReportLine(lang.tr("علينا للمورّدين", "We owe suppliers"), money(it, currency), "reports_supplier_payables")
                }
                if (receivable != null && payable != null) {
                    ReportLine(lang.tr("الفرق بعد طرح مستحقات المورّدين", "Receivables less payables"),
                        money(receivable.subtract(payable), currency), "reports_net_position")
                }
            }
        }
        if (shift != null || state.isShiftCloseRecovering || feedback != null) item("observation") {
            CashCount(state, shift, feedback, onOpenShiftCloseDialog)
        }
        if (treasury != null) {
            val accounts = treasury.cashAccounts + treasury.bankAccounts
            val base = accounts.map { it.baseCurrencyCode }.distinct().singleOrNull()
            if (accounts.isEmpty()) item("treasury") {
                Text(lang.tr("لا توجد صناديق أو حسابات بنكية نشطة.", "No active cash or bank accounts."))
            } else if (base != null) item("treasury") {
                ReportSection(lang.tr("أرصدة الحسابات النشطة", "Active account balances")) {
                    if (treasury.cashAccounts.isNotEmpty())
                        ReportLine(lang.tr("إجمالي الصناديق النشطة", "Active cash accounts total"), money(treasury.totalCashBase, base))
                    if (treasury.bankAccounts.isNotEmpty())
                        ReportLine(lang.tr("إجمالي الحسابات البنكية النشطة", "Active bank accounts total"), money(treasury.totalBankBase, base))
                }
            }
            items(accounts, key = { "account-" + it.publicId.value }) { account ->
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.medium)
                    .padding(14.dp)) {
                    val native = account.balanceCurrency.takeIf { account.currencyBalanceAvailable }
                    ReportLine(account.name, if (native == null) money(account.balanceBase, account.baseCurrencyCode)
                        else money(native, account.currencyCode))
                    if (account.currencyCode != account.baseCurrencyCode) {
                        Text(if (native == null) lang.tr("الرصيد بعملة الحساب غير متاح", "Account-currency balance unavailable")
                            else lang.tr("بالعملة الأساسية", "In base currency") + " " + money(account.balanceBase, account.baseCurrencyCode),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReportSection(title: String, date: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
        Column {
            Column(Modifier.fillMaxWidth().background(TraderTheme.palette.band).padding(14.dp)) {
                Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                date?.let { Text("\u2066$it\u2069", style = MaterialTheme.typography.bodyMedium) }
            }
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable
private fun ReportValue(amount: String, tag: String) {
    Text(amount, Modifier.testTag(tag), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable
internal fun ReportLine(label: String, amount: String, tag: String? = null) {
    AmountLine(label, amount, if (tag == null) Modifier else Modifier.testTag(tag))
}

@Composable
internal fun TraderUiState.savedCountLabel(saved: SavedCount? = null): String? {
    val original = saved ?: remember(activeShiftCloseDraft) { SavedCount.from(activeShiftCloseDraft) }
    val status = readStatus[TraderScreen.FINANCIAL_REPORTS]
    val drawer = liveShiftSummary?.approvedCashAccountId.takeUnless {
        status == ReadStatus.LOADING || status == ReadStatus.FAILED
    }
    return original?.label(language, drawer)
}

@Composable
private fun CashCount(
    state: TraderUiState, shift: LiveShiftSummary?, feedback: CountFeedback?, open: (Boolean) -> Unit
) {
    val lang = state.language
    val fresh = feedback?.takeIf { it.outcome == CountFeedback.Outcome.SAVED }?.saved
    val last = state.shiftCloseSuccessSnapshot?.takeIf {
        it.observationRecorded && it.success && shift != null &&
            it.shiftDate == shift.shiftDate && it.currency == shift.currency &&
            fresh?.matches(shift) != false
    }
    val recovering = state.isShiftCloseRecovering
    Column(Modifier.fillMaxWidth().testTag("live_shift_close_card"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(lang.tr("عدّ النقد", "Cash count"), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        val context = when {
            recovering && !state.isShiftCloseDialogOpen -> state.savedCountLabel()
            feedback?.saved == null -> null
            // A matching, visible receipt already shows the current count and its date.
            fresh != null && last != null -> null
            else -> state.savedCountLabel(feedback.saved)
        }
        val status = when {
            feedback != null -> feedback.message(lang)
            recovering -> lang.tr("نحتاج إلى التحقّق من نتيجة العدّ الأخير.", "Check the result of your last count.")
            last?.isShiftClosed == true -> lang.tr("الوردية مغلقة.", "Shift closed.")
            last != null -> lang.tr("تم حفظ العدّ. الوردية ما زالت مفتوحة.", "Count saved. The shift is still open.")
            else -> lang.tr("لا يوجد عدّ مؤكّد لهذه الوردية.", "No confirmed count for this shift.")
        }
        val result = buildString {
            append(status)
            if (context != null) append("\n$context")
            // A legacy request did not bind its saved date to the server's business date.
            val recorded = feedback?.recordedDate
            if (recorded != null && recorded != feedback.saved?.date && (context != null || last == null)) {
                append("\n" + lang.tr("سُجّل ليوم", "Recorded for") + " \u2066$recorded\u2069")
            }
        }
        Text(result, Modifier.testTag("shift_close_status_text").semantics {
            if (feedback != null) liveRegion = LiveRegionMode.Polite
        }, fontWeight = FontWeight.SemiBold)
        if (last != null && !recovering) {
            if (feedback != null && feedback.recordedDate == null) {
                Text(lang.tr("آخر عدّ مؤكّد لهذه الوردية", "Last confirmed count for this shift"))
            }
            val variance = last.variance
            val small = WesternFormatters.isSubCent(variance)
            val magnitude = if (small) WesternFormatters.humanSubCentThreshold else variance.abs()
            val amount = WesternFormatters.formatReceiptMoneyBidi(magnitude, last.currency, lang)
            val varianceText = when {
                variance.signum() == 0 -> lang.tr("مطابق للرصيد الدفتري", "Matches the book balance") + " · " + amount
                variance.signum() > 0 && small -> lang.tr("زيادة أقل من $amount", "Over by less than $amount")
                variance.signum() < 0 && small -> lang.tr("نقص أقل من $amount", "Short by less than $amount")
                variance.signum() > 0 -> lang.tr("زيادة $amount", "Over by $amount")
                else -> lang.tr("نقص $amount", "Short by $amount")
            }
            Text(varianceText, Modifier.testTag("shift_cash_variance_text"))
            Text(lang.tr("النقد المعدود", "Counted cash") + " " +
                WesternFormatters.formatReceiptMoneyBidi(last.countedCash, last.currency, lang))
            if (context == null || feedback?.recordedDate == null) Text("\u2066${last.shiftDate}\u2069", style = MaterialTheme.typography.bodyMedium)
        }
        Text(lang.tr("العدّ لا يغيّر رصيد الصندوق.", "A count doesn’t change the drawer balance."))
        if (feedback?.saved != null && last == null && shift != null) {
            Text(lang.tr("الوردية الحالية", "Current shift") + " \u2066${shift.shiftDate}\u2069")
        }
        if (!recovering && shift?.expectedCash != null && shift.approvedCashAccountId == null) {
            Text(lang.tr("تعذّر تحديد الصندوق. حدّث التقرير قبل العدّ.",
                "Couldn’t identify the drawer. Refresh the report before counting."))
        }
        if (recovering || (last?.isShiftClosed != true && shift?.expectedCash != null && shift.approvedCashAccountId != null)) {
            StitchPrimaryButton(onClick = { open(true) }, enabled = !state.isNetworkOffline && !state.isShiftCloseSubmitting,
                modifier = Modifier.heightIn(min = 48.dp).testTag("open_shift_close_dialog_button")) {
                Text(when {
                    recovering -> lang.tr("تحقّق من العدّ", "Check count")
                    last != null -> lang.tr("عدّ جديد", "New count")
                    else -> lang.tr("سجّل العدّ", "Record count")
                })
            }
        }
    }
}

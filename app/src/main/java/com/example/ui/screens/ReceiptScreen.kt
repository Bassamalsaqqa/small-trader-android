package com.example.ui.screens

import com.example.ui.components.TraderDialog
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.*
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.ui.theme.TraderTheme
import com.example.ui.components.AmountLine
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.needsPostedLines
import java.math.BigDecimal
import kotlinx.coroutines.launch

@Composable
fun ReceiptScreen(
    state: TraderUiState,
    onPrintReceipt: () -> Unit,
    onOpenPrinterSettings: () -> Unit = {},
    onStartNewSale: () -> Unit,
    onBackToHome: () -> Unit,
    onOpenCustomerAccount: ((Customer) -> Unit)? = null,
    onRetryReceiptDetail: (() -> Unit)? = null,
    canExportReceipt: () -> Boolean = { state.currentSession.isDemoSession && !state.isScopeInvalidated },
    verifyReceiptExport: suspend () -> Boolean = { false }
) {
    val lang = state.language
    val demo = state.currentSession.isDemoSession
    val receipt = state.activeReceipt
    if (state.invoiceHistoryRestricted && (receipt == null || !state.canReviewReceipt(receipt))) {
        Column(Modifier.fillMaxSize().padding(16.dp).testTag("receipt_access_denied"),
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(lang.tr("لا تملك صلاحية عرض الفواتير.", "You don’t have access to invoices."),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            StitchTonalButton(onClick = onBackToHome,
                modifier = Modifier.heightIn(min = 48.dp).testTag("receipt_home_button")) {
                Text(lang.tr("رجوع", "Back"))
            }
        }
        return
    }
    if (receipt == null || state.isScopeInvalidated) {
        Box(Modifier.fillMaxSize().testTag("receipt_screen"), contentAlignment = Alignment.Center) {
            Text(lang.tr("لا توجد وثيقة محددة", "No document selected"))
        }
        return
    }

    val detail = matchingReceiptDetail(receipt, state.selectedInvoiceDetail)
    val doc = remember(receipt, detail, state.businessInfo, lang, demo) {
        ReviewedReceipt(receipt, detail, state.businessInfo, lang, demo)
    }
    val totals = doc.amounts
    val history = !state.isNewlyCompletedSale && state.screenHistory.isNotEmpty()
    val backLabel = if (history) lang.tr("رجوع", "Back") else lang.tr("الرئيسية", "Home")
    val retry = onRetryReceiptDetail?.takeIf {
        !demo && !state.invoiceHistoryRestricted && receipt.serverInvoiceUlid != null
    }
    val scroll = rememberScrollState()
    var expanded by if (demo) rememberSaveable(receipt.id) { mutableStateOf(false) }
        else remember(doc, state.currentSession, state.currentScreen) { mutableStateOf(false) }
    var previewReturn by remember(receipt.id) { mutableStateOf(false) }

    if (!totals.canIssueDocument) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp).testTag("receipt_unissued_document"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(totals.unissuedLabel(lang).orEmpty(), Modifier.testTag("receipt_lifecycle_status"),
                style = MaterialTheme.typography.titleLarge)
            Text(doc.number, style = androidx.compose.material3.LocalTextStyle.current.copy(
                textDirection = androidx.compose.ui.text.style.TextDirection.Content
            ))
            Text(lang.tr("الإجمالي", "Total") + ": " +
                WesternFormatters.formatReceiptMoneyBidi(totals.netTotalExact, totals.txCurrency, lang))
            Text(lang.tr("يمكن مشاركة الإيصال بعد تأكيد ترحيل الفاتورة.",
                "You can share a receipt once the invoice is confirmed."))
            if (totals.documentLifecycle == ReceiptDocumentLifecycle.UNKNOWN && retry != null) {
                ReceiptDetailRetry(lang, state.isLoadingInvoiceDetail, retry)
            }
            StitchTonalButton(onClick = onBackToHome, modifier = Modifier.heightIn(min = 48.dp)) { Text(backLabel) }
        }
        return
    }

    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360
    Column(Modifier.fillMaxSize().testTag("receipt_screen")) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
                ReceiptSummary(state, doc, receipt, compact)
                doc.summaryNotice?.let {
                    Text(it, Modifier.testTag("receipt_summary_notice"), style = MaterialTheme.typography.bodyMedium)
                }
                val checkoutReview = receipt.needsPostedLines && detail?.lines.isNullOrEmpty() &&
                    !state.isNetworkOffline && !state.isPaymentUnverifiedHold && state.currentSession.canReadInvoices()
                if (retry != null && (state.isLoadingInvoiceDetail || doc.summaryNotice != null || checkoutReview)) {
                    ReceiptDetailRetry(lang, state.isLoadingInvoiceDetail, retry, checkoutReview)
                }
                if (!expanded) {
                    doc.lines.take(3).forEach {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(it.productName, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Text("\u2066× ${WesternFormatters.formatQuantity(it.quantity)}\u2069",
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (doc.lines.size > 3) Text(lang.tr("و\u2066${doc.lines.size - 3}\u2069 أصناف أخرى", "And ${doc.lines.size - 3} more items"))
                }
                StitchTonalButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("toggle_invoice_details_button")
                ) {
                    Text(when {
                        expanded -> lang.tr("إخفاء التفاصيل", "Hide details")
                        doc.summaryNotice != null -> lang.tr("مراجعة الملخّص", "Review summary")
                        else -> lang.tr("مراجعة الإيصال", "Review receipt")
                    })
                }
                if (expanded) ReceiptPaper(doc, lang, state.receiptPaperWidthMm)
                if (!state.isLoadingInvoiceDetail) {
                    val blocked = state.receiptExportBlock() ?: if (demo || expanded) null else
                        lang.tr("راجع الوثيقة قبل النسخ أو المشاركة.", "Review the document before copying or sharing.")
                    key(doc, state.currentSession, expanded, blocked) {
                        ReceiptActions(doc, lang, demo, blocked, { (demo || expanded) && canExportReceipt() }, verifyReceiptExport)
                    }
                }
                val customerId = detail?.customerId ?: receipt.customerId
                if (onOpenCustomerAccount != null && customerId != null &&
                    (demo || state.currentSession.permissions?.contains("customers.view") == true)) {
                    state.customers.firstOrNull { it.id == customerId }?.let { customer ->
                        TextButton(onClick = { onOpenCustomerAccount(customer) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("receipt_open_customer_button")) {
                            Text(lang.tr("حساب الزبون", "Customer account"))
                        }
                    }
                }
                if (demo) {
                    DemoReceiptControls(state, onPrintReceipt, onOpenPrinterSettings) { previewReturn = true }
                }
            }
        }
        HorizontalDivider()
        Surface(color = MaterialTheme.colorScheme.surface) {
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                StitchTonalButton(onClick = onBackToHome,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("receipt_home_button")) { Text(backLabel) }
                if (MerchantAction.SALE.allowed(state.currentSession)) {
                    StitchPrimaryButton(onClick = onStartNewSale,
                        modifier = Modifier.weight(1.25f).heightIn(min = 48.dp).testTag("receipt_new_sale_button")) {
                        Text(if (state.basket.isNotEmpty()) lang.tr("متابعة البيع", "Resume sale")
                            else lang.tr("بيع جديد", "New sale"))
                    }
                }
            }
        }
    }
    if (demo && previewReturn) SalesReturnPreviewDialog(receipt, doc.number, lang) { previewReturn = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptSummary(state: TraderUiState, doc: ReviewedReceipt, receipt: InvoiceRecord, compact: Boolean) {
    val lang = state.language
    val a = doc.amounts
    val fresh = state.isNewlyCompletedSale
    val status = when {
        doc.warning != null -> doc.warning
        a.isVoid -> lang.tr("فاتورة ملغاة", "Voided Invoice")
        a.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ->
            lang.tr("مرتجع بالكامل دون سداد", "Returned in Full (Unpaid)")
        a.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ->
            lang.tr("مسوّاة دون سداد", "Settled Without Payment")
        a.hasReturns && a.isPaidInFull -> lang.tr("مسوّاة مع مرتجع", "Settled with a return")
        a.isPaidInFull && a.paidExact < a.netTotalExact -> lang.tr("فاتورة مسوّاة", "Settled invoice")
        a.isCashFull -> lang.tr("مدفوعة نقداً", "Paid Cash")
        a.isPaidInFull -> lang.tr("مدفوعة بالكامل", "Paid in Full")
        a.isPartial -> lang.tr("دفع جزئي والباقي على الحساب", "Partial Payment & Credit")
        fresh -> lang.tr("تم تسجيل البيع الآجل بالذمة", "Credit Invoice Posted")
        else -> lang.tr("على حساب الزبون", "On Credit")
    }
    val confirmed = !doc.provisional && !a.isVoid && a.isPaidInFull
    val direct = canShowDirectLocalCashTender(receipt, a)
    val change = direct && receipt.changeReturnedExact.signum() > 0
    val due = !a.isVoid && a.remainingDueExact.signum() > 0
    val code = if (fresh) "receipt_completion_banner" else "receipt_historical_banner"
    Surface(shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().testTag(code)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 4.dp)) {
            Text(status, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                color = if (confirmed) TraderTheme.financial.income else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold)
            doc.delivery?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(doc.number, modifier = Modifier.testTag(if (doc.provisional) "provisional_sale_reference" else "receipt_number"),
                    style = MaterialTheme.typography.titleMedium.copy(
                        textDirection = androidx.compose.ui.text.style.TextDirection.Content
                    ))
                if (doc.date.isNotBlank()) Text("\u2066${doc.date}\u2069", style = MaterialTheme.typography.bodyMedium)
            }
            if (doc.customer.isNotBlank()) {
                val customer = android.text.BidiFormatter.getInstance(lang.isRtl).unicodeWrap(doc.customer)
                Text(lang.tr("الزبون", "Customer") + ": " + customer)
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            @Composable fun line(label: String, value: BigDecimal, key: Boolean = false, total: Boolean = false) {
                ReceiptAmount(label, WesternFormatters.formatReceiptMoneyBidi(value, a.txCurrency, lang), key, total)
            }
            line(lang.tr("إجمالي الفاتورة", "Net Invoice Total"), a.netTotalExact, !change && !due, true)
            if (!a.isVoid) {
                if (direct) {
                    line(lang.tr("استلمت نقداً", "Cash Tendered"), receipt.cashReceivedExact)
                    if (change) line(lang.tr("أرجع للزبون", "Change Returned"), receipt.changeReturnedExact, true)
                } else {
                    if (a.paidExact.signum() > 0 || a.hasReturns) line(lang.tr("المسدّد", "Paid"), a.paidExact)
                    if (a.hasReturns) line(lang.tr("المرتجع", "Returned"), requireNotNull(a.returnedExact))
                    if (a.isPaidInFull && !receipt.hasLocalTenderDetails) {
                        Text(lang.tr("تفاصيل المقبوض والباقي غير متاحة", "Tender & Change: Unavailable"))
                    } else if (receipt.hasLocalTenderDetails && receipt.cashReceivedExact.signum() > 0 && (a.isPaidInFull || a.isPartial)) {
                        line(lang.tr("المقبوض عند الإصدار", "Cash Tendered at Issue"), receipt.cashReceivedExact)
                        if (receipt.changeReturnedExact.signum() > 0)
                            line(lang.tr("الباقي عند الإصدار", "Change Returned at Issue"), receipt.changeReturnedExact)
                    }
                }
                if (due) line(lang.tr("المتبقي على هذه الفاتورة", "Debited to Customer · This invoice"), a.remainingDueExact, true)
            }
            if (a.taxExact != null && a.taxExact.signum() > 0) line(lang.tr("الضريبة", "Tax"), a.taxExact)
            if (a.discountExact.signum() > 0) line(lang.tr("الخصم", "Discount"), a.discountExact.negate())
        }
    }
}

@Composable
private fun ReceiptAmount(label: String, value: String, key: Boolean, total: Boolean) {
    val tag = if (total) Modifier.testTag("receipt_net_total_value") else Modifier
    if (total || key) {
        val p = TraderTheme.palette
        Surface(color = if (total) p.total else p.balance,
            contentColor = if (total) p.onTotal else p.onBalance, shape = MaterialTheme.shapes.small) {
            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                AmountLine(label, value, tag, prominent = true, valueColor = LocalContentColor.current)
            }
        }
    } else AmountLine(label, value, tag)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReceiptPaper(doc: ReviewedReceipt, lang: AppLanguage, widthMm: Int) {
    val currency = WesternFormatters.formatReceiptCurrencyTag(doc.amounts.txCurrency, lang)
    Surface(modifier = Modifier.widthIn(max = if (widthMm == 58) 380.dp else 480.dp)
        .fillMaxWidth().testTag("thermal_receipt_paper"), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            doc.summaryNotice?.let { Text(it, Modifier.testTag("paper_summary_notice")) }
            if (doc.storeName.isNotBlank()) Text(doc.storeName, style = MaterialTheme.typography.titleLarge)
            if (doc.contact.isNotBlank()) {
                val phone = doc.phone.takeIf { it.isNotBlank() }?.let { "\u2066$it\u2069" }
                Text(listOfNotNull(doc.city.takeIf { it.isNotBlank() }, phone).joinToString(" • "))
            }
            if (doc.taxNumber.isNotBlank()) Text(lang.tr("الرقم الضريبي", "Tax number") + ": \u2066${doc.taxNumber}\u2069")
            HorizontalDivider()
            Text(doc.title, style = MaterialTheme.typography.titleMedium)
            Text(doc.number, style = androidx.compose.material3.LocalTextStyle.current.copy(
                textDirection = androidx.compose.ui.text.style.TextDirection.Content
            ))
            doc.delivery?.let { Text(it) }
            if (doc.date.isNotBlank()) Text("\u2066${doc.date}\u2069")
            if (doc.customer.isNotBlank()) Text(doc.customer)
            if (doc.cashier.isNotBlank()) Text(lang.tr("الكاشير", "Cashier") + ": " + doc.cashier)
            HorizontalDivider()
            Text(lang.tr("المبلغ ($currency)", "Amount ($currency)"), style = MaterialTheme.typography.labelLarge)
            doc.lines.forEachIndexed { index, row ->
                Text("${index + 1}. ${row.productName}", fontWeight = FontWeight.SemiBold)
                val price = WesternFormatters.formatReceiptMoneyBidi(row.unitPrice, doc.amounts.txCurrency, lang)
                val amount = WesternFormatters.formatReceiptMoneyBidi(row.lineTotal, doc.amounts.txCurrency, lang)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("\u2066${WesternFormatters.formatQuantity(row.quantity)}\u2069${row.unitSuffix}")
                    Text("× $price")
                    Text("= $amount")
                }
            }
            if (doc.lines.isNotEmpty()) HorizontalDivider()
            doc.footer.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                val label = line.substringBefore(": ")
                val value = line.substringAfter(": ")
                Text(if (value.startsWith('\u2066')) line else "$label: \u2068$value\u2069")
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReceiptActions(
    document: ReviewedReceipt,
    lang: AppLanguage,
    demo: Boolean,
    blocked: String?,
    canExport: () -> Boolean,
    verify: suspend () -> Boolean
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var feedback by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    fun deliver(share: Boolean, reviewed: String) {
        feedback = if (share) {
            val title = if (document.summaryNotice != null) lang.tr("مشاركة الملخّص", "Share summary")
                else lang.tr("مشاركة الفاتورة / الإيصال", "Share Invoice / Receipt")
            if (context.openTextChooser(title, reviewed)) {
                lang.tr("تم تجهيز نص الوثيقة للمشاركة (${document.number})",
                    "Document text prepared for sharing (${document.number})")
            } else {
                lang.tr("تعذّر فتح خيارات المشاركة. حاول مجدداً أو اختر «نسخ».",
                    "Couldn’t open sharing options. Try again or choose Copy.")
            }
        } else try {
            clipboard.setText(AnnotatedString(reviewed))
            lang.tr("تم نسخ نص الوثيقة للحافظة", "Document text copied to clipboard")
        } catch (_: RuntimeException) {
            lang.tr("تعذّر النسخ. حاول مجدداً أو اختر «مشاركة».", "Couldn’t copy. Try again or choose Share.")
        }
    }
    fun export(share: Boolean) {
        if (checking || blocked != null) return
        val reviewed = document.text
        if (reviewed.isBlank() || !canExport()) {
            feedback = lang.documentReviewRequired()
            return
        }
        if (demo) return deliver(share, reviewed)
        checking = true
        feedback = lang.tr("جارٍ التحقق من الفاتورة…", "Checking invoice…")
        scope.launch {
            try {
                val verified = lifecycle.verifyForHandoff(verify)
                if (verified && canExport()) deliver(share, reviewed)
                else feedback = lang.tr(
                    "تعذّر التحقق من الفاتورة. تأكد من الاتصال والصلاحيات ثم أعد فتحها ومراجعتها.",
                    "Couldn’t verify this invoice. Check your connection and access, then reopen and review it."
                )
            } finally {
                checking = false
            }
        }
    }
    val enabled = blocked == null && !checking
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StitchTonalButton(enabled = enabled, onClick = { export(true) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("share_receipt_button")) {
            Text(lang.tr("مشاركة", "Share"))
        }
        StitchTonalButton(enabled = enabled, onClick = { export(false) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("copy_receipt_text_button")) {
            Text(lang.tr("نسخ", "Copy"))
        }
    }
    (blocked ?: feedback)?.let {
        val requester = remember { BringIntoViewRequester() }
        Text(it, Modifier.bringIntoViewRequester(requester).testTag("receipt_share_feedback")
            .semantics { liveRegion = LiveRegionMode.Polite })
        if (blocked == null) LaunchedEffect(it) { requester.bringIntoView() }
    }
}

@Composable
private fun DemoReceiptControls(
    state: TraderUiState, print: () -> Unit, settings: () -> Unit, previewReturn: () -> Unit
) {
    val lang = state.language
    val error = state.printerStatus == PrinterStatus.ERROR || state.printerStatus == PrinterStatus.DISCONNECTED || state.connectedPrinter == null
    if (error) Text(lang.tr("طابعة العرض غير متصلة", "Demo printer disconnected"),
        Modifier.testTag("printer_unavailable_banner"))
    if (state.printerStatus == PrinterStatus.PRINTED_SUCCESS)
        Text(lang.tr("اكتملت محاكاة الطباعة", "Print simulation complete"))
    TextButton(onClick = print, enabled = !error,
        modifier = Modifier.heightIn(min = 48.dp).testTag("print_bluetooth_receipt_button")) {
        Text(lang.tr("محاكاة طباعة الإيصال", "Simulate receipt printing"))
    }
    TextButton(onClick = settings, modifier = Modifier.heightIn(min = 48.dp).testTag("receipt_printer_settings_button")) {
        Text(lang.tr("إعدادات محاكاة الطباعة", "Demo printer settings"))
    }
    TextButton(onClick = previewReturn, modifier = Modifier.heightIn(min = 48.dp).testTag("open_sales_return_preview_button")) {
        Text(lang.tr("معاينة مرتجع تجريبي", "Preview a sample return"))
    }
}

@Composable
private fun ReceiptDetailRetry(lang: AppLanguage, loading: Boolean, retry: () -> Unit, checkout: Boolean = false) {
    StitchTonalButton(
        onClick = retry,
        enabled = !loading,
        modifier = Modifier.heightIn(min = 48.dp).testTag("receipt_detail_retry")
    ) {
        Text(if (loading) lang.tr("جارٍ تحميل التفاصيل…", "Loading details…")
            else if (checkout) lang.tr("تحميل الفاتورة المرحّلة", "Load posted invoice")
            else lang.tr("إعادة تحميل التفاصيل", "Reload details"))
    }
}

@Composable
private fun SalesReturnPreviewDialog(
    receipt: InvoiceRecord,
    documentNumber: String,
    lang: AppLanguage,
    onDismiss: () -> Unit
) {
    val firstLine = receipt.items.firstOrNull()
    val txCurrency = receipt.normalizedCurrency
    val sampleReturnAmountExact = firstLine?.unitPriceExact ?: receipt.netTotalExact
    val sampleReturnFormatted = WesternFormatters.formatReceiptMoneyBidi(sampleReturnAmountExact, txCurrency, lang)
    TraderDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = lang.tr(
                    "معاينة مرتجع مبيعات / إشعار دائن ($documentNumber)",
                    "Sales Return / Credit Note Preview ($documentNumber)"
                ),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = TraderTheme.financial.warningContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = lang.tr(
                            "للمعاينة فقط. لا تُعاد البضاعة أو النقود من هنا.",
                            "Preview only. This screen cannot return stock or refund money."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                Text(
                    text = lang.tr("الأصناف القابلة للإرجاع من الوثيقة:", "Returnable Lines on Document:"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
                receipt.items.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.product.name(lang),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                )
                                Text(
                                    text = "${lang.tr("المباع:", "Sold:")} ${WesternFormatters.formatQuantity(item.quantity)} × ${WesternFormatters.formatReceiptMoneyBidi(item.unitPriceExact, txCurrency, lang)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = WesternFormatters.formatReceiptMoneyBidi(item.lineTotalExact, txCurrency, lang),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                HorizontalDivider()

                val canCashRefund = receipt.settledPaidExact.signum() > 0 &&
                    (receipt.isPaidInFull || receipt.remainingDebitExact.signum() <= 0) &&
                    receipt.serverPaymentStatus != "ON_CREDIT"
                Text(
                    text = if (canCashRefund) {
                        lang.tr(
                            "الأثر المالي المتوقع عند إرجاع وحدة واحدة: رد نقدي $sampleReturnFormatted من الصندوق + إعادة +1 للمخزون.",
                            "Projected impact for 1-unit return: Cash refund of $sampleReturnFormatted + restock +1 unit."
                        )
                    } else {
                        lang.tr(
                            "الأثر المالي المتوقع عند إرجاع وحدة واحدة: إشعار دائن يخفض ذمة الزبون بمقدار $sampleReturnFormatted + إعادة +1 للمخزون.",
                            "Projected impact for 1-unit return: Credit note reducing customer debt by $sampleReturnFormatted + restock +1 unit."
                        )
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = TraderTheme.financial.income,
                    modifier = Modifier.testTag("sales_return_impact_summary")
                )
            }
        },
        confirmButton = {
            StitchPrimaryButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("close_sales_return_preview_button")
            ) {
                Text(lang.tr("إغلاق المعاينة", "Close Preview"))
            }
        }
    )
}

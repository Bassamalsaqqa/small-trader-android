package com.example.ui.screens

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.example.data.mobile.merchantread.LiveInvoiceRecord
import java.math.BigDecimal
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsBluetooth
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppLanguage
import com.example.model.BusinessInfo
import com.example.model.Customer
import com.example.model.InvoicePaymentStatus
import com.example.model.InvoiceRecord
import com.example.model.PrinterStatus
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import java.math.RoundingMode

private enum class InvoiceHistoryFilter {
    ALL,
    PAID,
    PARTIAL,
    ON_CREDIT,
    SETTLED
}

/**
 * Native Material3 Receipt & Invoice Detail Screen (Stage 3 Checkout).
 *
 * Grounded in Stitch Project 15641450350510420845 / ST-13 (Receipt / Success):
 * 1. Centered Confident Success Hero (Newly Completed Sale):
 *    - Circular success badge (#14804A on #E8F5E9) with CheckCircle icon.
 *    - Dominant "تم تسجيل البيع بنجاح" headline.
 *    - Isolated bidi-safe invoice code and payment status pill.
 * 2. Historical Document State:
 *    - Clean archived banner (receipt_historical_banner) with zero completion celebration.
 *    - Detailed payment settlement status (Paid in full, Partial, or On Credit).
 * 3. Tasteful Compact Digital Paper Receipt Card (ST-13 Section 3):
 *    - Store identity header, timestamp, cashier attribution.
 *    - Compact itemized lines with Western digits and bidi-safe ₪.
 *    - Subtotal, discounts, and dominant net total (24sp bold).
 *    - Cash / Credit tender breakdown box.
 * 4. Collapsible Detailed Thermal Paper Preview (toggle_invoice_details_button).
 * 5. Secondary Actions Row (ST-13 Section 4, 48dp height buttons):
 *    - Simulated thermal bluetooth printing, paper width settings, Android system text share, copy text.
 *    - Sales return / credit note preview.
 * 6. Primary Next Action Dock (ST-13 Section 5):
 *    - Fixed prominent CTA "بدء بيع جديد" (receipt_new_sale_button).
 *    - Clean secondary "العودة للرئيسية" (receipt_home_button).
 */
@Composable
fun ReceiptScreen(
    state: TraderUiState,
    onPrintReceipt: () -> Unit,
    onOpenPrinterSettings: () -> Unit = {},
    onStartNewSale: () -> Unit,
    onBackToHome: () -> Unit,
    onShareReceipt: ((InvoiceRecord) -> String)? = null,
    onCopyReceipt: ((InvoiceRecord) -> String)? = null,
    onOpenCustomerAccount: ((Customer) -> Unit)? = null,
    canExportReceipt: () -> Boolean = { state.currentSession.isDemoSession && !state.isScopeInvalidated }
) {
    val lang = state.language
    val receipt = state.activeReceipt ?: state.invoices.firstOrNull()
    val scrollState = rememberScrollState()
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var shareFailed by remember(receipt?.id, lang) { mutableStateOf(false) }
    var localActionFeedback by remember(receipt?.id, lang) { mutableStateOf<String?>(null) }
    fun exportAllowed(): Boolean {
        if (canExportReceipt()) return true
        shareFailed = true
        localActionFeedback = lang.documentReviewRequired()
        return false
    }
    var isSalesReturnPreviewOpen by remember(receipt?.id) { mutableStateOf(false) }
    var isInvoiceDetailsExpanded by rememberSaveable(receipt?.id) { mutableStateOf(false) }

    if (receipt == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .testTag("receipt_screen"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp)
                )
                Text(
                    text = lang.tr("لا توجد وثيقة محددة", "No document selected"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val linkedCustomer = remember(receipt.customerId, state.customers) {
        receipt.customerId?.let { cid -> state.customers.firstOrNull { it.id == cid } }
    }
    val liveDetail = matchingReceiptDetail(receipt, state.selectedInvoiceDetail)
    val detailLines = liveDetail?.thermalReceipt?.lines?.takeIf { it.isNotEmpty() } ?: liveDetail?.lines ?: emptyList()
    val isPendingSync = receipt.outboxStatus != null || (receipt.serverInvoiceUlid == null && !state.currentSession.isDemoSession)
    val amounts = remember(receipt, liveDetail) { resolveReceiptAmounts(receipt, liveDetail) }
    val displayCurrency = amounts.txCurrency
    val displayNetTotal = WesternFormatters.formatReceiptMoneyBidi(amounts.netTotalExact, displayCurrency, lang)
    val displayRemainingDebit = WesternFormatters.formatReceiptMoneyBidi(amounts.remainingDueExact, displayCurrency, lang)

    if (!amounts.canIssueDocument) {
        Column(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                .verticalScroll(scrollState).padding(16.dp).testTag("receipt_unissued_document"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = amounts.unissuedLabel(lang).orEmpty(),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.testTag("receipt_lifecycle_status")
            )
            Text(liveDetail?.invoiceNumber ?: receipt.serverInvoiceNumber
                ?: receipt.localReceiptNumber ?: StitchBidiUtils.formatInvoiceCode(receipt.invoiceNumber))
            Text("${lang.tr("الإجمالي", "Total")}: $displayNetTotal")
            Text(lang.tr("الإيصال والمشاركة والطباعة غير متاحة قبل تأكيد الترحيل.",
                "Receipt, sharing and printing are unavailable until posting is confirmed."))
            OutlinedButton(onClick = onBackToHome, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(lang.tr("العودة للرئيسية", "Back to Home"))
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("receipt_screen")
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Quiet Outcome Hero (Newly Completed Sale vs Historical Document)
            if (state.isNewlyCompletedSale) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("receipt_completion_banner")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = TraderTheme.financial.incomeContainer,
                            modifier = Modifier.size(56.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = TraderTheme.financial.income,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        Text(
                            text = when {
                                receipt.localReceiptNumber != null && receipt.serverInvoiceNumber == null -> lang.tr("تم تسجيل البيع محلياً (معلق)", "Sale Captured Locally (Pending)")
                                amounts.settlementKind == ReceiptSettlementKind.PAID_CASH && !amounts.hasReturns -> lang.tr("تم تسجيل البيع بنجاح", "Sale Completed Successfully")
                                amounts.isPaidInFull && amounts.hasReturns -> lang.tr("تم تسجيل الفاتورة (سداد مع مرتجع)", "Invoice Settled (Paid & Returned)")
                                amounts.isPaidInFull -> lang.tr("تم تسجيل البيع وتحصيله بالكامل", "Sale Recorded — Paid in Full")
                                amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("فاتورة مرتجعة بالكامل (غير مدفوعة)", "Invoice Returned in Full (Unpaid)")
                                amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr("فاتورة مسواة دون سداد نقدي", "Invoice Settled Without Payment")
                                amounts.isVoid -> lang.tr("فاتورة ملغاة", "Voided Invoice")
                                amounts.isPartial -> lang.tr("تم تسجيل البيع بسداد جزئي", "Partial-Payment Sale Posted")
                                else -> lang.tr("تم تسجيل البيع الآجل بالذمة", "Credit Invoice Posted")
                            },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val displayDocNumber = receipt.serverInvoiceNumber
                                ?: receipt.localReceiptNumber
                                ?: StitchBidiUtils.formatInvoiceCode(receipt.invoiceNumber)
                            StitchBadge(
                                text = displayDocNumber,
                                tone = if (receipt.localReceiptNumber != null && receipt.serverInvoiceNumber == null) StitchBadgeTone.WARNING else StitchBadgeTone.PRIMARY
                            )
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            StitchBadge(
                                text = when {
                                    amounts.settlementKind == ReceiptSettlementKind.PAID_CASH && !amounts.hasReturns -> lang.tr("نقداً", "Cash")
                                    amounts.settlementKind == ReceiptSettlementKind.PAID_CASH -> lang.tr("نقداً ومرتجع", "Cash & Return")
                                    amounts.settlementKind == ReceiptSettlementKind.PAID_NON_CASH && amounts.hasReturns -> lang.tr("مدفوع ومرتجع", "Paid & Return")
                                    amounts.isPaidInFull -> lang.tr("مدفوع بالكامل", "Paid in Full")
                                    amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("مرتجع بالكامل", "Returned in Full")
                                    amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr("مسواة", "Settled")
                                    amounts.isVoid -> lang.tr("ملغاة", "Void")
                                    amounts.isPartial -> lang.tr("سداد جزئي", "Partial")
                                    else -> lang.tr("ذمة آجلة", "On Credit")
                                },
                                tone = when {
                                    amounts.isPaidInFull -> StitchBadgeTone.SUCCESS
                                    amounts.isPartial -> StitchBadgeTone.WARNING
                                    amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ||
                                        amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ||
                                        amounts.isVoid -> StitchBadgeTone.NEUTRAL
                                    else -> StitchBadgeTone.DANGER
                                }
                            )
                        }
                    }
                }
            } else {
                // Historical Document Banner (NO completion celebration)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("receipt_historical_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = receipt.serverInvoiceNumber ?: receipt.localReceiptNumber ?: StitchBidiUtils.formatInvoiceCode(receipt.invoiceNumber),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                StitchBadge(
                                    text = when {
                                        amounts.settlementKind == ReceiptSettlementKind.PAID_CASH && !amounts.hasReturns -> lang.tr("مدفوع نقداً", "Paid Cash")
                                        amounts.settlementKind == ReceiptSettlementKind.PAID_CASH -> lang.tr("نقداً ومرتجع", "Paid Cash & Returned")
                                        amounts.settlementKind == ReceiptSettlementKind.PAID_NON_CASH && amounts.hasReturns -> lang.tr("مدفوع ومرتجع", "Paid & Returned")
                                        amounts.isPaidInFull -> lang.tr("مدفوع بالكامل", "Paid in Full")
                                        amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("مرتجع بالكامل", "Returned in Full")
                                        amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr("مسواة (دون سداد)", "Settled (Unpaid)")
                                        amounts.isVoid -> lang.tr("ملغاة", "Void")
                                        amounts.isPartial -> lang.tr("سداد جزئي", "Partial Payment")
                                        else -> lang.tr("ذمة آجلة", "On Credit")
                                    },
                                    tone = when {
                                        amounts.isPaidInFull -> StitchBadgeTone.SUCCESS
                                        amounts.isPartial -> StitchBadgeTone.WARNING
                                        amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ||
                                            amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ||
                                            amounts.isVoid -> StitchBadgeTone.NEUTRAL
                                        else -> StitchBadgeTone.DANGER
                                    }
                                )
                                if (isPendingSync) {
                                    StitchBadge(
                                        text = lang.tr("قيد المزامنة", "Pending Sync"),
                                        tone = StitchBadgeTone.WARNING
                                    )
                                }
                            }
                            val settledPaidLabel = WesternFormatters.formatReceiptMoneyBidi(amounts.paidExact, displayCurrency, lang)
                            val returnedLabel = amounts.returnedExact?.let {
                                WesternFormatters.formatReceiptMoneyBidi(it, displayCurrency, lang)
                            }
                            val isFullAmountPaid = amounts.paidExact.compareTo(amounts.netTotalExact) >= 0
                            Text(
                                text = when {
                                    amounts.settlementKind == ReceiptSettlementKind.PAID_CASH && !amounts.hasReturns && isFullAmountPaid -> lang.tr(
                                        "مسددة نقداً بالكامل ($displayNetTotal) بتاريخ ${receipt.timestamp}",
                                        "Paid in full (Cash $displayNetTotal) on ${receipt.timestamp}"
                                    )
                                    amounts.isPaidInFull && amounts.hasReturns -> lang.tr(
                                        "مسدد $settledPaidLabel • مرتجع ${returnedLabel.orEmpty()} (الإجمالي $displayNetTotal) بتاريخ ${receipt.timestamp}",
                                        "Paid $settledPaidLabel • Returned ${returnedLabel.orEmpty()} (Total $displayNetTotal) on ${receipt.timestamp}"
                                    )
                                    amounts.isPaidInFull && !isFullAmountPaid && amounts.returnedExact == null -> lang.tr(
                                        "مدفوع $settledPaidLabel (الإجمالي $displayNetTotal) • المرتجع غير متاح بتاريخ ${receipt.timestamp}",
                                        "Paid $settledPaidLabel (Total $displayNetTotal) • Returned Unavailable on ${receipt.timestamp}"
                                    )
                                    amounts.isPaidInFull -> lang.tr(
                                        "مسددة بالكامل ($displayNetTotal) بتاريخ ${receipt.timestamp}",
                                        "Paid in full ($displayNetTotal) on ${receipt.timestamp}"
                                    )
                                    amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr(
                                        "مرتجع بالكامل (${returnedLabel.orEmpty()} من $displayNetTotal) • مدفوع $settledPaidLabel بتاريخ ${receipt.timestamp}",
                                        "Returned in full (${returnedLabel.orEmpty()} of $displayNetTotal) • Paid $settledPaidLabel on ${receipt.timestamp}"
                                    )
                                    amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr(
                                        "مسواة دون سداد • مدفوع $settledPaidLabel (الإجمالي $displayNetTotal) بتاريخ ${receipt.timestamp}",
                                        "Settled without payment • Paid $settledPaidLabel (Total $displayNetTotal) on ${receipt.timestamp}"
                                    )
                                    amounts.isVoid -> lang.tr(
                                        "فاتورة ملغاة ($displayNetTotal) بتاريخ ${receipt.timestamp}",
                                        "Voided invoice ($displayNetTotal) on ${receipt.timestamp}"
                                    )
                                    amounts.isPartial && amounts.hasReturns -> lang.tr(
                                        "سداد جزئي: مسدد $settledPaidLabel • مرتجع ${returnedLabel.orEmpty()} • متبقي $displayRemainingDebit (الإجمالي $displayNetTotal)",
                                        "Partial: Paid $settledPaidLabel • Returned ${returnedLabel.orEmpty()} • Remaining $displayRemainingDebit (Total $displayNetTotal)"
                                    )
                                    amounts.isPartial -> lang.tr(
                                        "سداد جزئي: مسدد $settledPaidLabel • متبقي $displayRemainingDebit (الإجمالي $displayNetTotal)",
                                        "Partial: Paid $settledPaidLabel • Remaining $displayRemainingDebit (Total $displayNetTotal)"
                                    )
                                    amounts.hasReturns -> lang.tr(
                                        "ذمة آجلة: مرتجع ${returnedLabel.orEmpty()} • متبقي $displayRemainingDebit (الإجمالي $displayNetTotal)",
                                        "On credit: Returned ${returnedLabel.orEmpty()} • Remaining $displayRemainingDebit (Total $displayNetTotal)"
                                    )
                                    else -> lang.tr(
                                        "فاتورة آجلة بقيمة $displayRemainingDebit بتاريخ ${receipt.timestamp}",
                                        "Credit invoice of $displayRemainingDebit issued on ${receipt.timestamp}"
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (linkedCustomer != null && onOpenCustomerAccount != null) {
                            TextButton(
                                onClick = { onOpenCustomerAccount(linkedCustomer) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("receipt_open_customer_button")
                            ) {
                                Text(
                                    text = lang.tr("دفتر الزبون", "Customer Account"),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                        }
                    }
                }
            }

            // 2. Tasteful Compact Digital Paper Receipt Card (ST-13 Section 3)
            StitchCard(
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Receipt Store Header
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = state.businessInfo.name(lang),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${receipt.timestamp} • ${lang.tr("الكاشير:", "Cashier:")} ${lang.tr(receipt.cashierNameAr, receipt.cashierNameEn)}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (linkedCustomer != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${lang.tr("الزبون:", "Customer:")} ${linkedCustomer.name(lang)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (onOpenCustomerAccount != null && state.isNewlyCompletedSale) {
                                    TextButton(
                                        onClick = { onOpenCustomerAccount(linkedCustomer) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier
                                            .heightIn(min = 36.dp)
                                            .testTag("receipt_open_customer_button")
                                    ) {
                                        Text(
                                            text = lang.tr("دفتر الحساب", "Ledger"),
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 1.dp
                    )

                    // Itemized lines list
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (receipt.items.isNotEmpty()) {
                            receipt.items.forEach { item ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${item.product.name(lang)} (${WesternFormatters.formatQuantity(item.quantity)}×)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = WesternFormatters.formatReceiptMoneyBidi(item.lineTotalExact, displayCurrency, lang),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        } else if (detailLines.isNotEmpty()) {
                            detailLines.forEach { line ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${line.productName} (${WesternFormatters.formatQuantity(line.quantity)}×)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = WesternFormatters.formatReceiptMoneyBidi(line.lineTotal, displayCurrency, lang),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 1.dp
                    )

                    // Financial Summary
                    val summaryHasDiscount = amounts.discountExact.signum() > 0
                    val summaryHasTax = amounts.taxExact != null && amounts.taxExact.signum() > 0
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (summaryHasDiscount || summaryHasTax) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = lang.tr("المجموع الفرعي", "Subtotal"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = WesternFormatters.formatReceiptMoneyBidi(amounts.subtotalExact, displayCurrency, lang),
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (summaryHasTax) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = lang.tr("الضريبة", "Tax"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = WesternFormatters.formatReceiptMoneyBidi(amounts.taxExact, displayCurrency, lang),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            if (summaryHasDiscount) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = lang.tr("خصم", "Discount"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TraderTheme.financial.income
                                    )
                                    Text(
                                        text = "-${WesternFormatters.formatReceiptMoneyBidi(amounts.discountExact, displayCurrency, lang)}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = TraderTheme.financial.income
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(
                                text = if (amounts.isPaidInFull && !amounts.hasReturns && amounts.paidExact.compareTo(amounts.netTotalExact) >= 0) {
                                    lang.tr("صافي الفاتورة المدفوع", "Total Net Paid")
                                } else {
                                    lang.tr("صافي الفاتورة", "Net Invoice Total")
                                },
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = displayNetTotal,
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = MonoFontFamily
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // Cash / Credit Tender Breakdown Box (ST-13)
                    val directLocalCash = canShowDirectLocalCashTender(receipt, amounts)
                    val returnedDisplay = amounts.returnedExact?.let {
                        WesternFormatters.formatReceiptMoneyBidi(it, displayCurrency, lang)
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            when {
                                amounts.isPaidInFull -> {
                                    if (directLocalCash) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = lang.tr("المقبوض نقداً", "Cash Tendered"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = WesternFormatters.formatReceiptMoneyBidi(receipt.cashReceivedExact, displayCurrency, lang),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        if (receipt.changeReturnedExact.signum() > 0) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = lang.tr("الباقي (الفكة المسترجعة)", "Change Returned"),
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                                    color = TraderTheme.financial.income
                                                )
                                                Text(
                                                    text = WesternFormatters.formatReceiptMoneyBidi(receipt.changeReturnedExact, displayCurrency, lang),
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = MonoFontFamily
                                                    ),
                                                    color = TraderTheme.financial.income
                                                )
                                            }
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = if (amounts.isCashFull) lang.tr("المدفوع نقداً", "Cash Paid")
                                                else lang.tr("المدفوع", "Paid"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = WesternFormatters.formatReceiptMoneyBidi(amounts.paidExact, displayCurrency, lang),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        if (amounts.hasReturns && returnedDisplay != null) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = lang.tr("المرتجع", "Returned"),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = returnedDisplay,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontFamily = MonoFontFamily
                                                    ),
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        } else if (amounts.returnedExact == null && amounts.paidExact.compareTo(amounts.netTotalExact) < 0) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = lang.tr("المرتجع", "Returned"),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = lang.tr("غير متاح", "Unavailable"),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        if (receipt.hasLocalTenderDetails && amounts.isCashFull && receipt.cashReceivedExact.signum() > 0) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = lang.tr("المقبوض نقداً عند الإصدار", "Cash Tendered at Issue"),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = WesternFormatters.formatReceiptMoneyBidi(receipt.cashReceivedExact, displayCurrency, lang),
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontWeight = FontWeight.SemiBold,
                                                        fontFamily = MonoFontFamily
                                                    ),
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                            if (receipt.changeReturnedExact.signum() > 0) {
                                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = lang.tr("الباقي للزبون عند الإصدار", "Change Returned at Issue"),
                                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Text(
                                                        text = WesternFormatters.formatReceiptMoneyBidi(receipt.changeReturnedExact, displayCurrency, lang),
                                                        style = MaterialTheme.typography.bodySmall.copy(
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontFamily = MonoFontFamily
                                                        ),
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                            }
                                        } else {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = lang.tr("المقبوض والباقي", "Cash Tendered & Change"),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = lang.tr("غير متاح", "Unavailable"),
                                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                                amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ||
                                    amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ||
                                    amounts.isVoid -> {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = lang.tr("المدفوع", "Paid"),
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = WesternFormatters.formatReceiptMoneyBidi(amounts.paidExact, displayCurrency, lang),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = lang.tr("المرتجع", "Returned"),
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = returnedDisplay ?: lang.tr("غير متاح", "Unavailable"),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = if (returnedDisplay != null) MonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = lang.tr("المتبقي بالذمة", "Remaining Due"),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = displayRemainingDebit,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                                amounts.isPartial -> {
                                    val localCashMatchesPaid = receipt.hasLocalTenderDetails &&
                                        amounts.paidExact.compareTo(receipt.cashReceivedExact) == 0
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = if (localCashMatchesPaid) lang.tr("المقبوض نقداً", "Cash Paid")
                                            else lang.tr("المدفوع", "Paid"),
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = WesternFormatters.formatReceiptMoneyBidi(
                                                if (localCashMatchesPaid) receipt.cashReceivedExact else amounts.paidExact,
                                                displayCurrency,
                                                lang
                                            ),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    if (receipt.hasLocalTenderDetails && !localCashMatchesPaid && receipt.cashReceivedExact.signum() > 0) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = lang.tr("المقبوض نقداً عند الإصدار", "Cash Paid at Issue"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = WesternFormatters.formatReceiptMoneyBidi(receipt.cashReceivedExact, displayCurrency, lang),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (amounts.hasReturns && returnedDisplay != null) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = lang.tr("المرتجع", "Returned"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = returnedDisplay,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                    if (!receipt.hasLocalTenderDetails) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = lang.tr("المقبوض والباقي", "Cash Tendered & Change"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = lang.tr("غير متاح", "Unavailable"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = lang.tr("المتبقي بالذمة الآجلة", "Remaining Due (Credit)"),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                            color = TraderTheme.financial.warning
                                        )
                                        Text(
                                            text = displayRemainingDebit,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = TraderTheme.financial.warning
                                        )
                                    }
                                }
                                else -> {
                                    val upfrontPaid = if (receipt.hasLocalTenderDetails && amounts.paidExact.compareTo(receipt.cashReceivedExact) == 0) {
                                        receipt.cashReceivedExact
                                    } else {
                                        amounts.paidExact
                                    }
                                    if (upfrontPaid.signum() > 0) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = if (receipt.hasLocalTenderDetails) lang.tr("المقبوض نقداً", "Cash Paid")
                                                else lang.tr("المدفوع", "Paid"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = WesternFormatters.formatReceiptMoneyBidi(upfrontPaid, displayCurrency, lang),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    }
                                    if (amounts.hasReturns && returnedDisplay != null) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = lang.tr("المرتجع", "Returned"),
                                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = returnedDisplay,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = lang.tr("المسجل كذمة مستحقة على الزبون", "Debited to Customer"),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                            color = TraderTheme.financial.debit
                                        )
                                        Text(
                                            text = displayRemainingDebit,
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = TraderTheme.financial.debit
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 3. Collapsible Detailed Thermal Paper Content (ST-13 Paper Preview)
            val maxDocWidth = if (state.receiptPaperWidthMm == 58) 380.dp else 480.dp
            val totalLineCount = if (receipt.items.isNotEmpty()) receipt.items.size else detailLines.size
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isInvoiceDetailsExpanded = !isInvoiceDetailsExpanded }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("toggle_invoice_details_button"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column {
                                Text(
                                    text = lang.tr("معاينة الورقة الحرارية للطابعة", "Thermal Paper Preview"),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = lang.tr(
                                        "${WesternFormatters.formatInt(totalLineCount)} أصناف • عرض الورقة ${state.receiptPaperWidthMm} مم",
                                        "${WesternFormatters.formatInt(totalLineCount)} items • ${state.receiptPaperWidthMm}mm paper"
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        IconButton(
                            onClick = { isInvoiceDetailsExpanded = !isInvoiceDetailsExpanded },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (isInvoiceDetailsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isInvoiceDetailsExpanded) lang.tr("طي", "Collapse") else lang.tr("توسيع", "Expand"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = isInvoiceDetailsExpanded,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            InvoiceReceiptDocumentCard(
                                receipt = receipt,
                                business = state.businessInfo,
                                lang = lang,
                                paperWidthMm = state.receiptPaperWidthMm,
                                liveDetail = liveDetail,
                                modifier = Modifier
                                    .widthIn(max = maxDocWidth)
                                    .fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // 4. Secondary Actions Card: Print (Simulated), Share & Return Preview (ST-13 Section 4)
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val demo = state.currentSession.isDemoSession
                    val printer = state.connectedPrinter.takeIf { demo }
                    val isPrinterErrorOrDisconnected =
                        state.printerStatus == PrinterStatus.ERROR ||
                            state.printerStatus == PrinterStatus.DISCONNECTED ||
                            printer == null ||
                            !printer.isPaired

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = lang.tr("مشاركة الإيصال", "Share receipt"),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (demo) Text(
                                text = lang.tr("الطباعة للتجربة فقط", "Printing is simulated"),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (printer != null && printer.isPaired) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Text(
                                    text = "${printer.name} (${state.receiptPaperWidthMm}mm)",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (demo && isPrinterErrorOrDisconnected) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = TraderTheme.financial.warningContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("printer_unavailable_banner")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = TraderTheme.financial.warning,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = when {
                                        state.printerStatus == PrinterStatus.ERROR ->
                                            lang.tr(
                                                "تعذرت محاكاة الطباعة — اضغط زر الطباعة أدناه لإعادة المحاولة",
                                                "Thermal print simulation failed — tap print button below to retry"
                                            )
                                        printer == null ->
                                            lang.tr(
                                                "لا توجد طابعة مقترنة (يتم ضبط الطابعة حصرياً من شاشة الإعدادات)",
                                                "No printer paired (configure printer exclusively in Settings)"
                                            )
                                        else ->
                                            lang.tr(
                                                "طابعة المحاكاة غير متصلة (يتم ضبط الطابعة من شاشة الإعدادات)",
                                                "Simulated printer disconnected (configure in Settings)"
                                            )
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = TraderTheme.financial.warning
                                )
                            }
                        }
                    } else if (demo && state.printerStatus == PrinterStatus.PRINTED_SUCCESS) {
                        Text(
                            text = lang.tr(state.printProgressStepAr, state.printProgressStepEn),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = TraderTheme.financial.income
                        )
                    }

                    localActionFeedback?.let { feedback ->
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (shareFailed) MaterialTheme.colorScheme.error else TraderTheme.financial.income,
                            modifier = Modifier.testTag("receipt_share_feedback")
                                .semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }

                    // Secondary Action Buttons (Accessible >= 48dp touch targets, icon-only print to prevent text wrapping)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Simulated Bluetooth Print (Icon-only >= 48dp, retaining print semantics & testTag)
                        val printContentDesc = when {
                            state.printerStatus == PrinterStatus.ERROR -> lang.tr("إعادة محاولة الطباعة", "Retry Print")
                            receipt.printCount == 0 -> lang.tr("طباعة إيصال", "Print Receipt")
                            else -> lang.tr("إعادة طباعة", "Reprint")
                        }

                        if (demo) Button(
                            onClick = onPrintReceipt,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("print_bluetooth_receipt_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Print,
                                contentDescription = printContentDesc,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        // System Share (WhatsApp / Native Chooser)
                        OutlinedButton(
                            onClick = {
                                val shareText = onShareReceipt?.invoke(receipt)
                                    ?: buildPlainTextDocument(receipt, state.businessInfo, lang, liveDetail)
                                if (!exportAllowed()) return@OutlinedButton
                                shareFailed = !context.openTextChooser(
                                    lang.tr("مشاركة الفاتورة / الإيصال", "Share Invoice / Receipt"), shareText
                                )
                                localActionFeedback = if (shareFailed) {
                                    lang.tr(
                                        "تعذّر فتح خيارات المشاركة. حاول مجدداً أو اختر «نسخ».",
                                        "Couldn’t open sharing options. Try again or choose Copy."
                                    )
                                } else {
                                    lang.tr(
                                        "تم تجهيز نص الوثيقة للمشاركة (${WesternFormatters.formatInvoiceCode(receipt.invoiceNumber)})",
                                        "Document text prepared for sharing (${WesternFormatters.formatInvoiceCode(receipt.invoiceNumber)})"
                                    )
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("share_receipt_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(lang.tr("مشاركة", "Share"))
                        }

                        // Copy Text to Clipboard
                        OutlinedButton(
                            onClick = {
                                val copyText = onCopyReceipt?.invoke(receipt)
                                    ?: buildPlainTextDocument(receipt, state.businessInfo, lang, liveDetail)
                                if (!exportAllowed()) return@OutlinedButton
                                try {
                                    clipboardManager.setText(AnnotatedString(copyText))
                                } catch (_: RuntimeException) {
                                    shareFailed = true
                                    localActionFeedback = lang.tr(
                                        "تعذّر النسخ. حاول مجدداً أو اختر «مشاركة».",
                                        "Couldn’t copy. Try again or choose Share."
                                    )
                                    return@OutlinedButton
                                }
                                shareFailed = false
                                val count = state.receiptCopyCount + 1
                                localActionFeedback = if (count > 1) {
                                    lang.tr(
                                        "تم نسخ نص الوثيقة للحافظة مجدداً (${count}×)",
                                        "Document text copied to clipboard again (${count}×)"
                                    )
                                } else {
                                    lang.tr(
                                        "تم نسخ نص الوثيقة للحافظة",
                                        "Document text copied to clipboard"
                                    )
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("copy_receipt_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(lang.tr("نسخ", "Copy"))
                        }
                    }

                    // Sales Return / Credit Note Preview Button
                    OutlinedButton(
                        onClick = { isSalesReturnPreviewOpen = true },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("open_sales_return_preview_button")
                    ) {
                        Text(
                            text = lang.tr(
                                "معاينة مرتجع مبيعات / إشعار دائن",
                                "Sales Return / Credit Note Preview"
                            ),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }
        }

        // 5. Fixed Primary Next Action Dock (ST-13 Section 5)
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onBackToHome,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("receipt_home_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Home,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (state.isNewlyCompletedSale) {
                            lang.tr("الرئيسية", "Home")
                        } else {
                            lang.tr("رجوع", "Back")
                        }
                    )
                }

                Button(
                    onClick = onStartNewSale,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1.5f)
                        .heightIn(min = 52.dp)
                        .testTag("receipt_new_sale_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PointOfSale,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (state.basketItemCountExact > BigDecimal.ZERO) {
                            lang.tr(
                                "متابعة السلة (${WesternFormatters.formatQuantity(state.basketItemCountExact)})",
                                "Resume Sale (${WesternFormatters.formatQuantity(state.basketItemCountExact)})"
                            )
                        } else {
                            lang.tr("بدء بيع جديد", "Start New Sale")
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }

    if (isSalesReturnPreviewOpen) {
        SalesReturnPreviewDialog(
            receipt = receipt,
            lang = lang,
            onDismiss = { isSalesReturnPreviewOpen = false }
        )
    }
}

@Composable
private fun SalesReturnPreviewDialog(
    receipt: InvoiceRecord,
    lang: AppLanguage,
    onDismiss: () -> Unit
) {
    val firstLine = receipt.items.firstOrNull()
    val txCurrency = receipt.normalizedCurrency
    val sampleReturnAmountExact = firstLine?.unitPriceExact ?: receipt.netTotalExact
    val sampleReturnFormatted = WesternFormatters.formatReceiptMoneyBidi(sampleReturnAmountExact, txCurrency, lang)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = lang.tr(
                    "معاينة مرتجع مبيعات / إشعار دائن (${WesternFormatters.formatInvoiceCode(receipt.invoiceNumber)})",
                    "Sales Return / Credit Note Preview (${WesternFormatters.formatInvoiceCode(receipt.invoiceNumber)})"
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
                            "معاينة تفاعلية: توضح أثر إرجاع صنف من الفاتورة على المخزون وحساب الزبون أو الصندوق.",
                            "Interactive Preview: Illustrates stock and customer/cash credit-note impact when returning an invoice item."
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
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("close_sales_return_preview_button")
            ) {
                Text(lang.tr("إغلاق المعاينة", "Close Preview"))
            }
        }
    )
}

@Composable
private fun InvoiceReceiptDocumentCard(
    receipt: InvoiceRecord,
    business: BusinessInfo,
    lang: AppLanguage,
    paperWidthMm: Int,
    liveDetail: LiveInvoiceRecord? = null,
    modifier: Modifier = Modifier
) {
    val amounts = remember(receipt, liveDetail) { resolveReceiptAmounts(receipt, liveDetail) }
    if (!amounts.canIssueDocument) return
    val txCurrency = amounts.txCurrency
    val currTag = WesternFormatters.formatReceiptCurrencyTag(txCurrency, lang)
    val isPaidFull = amounts.isPaidInFull
    val isPaidCash = amounts.isCashFull && isPaidFull
    val isPartial = amounts.isPartial
    val detailLines = liveDetail?.thermalReceipt?.lines?.takeIf { it.isNotEmpty() } ?: liveDetail?.lines ?: emptyList()
    val totalLineCount = if (receipt.items.isNotEmpty()) receipt.items.size else detailLines.size
    val totalUnitQty = if (receipt.items.isNotEmpty()) {
        WesternFormatters.formatQuantity(receipt.totalQuantityDecimal)
    } else {
        WesternFormatters.formatQuantity(detailLines.fold(BigDecimal.ZERO) { acc, l -> acc.add(l.quantity) })
    }

    val displayNetTotal = WesternFormatters.formatReceiptMoneyBidi(amounts.netTotalExact, txCurrency, lang)
    val displaySubtotal = WesternFormatters.formatReceiptMoneyBidi(amounts.subtotalExact, txCurrency, lang)
    val displayTax = amounts.taxExact?.let { WesternFormatters.formatReceiptMoneyBidi(it, txCurrency, lang) }
    val displayDiscount = WesternFormatters.formatReceiptMoneyBidi(amounts.discountExact, txCurrency, lang)
    val hasDiscount = amounts.discountExact.signum() > 0
    val hasTax = amounts.taxExact != null && amounts.taxExact.signum() > 0
    val displaySettledPaid = WesternFormatters.formatReceiptMoneyBidi(amounts.paidExact, txCurrency, lang)
    val displayReturned = amounts.returnedExact?.let { WesternFormatters.formatReceiptMoneyBidi(it, txCurrency, lang) }
    val displayLocalCash = WesternFormatters.formatReceiptMoneyBidi(receipt.cashReceivedExact, txCurrency, lang)
    val displayRemaining = WesternFormatters.formatReceiptMoneyBidi(amounts.remainingDueExact, txCurrency, lang)
    val isNeutralSettled = amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ||
        amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ||
        amounts.isVoid

    Card(
        modifier = modifier.testTag("thermal_receipt_paper"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Store Identity Header
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = business.name(lang),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = business.city(lang),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = " • ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = business.phone,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "${lang.tr("الرقم الضريبي", "Tax ID")}: ${business.taxNumber} • ${paperWidthMm}mm",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 2. Document Type & Settlement Status Badge
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = when {
                    isPaidCash -> TraderTheme.financial.incomeContainer
                    isPaidFull -> TraderTheme.financial.incomeContainer
                    isPartial -> TraderTheme.financial.warningContainer
                    isNeutralSettled -> MaterialTheme.colorScheme.surfaceVariant
                    else -> TraderTheme.financial.debitContainer
                },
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
                        text = when {
                            isPaidCash && !amounts.hasReturns -> lang.tr("إيصال قبض وفاتورة مبيعات نقدية", "Cash Sales Invoice & Receipt")
                            isPaidCash -> lang.tr("فاتورة مبيعات نقدية (مسواة مع مرتجع)", "Cash Sales Invoice (Settled with Return)")
                            isPaidFull && amounts.hasReturns -> lang.tr("فاتورة مبيعات مدفوعة (مع مرتجع)", "Paid Sales Invoice (Settled with Return)")
                            isPaidFull -> lang.tr("فاتورة مبيعات مدفوعة بالكامل", "Paid Sales Invoice — Settled in Full")
                            amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("فاتورة مبيعات — مرتجع بالكامل (غير مدفوعة)", "Sales Invoice — Returned in Full (Unpaid)")
                            amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr("فاتورة مبيعات — مسواة دون سداد", "Sales Invoice — Settled Without Payment")
                            amounts.isVoid -> lang.tr("فاتورة مبيعات ملغاة", "Voided Sales Invoice")
                            isPartial -> lang.tr("فاتورة مبيعات — سداد جزئي والباقي بالذمة", "Sales Invoice — Partial Payment & Credit")
                            else -> lang.tr("فاتورة مبيعات آجلة — ذمة على الحساب", "Credit Sales Invoice — On Account")
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = when {
                            isPaidCash -> TraderTheme.financial.income
                            isPaidFull -> TraderTheme.financial.income
                            isPartial -> TraderTheme.financial.warning
                            isNeutralSettled -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> TraderTheme.financial.debit
                        },
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = receipt.serverInvoiceNumber ?: receipt.localReceiptNumber ?: WesternFormatters.formatInvoiceCode(receipt.invoiceNumber),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = when {
                            isPaidCash -> TraderTheme.financial.income
                            isPaidFull -> TraderTheme.financial.income
                            isPartial -> TraderTheme.financial.warning
                            isNeutralSettled -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> TraderTheme.financial.debit
                        }
                    )
                }
            }

            // 3. Document Metadata
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DocumentMetaRow(
                    label = lang.tr("رقم الوثيقة:", "Document No:"),
                    value = receipt.serverInvoiceNumber ?: receipt.localReceiptNumber ?: WesternFormatters.formatInvoiceCode(receipt.invoiceNumber),
                    useMono = true
                )
                DocumentMetaRow(
                    label = lang.tr("التاريخ والوقت:", "Date & Time:"),
                    value = receipt.timestamp,
                    useMono = true
                )
                DocumentMetaRow(
                    label = lang.tr("الزبون / البيان:", "Customer / Note:"),
                    value = receipt.customerNote,
                    useMono = false
                )
                DocumentMetaRow(
                    label = lang.tr("المسؤول:", "Cashier:"),
                    value = lang.tr(receipt.cashierNameAr, receipt.cashierNameEn),
                    useMono = false
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 4. Line Items Table Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = lang.tr(
                        "الأصناف (${WesternFormatters.formatInt(totalLineCount)} صنف • $totalUnitQty وحدة)",
                        "Items (${WesternFormatters.formatInt(totalLineCount)} lines • $totalUnitQty units)"
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = lang.tr("المبلغ ($currTag)", "Amount ($currTag)"),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 5. Numbered Line Items
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (receipt.items.isNotEmpty()) {
                    receipt.items.forEachIndexed { index, item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "${index + 1}. ${item.product.name(lang)}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = WesternFormatters.formatReceiptMoneyBidi(item.lineTotalExact, txCurrency, lang),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            val recoveredUnit = item.product.unit(lang).trim()
                            val unitSuffix = if (recoveredUnit.isNotEmpty()) " ($recoveredUnit)" else ""
                            Text(
                                text = "${WesternFormatters.formatQuantity(item.quantity)} × ${WesternFormatters.formatReceiptMoneyBidi(item.unitPriceExact, txCurrency, lang)}$unitSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 14.dp)
                            )
                        }
                    }
                } else if (detailLines.isNotEmpty()) {
                    detailLines.forEachIndexed { index, line ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = "${index + 1}. ${line.productName}",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = WesternFormatters.formatReceiptMoneyBidi(line.lineTotal, txCurrency, lang),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "${WesternFormatters.formatQuantity(line.quantity)} × ${WesternFormatters.formatReceiptMoneyBidi(line.unitPrice, txCurrency, lang)} (${line.unit})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 14.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 6. Totals & Settlement Breakdown
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasDiscount || hasTax) {
                    DocumentMetaRow(
                        label = lang.tr("المجموع الفرعي:", "Subtotal:"),
                        value = displaySubtotal,
                        useMono = false
                    )
                    if (hasTax && displayTax != null) {
                        DocumentMetaRow(
                            label = lang.tr("الضريبة:", "Tax:"),
                            value = displayTax,
                            useMono = false
                        )
                    }
                    if (hasDiscount) {
                        DocumentMetaRow(
                            label = lang.tr("الخصم الممنوح:", "Discount:"),
                            value = "- $displayDiscount",
                            useMono = false,
                            valueColor = TraderTheme.financial.income
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lang.tr("الصافي المطلوب:", "Net Total:"),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = displayNetTotal,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("receipt_net_total_value")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                val directLocalCash = canShowDirectLocalCashTender(receipt, amounts)
                when {
                    amounts.isPaidInFull -> {
                        val isFullAmountPaid = amounts.paidExact.compareTo(amounts.netTotalExact) >= 0
                        DocumentMetaRow(
                            label = lang.tr("طريقة السداد:", "Settlement:"),
                            value = when {
                                isPaidCash && amounts.hasReturns -> lang.tr("سداد نقدي ومرتجع (مسواة)", "Paid Cash & Returned (Settled)")
                                isPaidCash && !isFullAmountPaid && amounts.returnedExact == null -> lang.tr("سداد نقدي (مسواة)", "Paid Cash (Settled)")
                                isPaidCash -> lang.tr("مدفوع نقداً بالكامل", "Paid in Full (Cash)")
                                amounts.hasReturns -> lang.tr("مدفوع ومرتجع (مسواة)", "Paid & Returned (Settled)")
                                !isFullAmountPaid && amounts.returnedExact == null -> lang.tr("مدفوع (مسواة)", "Paid (Settled)")
                                else -> lang.tr("مدفوع بالكامل", "Paid in Full")
                            },
                            useMono = false,
                            valueColor = TraderTheme.financial.income
                        )
                        if (directLocalCash) {
                            DocumentMetaRow(
                                label = lang.tr("المبلغ المقبوض نقداً:", "Cash Tendered:"),
                                value = displayLocalCash,
                                useMono = false
                            )
                            if (receipt.changeReturnedExact.signum() > 0) {
                                DocumentMetaRow(
                                    label = lang.tr("الباقي المرجع للزبون:", "Change Returned:"),
                                    value = WesternFormatters.formatReceiptMoneyBidi(receipt.changeReturnedExact, txCurrency, lang),
                                    useMono = false
                                )
                            }
                        } else {
                            DocumentMetaRow(
                                label = lang.tr("المدفوع:", "Paid:"),
                                value = displaySettledPaid,
                                useMono = false
                            )
                            if (amounts.hasReturns && displayReturned != null) {
                                DocumentMetaRow(
                                    label = lang.tr("المرتجع:", "Returned:"),
                                    value = displayReturned,
                                    useMono = false
                                )
                            } else if (amounts.returnedExact == null && !isFullAmountPaid) {
                                DocumentMetaRow(
                                    label = lang.tr("المرتجع:", "Returned:"),
                                    value = lang.tr("غير متاح", "Unavailable"),
                                    useMono = false
                                )
                            }
                            if (receipt.hasLocalTenderDetails && isPaidCash && receipt.cashReceivedExact.signum() > 0) {
                                DocumentMetaRow(
                                    label = lang.tr("المبلغ المقبوض نقداً عند الإصدار:", "Cash Tendered at Issue:"),
                                    value = displayLocalCash,
                                    useMono = false
                                )
                                if (receipt.changeReturnedExact.signum() > 0) {
                                    DocumentMetaRow(
                                        label = lang.tr("الباقي المرجع عند الإصدار:", "Change Returned at Issue:"),
                                        value = WesternFormatters.formatReceiptMoneyBidi(receipt.changeReturnedExact, txCurrency, lang),
                                        useMono = false
                                    )
                                }
                            } else {
                                DocumentMetaRow(
                                    label = lang.tr("المبلغ المقبوض نقداً:", "Cash Tendered:"),
                                    value = lang.tr("غير متاح", "Unavailable"),
                                    useMono = false
                                )
                                DocumentMetaRow(
                                    label = lang.tr("الباقي المرجع للزبون:", "Change Returned:"),
                                    value = lang.tr("غير متاح", "Unavailable"),
                                    useMono = false
                                )
                            }
                        }
                    }
                    isNeutralSettled -> {
                        DocumentMetaRow(
                            label = lang.tr("طريقة السداد:", "Settlement:"),
                            value = when {
                                amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("مرتجع بالكامل (غير مدفوع)", "Returned in Full (Unpaid)")
                                amounts.isVoid -> lang.tr("ملغاة", "Voided")
                                else -> lang.tr("مسواة دون سداد", "Settled Without Payment")
                            },
                            useMono = false,
                            valueColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        DocumentMetaRow(
                            label = lang.tr("المدفوع:", "Paid:"),
                            value = displaySettledPaid,
                            useMono = false
                        )
                        DocumentMetaRow(
                            label = lang.tr("المرتجع:", "Returned:"),
                            value = displayReturned ?: lang.tr("غير متاح", "Unavailable"),
                            useMono = false
                        )
                        DocumentMetaRow(
                            label = lang.tr("المبلغ المقيد بالذمة:", "Balance Due on Account:"),
                            value = displayRemaining,
                            useMono = false
                        )
                    }
                    isPartial -> {
                        val localCashMatchesPaid = receipt.hasLocalTenderDetails &&
                            amounts.paidExact.compareTo(receipt.cashReceivedExact) == 0
                        DocumentMetaRow(
                            label = lang.tr("طريقة السداد:", "Settlement:"),
                            value = if (amounts.hasReturns) {
                                lang.tr("سداد جزئي مع مرتجع والباقي بالذمة", "Partial Payment (With Return & Balance Due)")
                            } else {
                                lang.tr("سداد جزئي (دفعة نقدية + باقي بالذمة)", "Partial Payment (Cash + Account Debt)")
                            },
                            useMono = false,
                            valueColor = TraderTheme.financial.warning
                        )
                        DocumentMetaRow(
                            label = if (localCashMatchesPaid) lang.tr("المدفوع نقداً:", "Cash Paid:")
                            else lang.tr("المدفوع:", "Paid:"),
                            value = if (localCashMatchesPaid) displayLocalCash else displaySettledPaid,
                            useMono = false,
                            valueColor = TraderTheme.financial.income
                        )
                        if (receipt.hasLocalTenderDetails && !localCashMatchesPaid && receipt.cashReceivedExact.signum() > 0) {
                            DocumentMetaRow(
                                label = lang.tr("المدفوع نقداً عند الإصدار:", "Cash Paid at Issue:"),
                                value = displayLocalCash,
                                useMono = false
                            )
                        }
                        if (amounts.hasReturns && displayReturned != null) {
                            DocumentMetaRow(
                                label = lang.tr("المرتجع:", "Returned:"),
                                value = displayReturned,
                                useMono = false
                            )
                        }
                        if (!receipt.hasLocalTenderDetails) {
                            DocumentMetaRow(
                                label = lang.tr("المقبوض والباقي:", "Cash Tendered & Change:"),
                                value = lang.tr("غير متاح", "Unavailable"),
                                useMono = false
                            )
                        }
                        DocumentMetaRow(
                            label = lang.tr("المتبقي بالذمة على الحساب:", "Remaining Due on Account:"),
                            value = displayRemaining,
                            useMono = false,
                            valueColor = TraderTheme.financial.debit
                        )
                    }
                    else -> {
                        DocumentMetaRow(
                            label = lang.tr("طريقة السداد:", "Settlement:"),
                            value = lang.tr("ذمة آجلة على حساب الزبون", "Unpaid — On Customer Account"),
                            useMono = false,
                            valueColor = TraderTheme.financial.debit
                        )
                        val localCashMatchesPaid = receipt.hasLocalTenderDetails &&
                            amounts.paidExact.compareTo(receipt.cashReceivedExact) == 0
                        val upfrontPaid = if (localCashMatchesPaid) receipt.cashReceivedExact else amounts.paidExact
                        if (upfrontPaid.signum() > 0) {
                            DocumentMetaRow(
                                label = if (localCashMatchesPaid) lang.tr("المدفوع نقداً عند الإصدار:", "Cash Paid at Issue:")
                                else lang.tr("المدفوع عند الإصدار:", "Paid at Issue:"),
                                value = if (localCashMatchesPaid) displayLocalCash else displaySettledPaid,
                                useMono = false
                            )
                        }
                        if (amounts.hasReturns && displayReturned != null) {
                            DocumentMetaRow(
                                label = lang.tr("المرتجع:", "Returned:"),
                                value = displayReturned,
                                useMono = false
                            )
                        }
                        DocumentMetaRow(
                            label = lang.tr("المبلغ المقيد بالذمة:", "Balance Due on Account:"),
                            value = displayRemaining,
                            useMono = false,
                            valueColor = TraderTheme.financial.debit
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentMetaRow(
    label: String,
    value: String,
    useMono: Boolean,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = if (useMono) MonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}

internal enum class ReceiptSettlementKind {
    PAID_CASH,
    PAID_NON_CASH,
    SETTLED_BY_RETURN,
    SETTLED_NO_PAYMENT,
    PARTIAL,
    ON_CREDIT,
    UNISSUED
}

internal data class ResolvedReceiptAmounts(
    val txCurrency: String?,
    val settlementKind: ReceiptSettlementKind,
    val isCashFull: Boolean,
    val isPaidInFull: Boolean,
    val isPartial: Boolean,
    val hasReturns: Boolean,
    val isVoid: Boolean,
    val documentLifecycle: ReceiptDocumentLifecycle,
    val subtotalExact: BigDecimal,
    val discountExact: BigDecimal,
    val taxExact: BigDecimal?,
    val netTotalExact: BigDecimal,
    val paidExact: BigDecimal,
    val returnedExact: BigDecimal?,
    val remainingDueExact: BigDecimal
) {
    val canIssueDocument: Boolean get() = documentLifecycle == ReceiptDocumentLifecycle.LOCAL ||
        documentLifecycle == ReceiptDocumentLifecycle.POSTED || documentLifecycle == ReceiptDocumentLifecycle.VOID

    fun unissuedLabel(lang: AppLanguage): String? = when (documentLifecycle) {
        ReceiptDocumentLifecycle.DRAFT -> lang.tr("مسودة فاتورة — غير مرحّلة", "Draft invoice — not posted")
        ReceiptDocumentLifecycle.UNKNOWN -> lang.tr("حالة الفاتورة غير متاحة", "Invoice status unavailable")
        else -> null
    }
}

internal enum class ReceiptDocumentLifecycle { LOCAL, DRAFT, POSTED, VOID, UNKNOWN }

internal fun matchingReceiptDetail(receipt: InvoiceRecord, detail: LiveInvoiceRecord?): LiveInvoiceRecord? =
    detail?.takeIf {
        it.id == receipt.id || it.id == receipt.serverInvoiceUlid ||
            (it.serverInvoiceUlid != null && (it.serverInvoiceUlid == receipt.id ||
                it.serverInvoiceUlid == receipt.serverInvoiceUlid))
    }

internal fun canShowDirectLocalCashTender(
    receipt: InvoiceRecord,
    amounts: ResolvedReceiptAmounts
): Boolean = receipt.hasLocalTenderDetails &&
    amounts.isCashFull &&
    !amounts.hasReturns &&
    receipt.cashReceivedExact.subtract(receipt.changeReturnedExact).compareTo(amounts.paidExact) == 0

internal fun resolveReceiptAmounts(
    receipt: InvoiceRecord,
    liveDetail: LiveInvoiceRecord?
): ResolvedReceiptAmounts {
    val txCurrency = liveDetail?.currency?.trim()?.takeIf { it.isNotEmpty() }
        ?: receipt.normalizedCurrency
    val netTotal = liveDetail?.totalExact ?: receipt.netTotalExact
    val paid = liveDetail?.paidExact ?: receipt.settledPaidExact
    val returned = if (liveDetail != null) liveDetail.returnedExact else receipt.serverReturnedExact
    val remaining = liveDetail?.remainingDebitExact ?: receipt.remainingDebitExact
    val hasReturns = returned != null && returned.signum() > 0
    val hasRemaining = remaining.signum() > 0
    val lifecycle = when (liveDetail?.status ?: receipt.serverLifecycleStatus) {
        "draft" -> ReceiptDocumentLifecycle.DRAFT
        "posted" -> ReceiptDocumentLifecycle.POSTED
        "void" -> ReceiptDocumentLifecycle.VOID
        else -> if (liveDetail != null || receipt.serverInvoiceUlid != null || receipt.serverPaymentStatus != null) {
            ReceiptDocumentLifecycle.UNKNOWN
        } else ReceiptDocumentLifecycle.LOCAL
    }
    val isVoid = lifecycle == ReceiptDocumentLifecycle.VOID

    val settlementKind = when {
        lifecycle == ReceiptDocumentLifecycle.DRAFT || lifecycle == ReceiptDocumentLifecycle.UNKNOWN -> ReceiptSettlementKind.UNISSUED
        isVoid -> ReceiptSettlementKind.ON_CREDIT
        liveDetail != null -> when {
            !hasRemaining && liveDetail.isPaidInFull -> when {
                paid.signum() > 0 -> if (liveDetail.isFullCashSale) ReceiptSettlementKind.PAID_CASH else ReceiptSettlementKind.PAID_NON_CASH
                hasReturns -> ReceiptSettlementKind.SETTLED_BY_RETURN
                netTotal.signum() <= 0 -> ReceiptSettlementKind.PAID_CASH
                else -> ReceiptSettlementKind.SETTLED_NO_PAYMENT
            }
            paid.signum() > 0 || liveDetail.paymentStatus == "PARTIAL" -> ReceiptSettlementKind.PARTIAL
            else -> ReceiptSettlementKind.ON_CREDIT
        }
        else -> when {
            receipt.serverPaymentStatus == "ON_CREDIT" -> ReceiptSettlementKind.ON_CREDIT
            receipt.serverPaymentStatus == "PARTIAL" -> ReceiptSettlementKind.PARTIAL
            receipt.isPaidInFull || !hasRemaining -> when {
                paid.signum() > 0 -> if (receipt.serverPaymentStatus == "PAID_CASH" ||
                    (receipt.serverPaymentStatus == null && receipt.paymentStatus == InvoicePaymentStatus.PAID_CASH)
                ) {
                    ReceiptSettlementKind.PAID_CASH
                } else {
                    ReceiptSettlementKind.PAID_NON_CASH
                }
                hasReturns -> ReceiptSettlementKind.SETTLED_BY_RETURN
                netTotal.signum() <= 0 -> ReceiptSettlementKind.PAID_CASH
                else -> ReceiptSettlementKind.SETTLED_NO_PAYMENT
            }
            receipt.paymentStatus == InvoicePaymentStatus.PARTIAL -> ReceiptSettlementKind.PARTIAL
            else -> ReceiptSettlementKind.ON_CREDIT
        }
    }

    val isPaidFull = settlementKind == ReceiptSettlementKind.PAID_CASH ||
        settlementKind == ReceiptSettlementKind.PAID_NON_CASH
    val isCashFull = settlementKind == ReceiptSettlementKind.PAID_CASH
    val isPartial = settlementKind == ReceiptSettlementKind.PARTIAL

    return ResolvedReceiptAmounts(
        txCurrency = txCurrency,
        settlementKind = settlementKind,
        isCashFull = isCashFull,
        isPaidInFull = isPaidFull,
        isPartial = isPartial,
        hasReturns = hasReturns,
        isVoid = isVoid,
        documentLifecycle = lifecycle,
        subtotalExact = liveDetail?.subtotalExact ?: receipt.subtotalExact,
        discountExact = liveDetail?.discountExact ?: receipt.discountExact,
        taxExact = liveDetail?.taxExact ?: receipt.taxExact,
        netTotalExact = netTotal,
        paidExact = paid,
        returnedExact = returned,
        remainingDueExact = remaining
    )
}

private fun buildPlainTextDocument(
    receipt: InvoiceRecord,
    business: BusinessInfo,
    lang: AppLanguage,
    liveDetail: LiveInvoiceRecord? = null
): String {
    val amounts = resolveReceiptAmounts(receipt, liveDetail)
    if (!amounts.canIssueDocument) return ""
    val txCurrency = amounts.txCurrency
    val unavailCurrency = lang.tr("العملة غير متاحة", "Currency unavailable")
    fun fmtMoney(amount: BigDecimal?): String = WesternFormatters.formatReceiptMoney(
        amount = amount,
        currency = txCurrency,
        unavailableCurrencyLabel = unavailCurrency
    )
    val sb = StringBuilder()
    val docTitle = when {
        amounts.settlementKind == ReceiptSettlementKind.PAID_CASH && !amounts.hasReturns -> lang.tr("إيصال قبض وفاتورة مبيعات نقدية", "Cash Sales Invoice & Receipt")
        amounts.settlementKind == ReceiptSettlementKind.PAID_CASH -> lang.tr("فاتورة مبيعات نقدية (مع مرتجع)", "Cash Sales Invoice (With Return)")
        amounts.isPaidInFull && amounts.hasReturns -> lang.tr("فاتورة مبيعات مدفوعة (مع مرتجع)", "Paid Sales Invoice (With Return)")
        amounts.isPaidInFull -> lang.tr("فاتورة مبيعات مدفوعة", "Paid Sales Invoice")
        amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("فاتورة مبيعات — مرتجع بالكامل (غير مدفوعة)", "Sales Invoice — Returned in Full (Unpaid)")
        amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr("فاتورة مبيعات — مسواة دون سداد", "Sales Invoice — Settled Without Payment")
        amounts.isVoid -> lang.tr("فاتورة مبيعات ملغاة", "Voided Sales Invoice")
        amounts.isPartial -> lang.tr("فاتورة مبيعات بسداد جزئي", "Partial-Payment Sales Invoice")
        else -> lang.tr("فاتورة مبيعات آجلة (ذمة على الحساب)", "Credit Sales Invoice (On Account)")
    }
    val docCode = liveDetail?.invoiceNumber?.takeIf { it.isNotBlank() }
        ?: receipt.serverInvoiceNumber?.takeIf { it.isNotBlank() }
        ?: receipt.localReceiptNumber?.takeIf { it.isNotBlank() }
        ?: WesternFormatters.formatInvoiceCode(receipt.invoiceNumber)
    val storeName = liveDetail?.thermalReceipt?.let { tr ->
        val ar = tr.storeNameAr?.takeIf { it.isNotBlank() } ?: tr.storeNameEn.orEmpty()
        val en = tr.storeNameEn?.takeIf { it.isNotBlank() } ?: tr.storeNameAr.orEmpty()
        lang.tr(ar, en).takeIf { it.isNotBlank() }
    } ?: business.name(lang)
    val city = liveDetail?.thermalReceipt?.let { tr ->
        val ar = tr.cityAr?.takeIf { it.isNotBlank() } ?: tr.cityEn.orEmpty()
        val en = tr.cityEn?.takeIf { it.isNotBlank() } ?: tr.cityAr.orEmpty()
        lang.tr(ar, en).takeIf { it.isNotBlank() }
    } ?: business.city(lang)
    val phone = liveDetail?.thermalReceipt?.phone?.takeIf { it.isNotBlank() } ?: business.phone
    val customerLabel = liveDetail?.thermalReceipt?.customerName?.takeIf { it.isNotBlank() }
        ?: liveDetail?.customerName?.takeIf { it.isNotBlank() }
        ?: receipt.customerNote
    val dateLabel = liveDetail?.thermalReceipt?.dateTime?.takeIf { it.isNotBlank() }
        ?: liveDetail?.date?.takeIf { it.isNotBlank() }
        ?: receipt.timestamp

    sb.appendLine(storeName)
    sb.appendLine("$city • $phone")
    sb.appendLine("--------------------------------")
    sb.appendLine("$docTitle: $docCode")
    sb.appendLine("${lang.tr("التاريخ", "Date")}: $dateLabel")
    sb.appendLine("${lang.tr("الزبون", "Customer")}: $customerLabel")
    sb.appendLine("--------------------------------")
    val detailLines = liveDetail?.thermalReceipt?.lines?.takeIf { it.isNotEmpty() }
        ?: liveDetail?.lines
        ?: emptyList()
    if (detailLines.isNotEmpty()) {
        detailLines.forEachIndexed { idx, line ->
            sb.appendLine("${idx + 1}. ${line.productName} (${WesternFormatters.formatQuantity(line.quantity)} × ${fmtMoney(line.unitPrice)}) = ${fmtMoney(line.lineTotal)}")
        }
    } else {
        receipt.items.forEachIndexed { idx, item ->
            sb.appendLine("${idx + 1}. ${item.product.name(lang)} (${WesternFormatters.formatQuantity(item.quantity)} × ${fmtMoney(item.unitPriceExact)}) = ${fmtMoney(item.lineTotalExact)}")
        }
    }
    sb.appendLine("--------------------------------")
    val hasDiscount = amounts.discountExact.signum() > 0
    val hasTax = amounts.taxExact != null && amounts.taxExact.signum() > 0
    if (hasDiscount || hasTax) {
        sb.appendLine("${lang.tr("المجموع الفرعي", "Subtotal")}: ${fmtMoney(amounts.subtotalExact)}")
        if (hasTax) {
            sb.appendLine("${lang.tr("الضريبة", "Tax")}: ${fmtMoney(amounts.taxExact)}")
        }
        if (hasDiscount) {
            sb.appendLine("${lang.tr("الخصم", "Discount")}: -${fmtMoney(amounts.discountExact)}")
        }
    }
    sb.appendLine("${lang.tr("الصافي المطلوب", "Net Total")}: ${fmtMoney(amounts.netTotalExact)}")
    val directLocalCash = canShowDirectLocalCashTender(receipt, amounts)
    val isNeutralSettled = amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ||
        amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ||
        amounts.isVoid
    if (amounts.isPaidInFull) {
        if (directLocalCash) {
            sb.appendLine("${lang.tr("المقبوض نقداً", "Cash Tendered")}: ${fmtMoney(receipt.cashReceivedExact)}")
            if (receipt.changeReturnedExact.signum() > 0) {
                sb.appendLine("${lang.tr("الباقي للزبون", "Change Returned")}: ${fmtMoney(receipt.changeReturnedExact)}")
            }
        } else {
            sb.appendLine("${lang.tr("المدفوع", "Paid")}: ${fmtMoney(amounts.paidExact)}")
            if (amounts.hasReturns && amounts.returnedExact != null) {
                sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${fmtMoney(amounts.returnedExact)}")
            } else if (amounts.returnedExact == null && amounts.paidExact.compareTo(amounts.netTotalExact) < 0) {
                sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${lang.tr("غير متاح", "Unavailable")}")
            }
            if (receipt.hasLocalTenderDetails && amounts.isCashFull && receipt.cashReceivedExact.signum() > 0) {
                sb.appendLine("${lang.tr("المقبوض نقداً عند الإصدار", "Cash Tendered at Issue")}: ${fmtMoney(receipt.cashReceivedExact)}")
                if (receipt.changeReturnedExact.signum() > 0) {
                    sb.appendLine("${lang.tr("الباقي للزبون عند الإصدار", "Change Returned at Issue")}: ${fmtMoney(receipt.changeReturnedExact)}")
                }
            } else {
                sb.appendLine("${lang.tr("المقبوض نقداً", "Cash Tendered")}: ${lang.tr("غير متاح", "Unavailable")}")
                sb.appendLine("${lang.tr("الباقي للزبون", "Change Returned")}: ${lang.tr("غير متاح", "Unavailable")}")
            }
        }
    } else if (isNeutralSettled) {
        sb.appendLine("${lang.tr("المدفوع", "Paid")}: ${fmtMoney(amounts.paidExact)}")
        sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${if (amounts.returnedExact != null) fmtMoney(amounts.returnedExact) else lang.tr("غير متاح", "Unavailable")}")
        sb.appendLine("${lang.tr("المتبقي بالذمة", "Balance Due on Account")}: ${fmtMoney(amounts.remainingDueExact)}")
    } else {
        val localCashMatchesPaid = receipt.hasLocalTenderDetails &&
            amounts.paidExact.compareTo(receipt.cashReceivedExact) == 0
        if (localCashMatchesPaid) {
            if (receipt.cashReceivedExact.signum() > 0) {
                sb.appendLine("${lang.tr("المدفوع نقداً", "Cash Paid")}: ${fmtMoney(receipt.cashReceivedExact)}")
            }
        } else {
            if (amounts.paidExact.signum() > 0) {
                sb.appendLine("${lang.tr("المدفوع", "Paid")}: ${fmtMoney(amounts.paidExact)}")
            }
            if (receipt.hasLocalTenderDetails && receipt.cashReceivedExact.signum() > 0) {
                sb.appendLine("${lang.tr("المقبوض نقداً عند الإصدار", "Cash Paid at Issue")}: ${fmtMoney(receipt.cashReceivedExact)}")
            } else if (!receipt.hasLocalTenderDetails) {
                sb.appendLine("${lang.tr("تفاصيل المقبوض والباقي", "Tender & Change")}: ${lang.tr("غير متاح", "Unavailable")}")
            }
        }
        if (amounts.hasReturns && amounts.returnedExact != null) {
            sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${fmtMoney(amounts.returnedExact)}")
        }
        sb.appendLine("${lang.tr("المتبقي بالذمة", "Balance Due on Account")}: ${fmtMoney(amounts.remainingDueExact)}")
    }
    return sb.toString().trim()
}

/**
 * Calculates the actual settled (paid) monetary portion of an invoice record.
 *
 * For server-backed records (with authoritative server paid/returned/payment_status), returns
 * the exact server-reported paid amount rounded to 2dp (never conflating returns with payments).
 * For legacy/demo invoices without server fields, uses net minus remaining debt (or net when settled).
 */
fun computeInvoiceSettledPaidPortion(inv: InvoiceRecord): Double {
    if (inv.serverPaidExact != null || inv.serverReturnedExact != null || inv.serverPaymentStatus != null) {
        return inv.settledPaidExact.setScale(2, RoundingMode.HALF_UP).toDouble()
    }
    val net = BigDecimal(inv.netTotalIls.toString())
    val debt = if (inv.isPaidInFull || inv.remainingDebitIls <= 0.005) {
        BigDecimal.ZERO
    } else {
        BigDecimal(inv.remainingDebitIls.toString())
    }
    return net.subtract(debt).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toDouble()
}

/**
 * Calculates the total settled paid amount for a list of invoice records.
 */
fun calculateFilteredInvoicesPaidTotalIls(invoices: List<InvoiceRecord>): Double {
    return invoices.fold(BigDecimal.ZERO) { acc, inv ->
        acc.add(BigDecimal(computeInvoiceSettledPaidPortion(inv).toString()))
    }.setScale(2, RoundingMode.HALF_UP).toDouble()
}

@Composable
fun InvoicesHistoryScreen(
    state: TraderUiState,
    onOpenInvoice: (InvoiceRecord) -> Unit,
    onStartNewSale: () -> Unit,
    onLoadMore: () -> Unit = {}
) {
    val lang = state.language
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(InvoiceHistoryFilter.ALL) }

    val paidCount = remember(state.invoices) {
        state.invoices.count {
            it.paymentStatus == InvoicePaymentStatus.PAID_CASH ||
                it.paymentStatus == InvoicePaymentStatus.PAID
        }
    }
    val partialCount = remember(state.invoices) {
        state.invoices.count { it.paymentStatus == InvoicePaymentStatus.PARTIAL }
    }
    val creditCount = remember(state.invoices) {
        state.invoices.count { it.paymentStatus == InvoicePaymentStatus.ON_CREDIT }
    }
    val settledCount = remember(state.invoices) {
        state.invoices.count { it.paymentStatus == InvoicePaymentStatus.SETTLED }
    }

    val filteredInvoices = remember(state.invoices, searchQuery, selectedFilter) {
        val q = TraderUiState.normalizeForSearch(WesternFormatters.sanitizeWesternDigits(searchQuery.trim()))
        state.invoices.filter { inv ->
            val matchesStatus = when (selectedFilter) {
                InvoiceHistoryFilter.ALL -> true
                InvoiceHistoryFilter.PAID -> inv.paymentStatus == InvoicePaymentStatus.PAID_CASH ||
                    inv.paymentStatus == InvoicePaymentStatus.PAID
                InvoiceHistoryFilter.PARTIAL -> inv.paymentStatus == InvoicePaymentStatus.PARTIAL
                InvoiceHistoryFilter.ON_CREDIT -> inv.paymentStatus == InvoicePaymentStatus.ON_CREDIT
                InvoiceHistoryFilter.SETTLED -> inv.paymentStatus == InvoicePaymentStatus.SETTLED
            }
            if (!matchesStatus) return@filter false
            if (q.isEmpty()) return@filter true

            val invNumStr = inv.invoiceNumber.toString()
            val invCodeStr = WesternFormatters.formatInvoiceCode(inv.invoiceNumber).lowercase()
            val noteNorm = TraderUiState.normalizeForSearch(inv.customerNote)
            val hasMatchingItem = inv.items.any { item ->
                TraderUiState.normalizeForSearch(item.product.nameAr).contains(q) ||
                    TraderUiState.normalizeForSearch(item.product.nameEn).contains(q)
            }
            invNumStr.contains(q) ||
                invCodeStr.contains(q) ||
                noteNorm.contains(q) ||
                inv.timestamp.contains(q) ||
                hasMatchingItem
        }
    }

    val filteredPaidTotalExact = remember(filteredInvoices) {
        filteredInvoices.fold(BigDecimal.ZERO) { acc, inv -> acc.add(inv.settledPaidExact) }
    }

    val allReturnsKnown = remember(filteredInvoices) {
        filteredInvoices.isNotEmpty() && filteredInvoices.all { it.serverReturnedExact != null }
    }

    val filteredReturnedTotalExact = remember(filteredInvoices, allReturnsKnown) {
        if (!allReturnsKnown) BigDecimal.ZERO
        else filteredInvoices.fold(BigDecimal.ZERO) { acc, inv ->
            acc.add(inv.serverReturnedExact ?: BigDecimal.ZERO)
        }
    }

    val filteredCreditTotalExact = remember(filteredInvoices) {
        filteredInvoices.filter {
            (!it.isPaidInFull || it.serverPaymentStatus == "PARTIAL" || it.serverPaymentStatus == "ON_CREDIT") &&
                it.remainingDebitExact.signum() > 0
        }.fold(BigDecimal.ZERO) { acc, inv -> acc.add(inv.remainingDebitExact) }
    }

    val filteredTotalExact = remember(filteredInvoices) {
        filteredInvoices.fold(BigDecimal.ZERO) { acc, inv -> acc.add(inv.netTotalExact) }
    }

    val singleViewCurrency = remember(filteredInvoices, state.businessInfo.defaultCurrency) {
        if (filteredInvoices.isEmpty()) {
            state.businessInfo.defaultCurrency.trim().takeIf { it.isNotEmpty() }
        } else {
            val currencies = filteredInvoices.mapNotNull { it.normalizedCurrency }.distinct()
            val hasMissing = filteredInvoices.any { it.normalizedCurrency == null }
            if (!hasMissing && currencies.size == 1) currencies.single() else null
        }
    }

    val shiftCurrency = state.liveShiftSummary?.currency?.trim()?.takeIf { it.isNotEmpty() }
        ?: state.businessInfo.defaultCurrency.trim().takeIf { it.isNotEmpty() }

    val unavailableMultiOrMissingLabel = lang.tr(
        "غير متاح (عملة غير محددة أو متعددة)",
        "Unavailable (missing/mixed currency)"
    )

    val canViewReports = state.currentSession.canViewReports()
    val isFiltered = selectedFilter != InvoiceHistoryFilter.ALL || searchQuery.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("invoices_history_screen")
    ) {
        // Generous Attractive Card Hero (R2-SALES-HISTORY Canonical Pattern)
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 1.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header Top Row: Title, Store Identity & New Sale Action
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = lang.tr("سجل فواتير البيع", "Sales Invoices"),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${state.businessInfo.name(lang)} • ${lang.tr("الوردية الحالية", "Current Shift")}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = onStartNewSale,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = lang.tr("بيع جديد", "New Sale"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }

                // Shift & Sales Summary Box (Tonal well with filter-responsive & permission-guarded totals)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        // Row 1: Invoice Count (Truthfully scoped) & Sales/View Total
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val countText = if (isFiltered) {
                                lang.tr(
                                    "${WesternFormatters.formatInt(filteredInvoices.size)} فاتورة بالعرض",
                                    "${WesternFormatters.formatInt(filteredInvoices.size)} invoices in view"
                                )
                            } else if (canViewReports) {
                                lang.tr(
                                    "${WesternFormatters.formatInt(state.todayInvoiceCount)} فواتير مسجلة اليوم",
                                    "${WesternFormatters.formatInt(state.todayInvoiceCount)} invoices recorded today"
                                )
                            } else {
                                lang.tr(
                                    "${WesternFormatters.formatInt(state.invoices.size)} فاتورة مسجلة",
                                    "${WesternFormatters.formatInt(state.invoices.size)} invoices recorded"
                                )
                            }

                            Text(
                                text = countText,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val totalLabel = if (isFiltered) {
                                    lang.tr("إجمالي المعروض: ", "Total in View: ")
                                } else if (canViewReports) {
                                    lang.tr("مبيعات اليوم: ", "Today's Sales: ")
                                } else {
                                    lang.tr("الإجمالي: ", "Total: ")
                                }
                                val totalValue = if (isFiltered || !canViewReports) {
                                    if (filteredInvoices.isNotEmpty() && singleViewCurrency == null) {
                                        unavailableMultiOrMissingLabel
                                    } else {
                                        WesternFormatters.formatReceiptMoneyBidi(filteredTotalExact, singleViewCurrency, lang)
                                    }
                                } else {
                                    WesternFormatters.formatReceiptMoneyBidi(BigDecimal.valueOf(state.todaySalesTotalIls), shiftCurrency, lang)
                                }

                                Text(
                                    text = totalLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = totalValue,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = MonoFontFamily
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Row 2: Financial Breakdown (Truthful labels, responsive to filter or shift scope, guarded by permission)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isFiltered || !canViewReports) {
                                // Filter-responsive ledger totals (Operational scope visible to all roles)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = TraderTheme.financial.income,
                                        modifier = Modifier.size(8.dp)
                                    ) {}
                                    val paidInViewValue = if (filteredInvoices.isNotEmpty() && singleViewCurrency == null) {
                                        unavailableMultiOrMissingLabel
                                    } else {
                                        WesternFormatters.formatReceiptMoneyBidi(filteredPaidTotalExact, singleViewCurrency, lang)
                                    }
                                    Text(
                                        text = "${lang.tr("مسدد بالعرض:", "Paid in View:")} $paidInViewValue",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = TraderTheme.financial.income
                                    )
                                }

                                if (filteredCreditTotalExact.signum() > 0) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = TraderTheme.financial.warning,
                                            modifier = Modifier.size(8.dp)
                                        ) {}
                                        val unpaidInViewValue = if (singleViewCurrency == null) {
                                            unavailableMultiOrMissingLabel
                                        } else {
                                            WesternFormatters.formatReceiptMoneyBidi(filteredCreditTotalExact, singleViewCurrency, lang)
                                        }
                                        Text(
                                            text = "${lang.tr("متبقي ذمم بالعرض:", "Unpaid in View:")} $unpaidInViewValue",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = MonoFontFamily,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = TraderTheme.financial.warning
                                        )
                                    }
                                }
                            } else {
                                // Owner / Manager Default Unfiltered View: Real shift sales properties (truthfully labeled)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = TraderTheme.financial.income,
                                        modifier = Modifier.size(8.dp)
                                    ) {}
                                    val shiftCashExact = state.liveShiftSummary?.cashSales ?: BigDecimal.valueOf(state.shiftCashSalesIls)
                                    Text(
                                        text = "${lang.tr("مبيعات نقدية (وردية):", "Shift Cash Sales:")} ${WesternFormatters.formatReceiptMoneyBidi(shiftCashExact, shiftCurrency, lang)}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = TraderTheme.financial.income
                                    )
                                }

                                val shiftCreditExact = BigDecimal.valueOf(state.shiftCreditSalesIls)
                                if (shiftCreditExact.signum() > 0) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = TraderTheme.financial.warning,
                                            modifier = Modifier.size(8.dp)
                                        ) {}
                                        Text(
                                            text = "${lang.tr("ذمم آجلة (وردية):", "Shift Credit Sales:")} ${WesternFormatters.formatReceiptMoneyBidi(shiftCreditExact, shiftCurrency, lang)}",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = MonoFontFamily,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = TraderTheme.financial.warning
                                        )
                                    }
                                }
                            }
                        }

                        if ((isFiltered || !canViewReports) && allReturnsKnown && filteredReturnedTotalExact.signum() > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(8.dp)
                                ) {}
                                val returnedInViewValue = if (singleViewCurrency == null) {
                                    unavailableMultiOrMissingLabel
                                } else {
                                    WesternFormatters.formatReceiptMoneyBidi(filteredReturnedTotalExact, singleViewCurrency, lang)
                                }
                                Text(
                                    text = "${lang.tr("مرتجع بالعرض:", "Returned in View:")} $returnedInViewValue",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = MonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Search by invoice #, customer name, item name, or date
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("invoice_search_input"),
                    placeholder = {
                        Text(
                            text = lang.tr(
                                "ابحث برقم الفاتورة، اسم الزبون، الصنف أو التاريخ...",
                                "Search invoice #, customer, item, or date..."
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
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = lang.tr("مسح", "Clear")
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp)
                )

                // Status Filter Chips (All / Paid Cash / Partial / On Credit)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedFilter == InvoiceHistoryFilter.ALL,
                            onClick = { selectedFilter = InvoiceHistoryFilter.ALL },
                            label = {
                                Text(
                                    lang.tr(
                                        "الكل (${WesternFormatters.formatInt(state.invoices.size)})",
                                        "All (${WesternFormatters.formatInt(state.invoices.size)})"
                                    )
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("invoice_filter_ALL")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == InvoiceHistoryFilter.PAID,
                            onClick = { selectedFilter = InvoiceHistoryFilter.PAID },
                            label = {
                                Text(
                                    lang.tr(
                                        "مدفوع (${WesternFormatters.formatInt(paidCount)})",
                                        "Paid (${WesternFormatters.formatInt(paidCount)})"
                                    )
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("invoice_filter_PAID")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == InvoiceHistoryFilter.PARTIAL,
                            onClick = { selectedFilter = InvoiceHistoryFilter.PARTIAL },
                            label = {
                                Text(
                                    lang.tr(
                                        "سداد جزئي (${WesternFormatters.formatInt(partialCount)})",
                                        "Partial (${WesternFormatters.formatInt(partialCount)})"
                                    )
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("invoice_filter_PARTIAL")
                        )
                    }
                    item {
                        FilterChip(
                            selected = selectedFilter == InvoiceHistoryFilter.ON_CREDIT,
                            onClick = { selectedFilter = InvoiceHistoryFilter.ON_CREDIT },
                            label = {
                                Text(
                                    lang.tr(
                                        "ذمة آجلة (${WesternFormatters.formatInt(creditCount)})",
                                        "On Credit (${WesternFormatters.formatInt(creditCount)})"
                                    )
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("invoice_filter_CREDIT")
                        )
                    }
                    if (settledCount > 0 || selectedFilter == InvoiceHistoryFilter.SETTLED) {
                        item {
                            FilterChip(
                                selected = selectedFilter == InvoiceHistoryFilter.SETTLED,
                                onClick = { selectedFilter = InvoiceHistoryFilter.SETTLED },
                                label = {
                                    Text(
                                        lang.tr(
                                            "مرتجع / مسواة (${WesternFormatters.formatInt(settledCount)})",
                                            "Returned / Settled (${WesternFormatters.formatInt(settledCount)})"
                                        )
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("invoice_filter_SETTLED")
                            )
                        }
                    }
                }
            }
        }

        // Invoices List
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (filteredInvoices.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (searchQuery.isNotBlank() || selectedFilter != InvoiceHistoryFilter.ALL) {
                                    lang.tr("لا توجد فواتير مطابقة للبحث أو التصنيف", "No matching invoices found")
                                } else {
                                    lang.tr("لا توجد فواتير مسجلة", "No invoices recorded")
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (searchQuery.isNotBlank() || selectedFilter != InvoiceHistoryFilter.ALL) {
                                TextButton(
                                    onClick = {
                                        searchQuery = ""
                                        selectedFilter = InvoiceHistoryFilter.ALL
                                    }
                                ) {
                                    Text(lang.tr("عرض كل الفواتير", "Show All Invoices"))
                                }
                            }
                        }
                    }
                }
            } else {
                items(filteredInvoices, key = { it.id }) { invoice ->
                    RecentInvoiceCard(
                        invoice = invoice,
                        lang = lang,
                        onClick = { onOpenInvoice(invoice) }
                    )
                }
            }
            if (state.liveInvoicesHasMore || state.liveInvoicesHasMoreGap) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        FilledTonalIconButton(
                            onClick = onLoadMore,
                            enabled = !state.isLiveInvoicesLoading,
                            modifier = Modifier
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("invoice_history_load_more_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (state.isLiveInvoicesLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = lang.tr("تحميل المزيد من الفواتير", "Load more invoices"),
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


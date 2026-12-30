package com.example.ui.screens

import com.example.ui.components.TraderDialog
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonAddAlt1
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.PriceCheck
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Customer
import com.example.model.WesternFormatters
import com.example.ui.components.DetailLine
import com.example.ui.components.SelectAllNumericField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.components.basketLineCount
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.PartialSaleReview
import com.example.viewmodel.hasPartialTender
import com.example.viewmodel.partialExceedsLimit
import com.example.viewmodel.partialSaleReview
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import java.math.RoundingMode

enum class PaymentMode {
    CASH,
    CREDIT
}

/**
 * Native Material3 Cash Payment & Settlement Screen (Stage 3 Checkout).
 *
 * Grounded in Stitch Project 15641450350510420845 / ST-10 (Cash) & ST-11 (Credit):
 * 1. Dominant Net Due Amount isolated prominently at top (28sp bold, Western digits + ₪).
 * 2. Compact Segmented Cash / Credit Mode selection (48dp min touch targets).
 * 3. Cash Mode (ST-10):
 *    - Large numeric tender input with clear button (testTag: cash_tender_input, keypad_btn_C).
 *    - Prominent exact match preset (cash_exact_button) and standard bill chips (10, 20, 50, 100, 200 ₪).
 *    - One clear high-contrast Change / Shortfall panel with formula and status pill.
 *    - Optional collapsible on-screen keypad to avoid fighting soft keyboard.
 *    - Quick switch to credit sale for verified customers.
 * 4. Credit Mode (ST-11):
 *    - Named customer requirement with verified customer badge and quick change affordance.
 *    - 2-column ledger breakdown: previous debt, credit limit, and capacity utilization bar.
 *    - Projected post-transaction balance box (previous + current = total).
 *    - Clear over-limit warning and submission guard when exceeding credit ceiling.
 *    - Invariant accounting notice card (0.00 ₪ cash received, full debt debited).
 * 5. Single Authoritative Bottom Confirmation Dock:
 *    - Exactly ONE primary button (min 52dp height, disabled when invalid or submitting).
 *    - Concise consequence line and truthful local persistence notice.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CashPaymentScreen(
    state: TraderUiState,
    onSetExactAmount: () -> Unit,
    onSelectDenomination: (Int) -> Unit,
    onAddCashIncrement: (Int) -> Unit = {},
    onKeypadPress: (String) -> Unit = {},
    onUpdateCashText: (String) -> Unit = {},
    onAssignCustomer: (Customer?) -> Unit = {},
    onDismissCheckoutError: () -> Unit = {},
    onEditInvoice: () -> Unit = {},
    onCompleteSale: () -> Unit,
    onCompleteCreditSale: () -> Unit = {},
    onSearchCustomers: ((String) -> Unit)? = null,
    onCheckHeldStatus: () -> Unit = {},
    onRetryHeldSale: ((com.example.data.HeldSaleRetry) -> Unit)? = null,
    onAcknowledgeRejectedSale: () -> Unit = {},
    onCompletePartialSale: ((PartialSaleReview) -> Unit)? = null,
    onLoadMoreCustomers: (() -> Unit)? = null
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val currency = state.businessInfo.defaultCurrency
    val focusManager = LocalFocusManager.current
    val scrollState = rememberScrollState()
    var isCustomerPickerOpen by rememberSaveable(state.saleSessionId) { mutableStateOf(false) }

    val canChooseCredit = state.canChooseCredit
    val paymentBusy = state.isSubmittingSale || state.isActionBusy || state.isResumingDraft
    var selectedMode by rememberSaveable(state.saleSessionId, canChooseCredit) { mutableStateOf(PaymentMode.CASH) }
    val paymentMode = if (canChooseCredit) selectedMode else PaymentMode.CASH
    var isKeypadVisible by rememberSaveable(state.saleSessionId) { mutableStateOf(false) }

    val selectedCustomer = state.selectedCustomer
    val sufficient = state.isCashSufficient
    val tenderHint = lang.tr(
        "راجع المبلغ المقبوض. أدخل رقماً دون فواصل الآلاف، مثل ١٢٫٥٠.",
        "Check the cash received. Enter an amount without thousands separators, such as 12.50."
    )
    val changeLabel = lang.tr("أرجع للزبون", "Give back")
    val shortLabel = lang.tr("ناقص", "Short")
    val isExact = state.isExactCashTendered
    val errorMsg = state.checkoutErrorMessage

    if (state.isSaleQueueLocked && !state.isPaymentUnverifiedHold) {
        Text(state.saleLockMessage(lang), modifier = Modifier.verticalScroll(scrollState).padding(16.dp))
        return
    }
    if (state.isPaymentUnverifiedHold) {
        SaleRecoveryScreen(state, onCheckHeldStatus, onAcknowledgeRejectedSale, onRetryHeldSale)
        return
    }
    if (state.needsCustomerDecision) {
        Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(16.dp)) {
            UnavailableSaleCustomer(
                lang = lang,
                onClear = { onAssignCustomer(null) },
                onChoose = if (state.currentSession.canReadCustomers()) onEditInvoice else null
            )
            if (!state.currentSession.canReadCustomers()) {
                TextButton(onClick = onEditInvoice) { Text(lang.tr("مراجعة الفاتورة", "Review invoice")) }
            }
        }
        return
    }

    val cashBlock = state.saleBlock(paid = true)
    if (cashBlock != null && !canChooseCredit) {
        Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(16.dp)) {
            Text(lang.tr(cashBlock.ar, cashBlock.en), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onEditInvoice) { Text(lang.tr("مراجعة الفاتورة", "Review invoice")) }
        }
        return
    }

    val net = state.basketNetTotalExact
    val displayTotal = StitchBidiUtils.formatHumanMoney2dp(net, currency, lang)
    val confirmationTotal = if (paymentMode == PaymentMode.CREDIT) {
        StitchBidiUtils.reviewMoney(net, currency, lang)
    } else displayTotal

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("cash_payment_screen")
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Recoverable Checkout Error Banner
            if (errorMsg != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("payment_error_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissCheckoutError,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = lang.tr("إغلاق التنبيه", "Dismiss error"),
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // 1. Dominant Total Due Card (ST-10 / ST-11 Canonical Hero)
            StitchCard(
                shape = MaterialTheme.shapes.medium,
                containerColor = TraderTheme.palette.total,
                contentColor = TraderTheme.palette.onTotal,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (paymentMode == PaymentMode.CASH) lang.tr("المبلغ المطلوب سداده", "Amount Due")
                                else lang.tr("المبلغ المطلوب تقييده ديناً", "Credit Amount Due"),
                                style = MaterialTheme.typography.titleMedium,
                                color = TraderTheme.palette.totalCaption
                            )
                            Text(lang.tr("في السلة", "Basket") + " · " + lang.basketLineCount(state.basket.size),
                                style = MaterialTheme.typography.bodySmall, color = TraderTheme.palette.totalCaption)
                        }
                        Surface(
                            onClick = onEditInvoice,
                            shape = RoundedCornerShape(10.dp),
                            color = TraderTheme.palette.selection,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("payment_edit_invoice_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = lang.tr("تعديل", "Edit"),
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                    PaymentTotal(displayTotal)
                }
            }

            // 2. Compact Segmented Cash / Credit Mode Selector (Min 48dp touch targets)
            if (canChooseCredit) Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(4.dp),
                    maxItemsInEachRow = if (LocalDensity.current.fontScale >= 1.5f) 1 else 2,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Cash tab
                    Surface(
                        enabled = !paymentBusy,
                        onClick = {
                            selectedMode = PaymentMode.CASH
                            focusManager.clearFocus()
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (paymentMode == PaymentMode.CASH) TraderTheme.palette.selection else Color.Transparent,
                        shadowElevation = if (paymentMode == PaymentMode.CASH) 1.dp else 0.dp,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics {
                                selected = paymentMode == PaymentMode.CASH
                                role = Role.Tab
                            }
                            .testTag("payment_mode_cash_tab")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Payments,
                                contentDescription = null,
                                tint = if (paymentMode == PaymentMode.CASH) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = lang.tr("نقداً", "Cash"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (paymentMode == PaymentMode.CASH) FontWeight.Bold else FontWeight.Medium,
                                color = if (paymentMode == PaymentMode.CASH) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    // Credit tab
                    Surface(
                        enabled = !paymentBusy,
                        onClick = {
                            selectedMode = PaymentMode.CREDIT
                            focusManager.clearFocus()
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (paymentMode == PaymentMode.CREDIT) TraderTheme.palette.selection else Color.Transparent,
                        shadowElevation = if (paymentMode == PaymentMode.CREDIT) 1.dp else 0.dp,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics {
                                selected = paymentMode == PaymentMode.CREDIT
                                role = Role.Tab
                            }
                            .testTag("payment_mode_credit_tab")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = if (paymentMode == PaymentMode.CREDIT) financial.debit else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = lang.tr("على الحساب (آجل)", "Credit Sale"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (paymentMode == PaymentMode.CREDIT) FontWeight.Bold else FontWeight.Medium,
                                color = if (paymentMode == PaymentMode.CREDIT) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // =========================================================================
            // 3. CASH MODE: Tender Entry, Banknote Chips, Change/Shortfall Panel & Keypad
            // =========================================================================
            if (paymentMode == PaymentMode.CASH && cashBlock != null) {
                Text(lang.tr(cashBlock.ar, cashBlock.en), color = MaterialTheme.colorScheme.error)
            } else if (paymentMode == PaymentMode.CASH) {
                val cashTotalFitsEntry = state.cashTotalFitsEntry
                StitchCard(
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 16.dp),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = lang.tr("كم استلمت؟", "How much did you receive?"),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                        )
                        if (state.hasInvalidTender) Text("—", Modifier.testTag("payment_cash_received_text"))

                        // Large Numeric Input Container (ST-10)
                        SelectAllNumericField(
                            value = state.cashInputText,
                            onValueChange = onUpdateCashText,
                            isError = state.hasInvalidTender,
                            errorDescription = tenderHint,
                            singleLine = true,
                            label = {
                                Text(lang.tr("المقبوض ($currency)", "Cash received ($currency)"))
                            },
                            placeholder = {
                                Text(lang.tr("أدخل المبلغ", "Enter amount"))
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Payments,
                                    contentDescription = null,
                                    tint = androidx.compose.material3.LocalContentColor.current,
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            trailingIcon = {
                                if (state.cashInputText.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            onUpdateCashText("")
                                            focusManager.clearFocus()
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("keypad_btn_C")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Backspace,
                                            contentDescription = lang.tr("مسح القيمة", "Clear amount"),
                                            tint = androidx.compose.material3.LocalContentColor.current,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { focusManager.clearFocus() }
                            ),
                            textStyle = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontFamily = MonoFontFamily
                            ),

                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cash_tender_input")
                        )

                        // A mistyped tender can still be replaced when the total fits cash entry.
                        if (cashTotalFitsEntry) Surface(
                            onClick = {
                                onSetExactAmount()
                                focusManager.clearFocus()
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isExact) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                1.dp,
                                if (isExact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("cash_exact_button")
                        ) {
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = if (isExact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = lang.tr("المبلغ تماماً (بالضبط)", "Exact Match"),
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isExact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = displayTotal,
                                    modifier = Modifier.width(IntrinsicSize.Max),
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = MonoFontFamily
                                    ),
                                    color = if (isExact) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // Standard Bill Chips (10, 20, 50, 100, 200)
                        val bills = listOf(10, 20, 50, 100, 200)
                        val currencyShortTag = WesternFormatters.formatReceiptCurrencyTag(currency, lang)
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            bills.forEach { bill ->
                                val billExact = BigDecimal(bill)
                                val isSelectedBill = state.cashTenderedExact.compareTo(billExact) == 0
                                val coversDue = billExact >= state.basketNetTotalExact
                                Surface(
                                    onClick = {
                                        onSelectDenomination(bill)
                                        focusManager.clearFocus()
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = when {
                                        isSelectedBill -> MaterialTheme.colorScheme.primaryContainer
                                        coversDue -> MaterialTheme.colorScheme.surface
                                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                    },
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = when {
                                            isSelectedBill -> MaterialTheme.colorScheme.primary
                                            coversDue -> MaterialTheme.colorScheme.outlineVariant
                                            else -> Color.Transparent
                                        }
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .widthIn(min = 48.dp)
                                        .testTag("cash_bill_$bill")
                                ) {
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Row(
                                            modifier = Modifier.width(IntrinsicSize.Max).padding(horizontal = 5.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = WesternFormatters.formatHumanDecimal2dp(billExact),
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = if (isSelectedBill || coversDue) FontWeight.Bold else FontWeight.Medium
                                                ),
                                                color = when {
                                                    isSelectedBill -> MaterialTheme.colorScheme.onPrimaryContainer
                                                    coversDue -> MaterialTheme.colorScheme.onSurface
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }
                                            )
                                            Text(
                                                text = currencyShortTag,
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                                                color = if (isSelectedBill) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. One Clear High-Contrast Change / Shortfall Panel (ST-10 Section 3)
                if (sufficient) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = financial.incomeContainer,
                        border = BorderStroke(1.dp, financial.income.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PriceCheck,
                                        contentDescription = null,
                                        tint = financial.income,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = changeLabel,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = financial.income
                                    )
                                }

                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(state.changeDueExact, currency, lang),
                                    style = MaterialTheme.typography.displayMedium.copy(
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = financial.income,
                                    modifier = Modifier.testTag("payment_change_due_text")
                                )
                            }

                            HorizontalDivider(color = financial.income.copy(alpha = 0.2f))

                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val received = StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang)
                                val due = displayTotal
                                Text(
                                    text = "$received - $due",
                                    // Isolating each amount alone lets an RTL paragraph reverse the subtraction.
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = MonoFontFamily,
                                        textDirection = TextDirection.Ltr
                                    ),
                                    color = financial.income,
                                    modifier = Modifier.semantics {
                                        contentDescription = lang.tr(
                                            "المبلغ المقبوض $received ناقص المبلغ المطلوب $due",
                                            "Cash received $received minus amount due $due"
                                        )
                                    }
                                )
                                StitchBadge(
                                    text = if (isExact) lang.tr("حساب متطابق", "Exact") else lang.tr("مكتمل", "Covered"),
                                    tone = StitchBadgeTone.SUCCESS
                                )
                            }
                        }
                    }
                } else if (!state.hasInvalidTender && cashTotalFitsEntry &&
                    !paymentBusy &&
                    (onCompletePartialSale == null || !state.hasPartialTender)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = financial.warningContainer,
                        border = BorderStroke(1.dp, financial.warning.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = financial.warning,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = shortLabel,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = financial.warning
                                    )
                                }

                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(state.remainingUnpaidExact, currency, lang),
                                    style = MaterialTheme.typography.displayMedium.copy(
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = financial.warning,
                                    modifier = Modifier.testTag("payment_change_due_text")
                                )
                            }

                            HorizontalDivider(color = financial.warning.copy(alpha = 0.2f))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr(
                                        "استلم كامل المبلغ ($displayTotal) لإتمام البيع النقدي",
                                        "Collect full amount ($displayTotal) to complete cash sale"
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                    color = financial.warning.copy(alpha = 0.95f),
                                    modifier = Modifier.weight(1f)
                                )

                                if (state.basket.isNotEmpty()) {
                                    StitchTonalButton(
                                        onClick = {
                                            onSetExactAmount()
                                            focusManager.clearFocus()
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("recover_exact_cash_button")
                                    ) {
                                        Text(
                                            text = lang.tr("تعيين بالكامل", "Set Exact"),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (!cashTotalFitsEntry && state.basket.isNotEmpty() &&
                    (!state.hasInvalidTender || state.cashTotalExceedsLimit)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cash_collection_unrepresentable_warning")
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = if (state.cashTotalExceedsLimit) state.cashTotalLimitMessage(lang) else lang.tr(
                                    "المبلغ الصافي ($displayTotal) يحتوي على كسور نقدية غير قابلة للتحصيل. ${state.cashFractionAdvice(lang)}",
                                    "Net amount ($displayTotal) has fractions unpayable in cash. ${state.cashFractionAdvice(lang)}"
                                ),
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // Optional Keypad Toggle (Collapsible to prevent soft keyboard collision)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    TextButton(
                        onClick = {
                            isKeypadVisible = !isKeypadVisible
                            focusManager.clearFocus()
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("toggle_keypad_button")
                    ) {
                        Icon(
                            imageVector = if (isKeypadVisible) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isKeypadVisible) {
                                lang.tr("إخفاء لوحة أرقام الصندوق", "Hide Numpad")
                            } else {
                                lang.tr("لوحة أرقام الصندوق", "Show Numpad")
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                AnimatedVisibility(
                    visible = isKeypadVisible,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    CashierNumpadGrid(
                        lang = lang,
                        onKeypadPress = onKeypadPress,
                        onClearFocus = { focusManager.clearFocus() }
                    )
                }

                if (onCompletePartialSale != null && state.hasPartialTender && canChooseCredit) {
                    state.selectedCustomer?.takeUnless { it.isWalkIn }?.let { customer ->
                        TextButton(
                            onClick = { focusManager.clearFocus(); isCustomerPickerOpen = true },
                            enabled = !paymentBusy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("partial_payment_customer")
                        ) {
                            Text(lang.tr("تغيير الزبون: ${customer.name(lang)}", "Change customer: ${customer.name(lang)}"))
                        }
                    }
                }

                // Quick secondary option: Convert to Credit Sale (ST-10 Section 4)
                val convertToCreditLabel = lang.tr("تحويل إلى بيع آجل (على الحساب)", "Convert to Credit Sale")
                if (canChooseCredit && !paymentBusy) Surface(
                    onClick = {
                        selectedMode = PaymentMode.CREDIT
                        focusManager.clearFocus()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = convertToCreditLabel
                        }
                        .testTag("convert_to_credit_sale_button")
                ) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = convertToCreditLabel,
                            modifier = Modifier.fillMaxWidth(),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = financial.debit,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                // =========================================================================
                // 4. CREDIT MODE: Customer Identity, Ledger, Limit Meter & Invariants (ST-11)
                // =========================================================================
                StitchCard(
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (state.wouldCreditExceedCustomerLimit) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (selectedCustomer != null) {
                            // Customer Identity Header (ST-11)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.AccountCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(28.dp)
                                            )
                                        }
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = selectedCustomer.name(lang),
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = partyReference(
                                                selectedCustomer.id, selectedCustomer.code, selectedCustomer.phone, state.currentSession.isDemoSession
                                            ),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 12.sp,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        StitchBadge(
                                            text = lang.tr("زبون معتمد", "Verified Customer"),
                                            tone = StitchBadgeTone.SUCCESS
                                        )
                                    }
                                }

                                Surface(
                                    onClick = { isCustomerPickerOpen = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("payment_select_customer_button")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PersonSearch,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = lang.tr("تغيير", "Change"),
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                            // 2-Column Ledger Financial Breakdown (ST-11)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lang.tr("الرصيد السابق المستحق", "Previous Debt Due"),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val custBalanceExact = selectedCustomer.balanceExact
                                    val isCustBalKnown = state.isCustomerBalanceKnown && custBalanceExact != null
                                    val hasPositiveDebt = isCustBalKnown && custBalanceExact!! > BigDecimal.ZERO
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = StitchBidiUtils.formatHumanMoney2dp(if (isCustBalKnown) custBalanceExact else null, currency, lang),
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = if (!isCustBalKnown) MaterialTheme.colorScheme.onSurfaceVariant else if (hasPositiveDebt) financial.debit else MaterialTheme.colorScheme.onSurface
                                        )
                                        if (hasPositiveDebt) {
                                            StitchBadge(
                                                text = lang.tr("ذمة سابقة", "Owed"),
                                                tone = StitchBadgeTone.WARNING
                                            )
                                        } else if (!isCustBalKnown) {
                                            StitchBadge(
                                                text = lang.tr("الرصيد غير متاح", "Balance unavailable"),
                                                tone = StitchBadgeTone.NEUTRAL
                                            )
                                        }
                                    }
                                }

                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(
                                        text = if (selectedCustomer.creditLimitExact != null) {
                                            lang.tr("سقف الائتمان المعتمد", "Approved Credit Limit")
                                        } else {
                                            lang.tr("سقف الائتمان", "Credit Limit")
                                        },
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (selectedCustomer.creditLimitExact != null) {
                                            StitchBidiUtils.formatHumanMoney2dp(selectedCustomer.creditLimitExact, currency, lang)
                                        } else {
                                            lang.tr("غير محدد", "Not set")
                                        },
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            // Credit Limit Meter & Projection
                            val custBalanceExact = selectedCustomer.balanceExact
                            val isCustBalKnown = state.isCustomerBalanceKnown && custBalanceExact != null
                            val creditLimitExact = selectedCustomer.creditLimitExact
                            val projectedBalanceExact = state.projectedCustomerBalanceIfCreditExact ?: if (isCustBalKnown) custBalanceExact?.add(state.basketNetTotalExact) else null
                            val overLimit = state.wouldCreditExceedCustomerLimit

                            if (isCustBalKnown && projectedBalanceExact != null) {
                                if (creditLimitExact == null) {
                                    val projectedFormatted = StitchBidiUtils.formatHumanMoney2dp(projectedBalanceExact, currency, lang)
                                    Text(
                                        text = lang.tr(
                                            "سقف الائتمان غير محدد لهذا الزبون (إرشادي) — الرصيد المتوقع بعد العملية: $projectedFormatted",
                                            "No credit limit set for customer (advisory) — Projected balance after sale: $projectedFormatted"
                                        ),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                } else {
                                    val consumptionRatio = if (creditLimitExact > BigDecimal.ZERO) {
                                        projectedBalanceExact.divide(creditLimitExact, 4, RoundingMode.HALF_UP)
                                            .toFloat()
                                            .coerceIn(0f, 1f)
                                    } else if (projectedBalanceExact > BigDecimal.ZERO) {
                                        1f
                                    } else 0f

                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = lang.tr("نسبة استهلاك السقف بعد الفاتورة", "Limit Usage After Sale"),
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "${(consumptionRatio * 100).toInt()}%",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = MonoFontFamily
                                                ),
                                                color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        LinearProgressIndicator(
                                            progress = { consumptionRatio },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp)),
                                            color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                                        )

                                        if (!overLimit) {
                                            val safeRemainingExact = creditLimitExact.subtract(projectedBalanceExact).coerceAtLeast(BigDecimal.ZERO)
                                            val safeRemainingFormatted = StitchBidiUtils.formatHumanMoney2dp(safeRemainingExact, currency, lang)
                                            Text(
                                                text = lang.tr(
                                                    "ضمن الحد الائتماني الآمن (متبقي $safeRemainingFormatted متاح)",
                                                    "Within safe credit ceiling ($safeRemainingFormatted available)"
                                                ),
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                                                color = financial.income
                                            )
                                        }
                                    }
                                }
                            } else {
                                Text(
                                    text = lang.tr(
                                        "الرصيد الحالي غير متاح — لا يمكن احتساب نسبة استهلاك السقف التقديرية",
                                        "Current balance unavailable — cannot calculate projected limit usage"
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            // Projected Post-Transaction Balance Summary Box (ST-11)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = lang.tr("الرصيد الإجمالي بعد هذه الفاتورة", "Projected Total Debt"),
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${StitchBidiUtils.formatHumanMoney2dp(if (isCustBalKnown) custBalanceExact else null, currency, lang)} + $displayTotal",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 12.sp,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Text(
                                        text = StitchBidiUtils.formatHumanMoney2dp(if (isCustBalKnown) projectedBalanceExact else null, currency, lang),
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = if (overLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            // Over-limit Warning Alert Banner
                            if (overLimit) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("payment_credit_limit_warning")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.WarningAmber,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = lang.tr(
                                                "يتجاوز سقف الدين المسموح بمقدار ${StitchBidiUtils.formatHumanMoney2dp(state.creditCeilingExcessExact, currency, lang)}. استلم الفاتورة نقداً، أو غيّر الزبون.",
                                                "Exceeds credit ceiling by ${StitchBidiUtils.formatHumanMoney2dp(state.creditCeilingExcessExact, currency, lang)}. Collect cash or change customer."
                                            ),
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        } else {
                            // Unlinked Customer / Walk-in State
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Person,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = lang.tr(
                                        "يلزم تحديد زبون مسجل لتقييد الذمة الآجلة",
                                        "Select a registered customer for credit sale"
                                    ),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )

                                Surface(
                                    onClick = { isCustomerPickerOpen = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("payment_select_customer_button")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PersonSearch,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = lang.tr("اختيار زبون مسجل", "Select Registered Customer"),
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Accounting Notice Card (ST-11 Section 4)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            tint = financial.debit,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = lang.tr("قيد الحساب والذمم", "Ledger & Credit Note"),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = lang.tr(
                                    "سيسجل المبلغ كاملاً ($confirmationTotal) كذمة مستحقة على حساب الزبون. المقبوض نقداً: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}.",
                                    "Full amount ($confirmationTotal) will be debited to customer account. Cash received: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}."
                                ),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // =========================================================================
        // 5. Authoritative Single Final Confirmation Dock (Fixed at Bottom)
        // =========================================================================
        Surface(
            color = TraderTheme.palette.nav,
            contentColor = TraderTheme.palette.navText,
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (paymentMode == PaymentMode.CASH && cashBlock != null) {
                    Text(lang.tr(
                        "للبيع دون قبض، اختر البيع الآجل وحدد حساب الزبون.",
                        "To sell without taking cash, choose Credit and select the customer’s account."
                    ))
                } else if (paymentMode == PaymentMode.CASH && onCompletePartialSale != null && state.hasPartialTender) {
                    PartialPaymentAction(state, { isCustomerPickerOpen = true }, onCompletePartialSale)
                } else if (paymentMode == PaymentMode.CASH) {
                    // Keep each currency tag with its amount when the footer wraps.
                    fun cashAmount(value: BigDecimal) =
                        StitchBidiUtils.formatHumanMoney2dp(value, currency, lang).replace(' ', '\u00A0')

                    Text(
                        text = when {
                            state.isPaymentUnverifiedHold -> lang.tr(
                                "العملية قيد التحقق — يرجى الانتظار لتأكيد الدفع",
                                "Payment pending verification — awaiting confirmation"
                            )
                            state.hasRecoveryScopeMismatch -> lang.tr(
                                "تغيّر نطاق الجلسة أو المستودع منذ فتح المسودة — ارجع وأعد فتح المسودة للتحقق.",
                                "Session or warehouse changed since opening draft — return and reopen draft to verify."
                            )
                            state.hasInsufficientBasketStock -> lang.tr(
                                "تتجاوز بعض الأصناف المخزون المتاح — ارجع لتعديل السلة.",
                                "Some items exceed available stock — return to edit basket."
                            )
                            state.cashTotalExceedsLimit -> lang.tr(
                                "تجاوز الإجمالي حد الدفع نقدًا. عدّل السلة.",
                                "Total exceeds the cash limit. Edit the basket."
                            )
                            state.hasInvalidTender -> lang.tr("راجع المبلغ المقبوض.", "Check the cash received.")
                            state.isCashCollectionUnrepresentable -> lang.tr(
                                "كسور نقدية غير قابلة للتحصيل. ${state.cashFractionAdvice(lang)}",
                                "Unpayable cash fractions. ${state.cashFractionAdvice(lang)}"
                            )
                            !sufficient -> {
                                val shortfall = "$shortLabel: ${cashAmount(state.remainingUnpaidExact)}"
                                when {
                                    state.cashTenderedExact.signum() <= 0 || state.currentSession.isDemoSession -> shortfall
                                    state.isNetworkOffline -> lang.tr(
                                        "$shortfall • السداد الجزئي يتطلب اتصالاً", "$shortfall • Partial payment requires a connection"
                                    )
                                    !state.currentSession.canReadCustomers() -> lang.tr(
                                        "$shortfall • لا تملك صلاحية حسابات الزبائن", "$shortfall • No customer account access"
                                    )
                                    else -> shortfall
                                }
                            }
                            state.changeDueExact > java.math.BigDecimal.ZERO -> lang.tr(
                                "المقبوض: ${cashAmount(state.cashTenderedExact)} • $changeLabel: ${cashAmount(state.changeDueExact)}",
                                "Received: ${cashAmount(state.cashTenderedExact)} • $changeLabel: ${cashAmount(state.changeDueExact)}"
                            )
                            else -> lang.tr(
                                "المقبوض: ${cashAmount(state.cashTenderedExact)} • بدون باقي (مطابق)",
                                "Received: ${cashAmount(state.cashTenderedExact)} • Exact"
                            )
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = if (state.isPaymentUnverifiedHold || state.hasRecoveryScopeMismatch || state.hasInsufficientBasketStock || state.isCashCollectionUnrepresentable) TraderTheme.palette.focusInverse else if (sufficient) TraderTheme.palette.totalCaption else TraderTheme.palette.focusInverse
                    )

                    // Primary confirmation button (ST-10)
                    Button(
                        onClick = onCompleteSale,
                        enabled = state.basket.isNotEmpty() && sufficient && !state.hasRecoveryScopeMismatch && !state.hasInsufficientBasketStock && !state.isCashCollectionUnrepresentable && !state.hasUnresolvedSaleTax && !state.isSubmittingSale && !state.isPaymentUnverifiedHold,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TraderTheme.palette.phoneAction,
                            contentColor = TraderTheme.palette.onPhoneAction,
                            disabledContainerColor = TraderTheme.palette.disabled,
                            disabledContentColor = TraderTheme.palette.onDisabled
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .testTag("complete_sale_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Payments,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = lang.tr(
                                "تأكيد واستلام النقد (${cashAmount(net)})",
                                "Confirm Cash Sale (${cashAmount(net)})"
                            ),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }


                } else {
                    // Consequence line for credit sale
                    val overLimit = state.wouldCreditExceedCustomerLimit
                    val walkIn = selectedCustomer?.isWalkIn == true
                    val isDetailLoading = selectedCustomer != null && !selectedCustomer.isDetailLoaded
                    val isConfiguredLimitUnknownBalance = selectedCustomer != null && selectedCustomer.creditLimitExact != null && !state.isCustomerBalanceKnown
                    val eligible = selectedCustomer != null && !walkIn && !isDetailLoading &&
                        !overLimit && !isConfiguredLimitUnknownBalance
                    Text(
                        text = when {
                            state.hasRecoveryScopeMismatch -> lang.tr(
                                "تغيّر نطاق الجلسة أو المستودع منذ فتح المسودة — ارجع وأعد فتح المسودة للتحقق.",
                                "Session or warehouse changed since opening draft — return and reopen draft to verify."
                            )
                            state.hasInsufficientBasketStock -> lang.tr(
                                "تتجاوز بعض الأصناف المخزون المتاح — ارجع لتعديل السلة.",
                                "Some items exceed available stock — return to edit basket."
                            )
                            selectedCustomer == null || walkIn -> lang.tr(
                                "اختر حساب الزبون لتسجيل الدين",
                                "Choose the customer's own account for credit"
                            )
                            isDetailLoading -> lang.tr(
                                "جاري تحميل بيانات وسقف ائتمان الزبون...",
                                "Loading customer credit details..."
                            )
                            isConfiguredLimitUnknownBalance -> lang.tr(
                                "الرصيد غير معروف لسقف الائتمان المحدد",
                                "Customer balance unknown for configured credit limit"
                            )
                            overLimit -> lang.tr(
                                "يتجاوز سقف الدين بمقدار ${StitchBidiUtils.formatHumanMoney2dp(state.creditCeilingExcessExact, currency, lang)}",
                                "Exceeds credit limit by ${StitchBidiUtils.formatHumanMoney2dp(state.creditCeilingExcessExact, currency, lang)}"
                            )
                            confirmationTotal != displayTotal -> if (selectedCustomer.creditLimitExact == null) {
                                lang.tr("لم يُحدّد سقف ائتماني. لن يُسجّل قبض نقدي.", "No credit limit set. No cash will be recorded.")
                            } else lang.tr("لن يُسجّل قبض نقدي لهذا البيع.", "No cash will be recorded for this sale.")
                            selectedCustomer.creditLimitExact == null -> lang.tr(
                                "سقف الائتمان غير محدد (إرشادي) • قيد على الحساب: $confirmationTotal",
                                "Credit limit unset (advisory) • Debit: $confirmationTotal"
                            )
                            else -> lang.tr(
                                "قيد على الحساب: $confirmationTotal • الصندوق: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}",
                                "Account Debit: $confirmationTotal • Cash: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}"
                            )
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = if (!state.hasRecoveryScopeMismatch && !state.hasInsufficientBasketStock && eligible) {
                            TraderTheme.palette.totalCaption
                        } else {
                            TraderTheme.palette.navText
                        }
                    )

                    // Primary confirmation button (ST-11)
                    Button(
                        onClick = onCompleteCreditSale,
                        enabled = canChooseCredit && eligible && state.basket.isNotEmpty() && !state.hasRecoveryScopeMismatch && !state.hasInsufficientBasketStock && !state.hasUnresolvedSaleTax && !state.isSubmittingSale && !state.isPaymentUnverifiedHold,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = TraderTheme.palette.phoneAction,
                            contentColor = TraderTheme.palette.onPhoneAction,
                            disabledContainerColor = TraderTheme.palette.disabled,
                            disabledContentColor = TraderTheme.palette.onDisabled
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 54.dp)
                            .testTag("complete_credit_sale_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                selectedCustomer == null || walkIn -> lang.tr(
                                    "اختر زبونًا للبيع الآجل",
                                    "Choose a customer for credit"
                                )
                                isDetailLoading -> lang.tr(
                                    "جاري تحميل بيانات الزبون...",
                                    "Loading Customer Details..."
                                )
                                isConfiguredLimitUnknownBalance -> lang.tr(
                                    "الرصيد غير معروف لسقف الائتمان",
                                    "Credit Blocked: Balance Unknown"
                                )
                                overLimit -> lang.tr(
                                    "متوقف لتجاوز سقف الدين",
                                    "Credit Blocked: Over Limit"
                                )
                                else -> lang.tr(
                                    "تأكيد البيع على الحساب · $confirmationTotal",
                                    "Confirm Credit Sale · $confirmationTotal"
                                )
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }


                }
            }
        }
    }

    if (isCustomerPickerOpen && canChooseCredit) {
        CustomerPickerModalSheet(
            customers = state.customers,
            selectedCustomerId = state.selectedCustomerId,
            basketNetTotalIls = state.basketNetTotalIls,
            lang = lang,
            onDismiss = { isCustomerPickerOpen = false },
            onSelectCustomer = { customer ->
                onAssignCustomer(customer)
                isCustomerPickerOpen = false
            },
            state = state,
            onSearchCustomers = onSearchCustomers,
            onLoadMoreCustomers = onLoadMoreCustomers,
            partialDue = if (paymentMode == PaymentMode.CASH && state.hasPartialTender) state.remainingUnpaidExact else null
        )
    }
}

/** Numeric keys retain their familiar LTR positions in either app language. */
@Composable
private fun CashierNumpadGrid(
    lang: com.example.model.AppLanguage,
    onKeypadPress: (String) -> Unit,
    onClearFocus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9"),
        listOf(".", "0", "BACK")
    )

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            rows.forEach { rowKeys ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowKeys.forEach { key ->
                        Surface(
                            onClick = {
                                onClearFocus()
                                onKeypadPress(key)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = when (key) {
                                "BACK" -> MaterialTheme.colorScheme.surfaceVariant
                                else -> MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("cash_key_$key")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (key == "BACK") {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Backspace,
                                        contentDescription = lang.tr("حذف خانة", "Backspace"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                } else {
                                    Text(
                                        text = key,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PartialPaymentAction(
    state: TraderUiState,
    chooseCustomer: () -> Unit,
    confirm: (PartialSaleReview) -> Unit
) {
    val lang = state.language
    val customer = state.selectedCustomer?.takeUnless { it.isWalkIn }
    val review = state.partialSaleReview()
    var reviewing by remember(review) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val dueAmount = StitchBidiUtils.reviewMoney(state.remainingUnpaidExact, state.businessInfo.defaultCurrency, lang)
        .replace(' ', '\u00A0')
    val saleProblem = when {
        state.hasRecoveryScopeMismatch -> lang.tr("أعد فتح المسودة", "Reopen the draft")
        state.hasInsufficientBasketStock -> lang.tr("راجع المخزون", "Check basket stock")
        state.hasUnresolvedSaleTax -> lang.tr("راجع الضريبة", "Check sale tax")
        state.hasUnsupportedProductionDiscount -> lang.tr("راجع الخصم", "Check discount")
        state.isActionBusy || state.isSubmittingSale || state.isResumingDraft -> lang.tr("يرجى الانتظار", "Please wait")
        else -> null
    }
    val blocked = saleProblem ?: when {
        customer == null -> if (state.canChooseCredit) null else lang.tr("الحساب غير متاح", "Customer account unavailable")
        !customer.isDetailLoaded -> lang.tr("تحقق من بيانات الزبون", "Check customer details")
        state.isCreditSaleBlockedByUnknownBalance -> lang.tr("رصيد الزبون غير معروف", "Customer balance unknown")
        state.partialExceedsLimit -> lang.tr("المتبقي يتجاوز سقف الدين", "Remainder exceeds credit limit")
        review == null -> lang.tr("راجع حساب الزبون", "Check customer account")
        else -> null
    }
    Text(
        blocked ?: lang.tr("المتبقي على الحساب: $dueAmount", "Remaining on account: $dueAmount"),
        style = MaterialTheme.typography.bodySmall, color = TraderTheme.palette.focusInverse,
        modifier = Modifier.testTag("partial_payment_status").semantics {
            liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
        }
    )
    val choose = saleProblem == null && review == null && state.canChooseCredit
    Button(
        onClick = {
            focus.clearFocus()
            if (choose) chooseCustomer() else reviewing = true
        },
        enabled = choose || review != null,
        colors = ButtonDefaults.buttonColors(
            containerColor = TraderTheme.palette.phoneAction,
            contentColor = TraderTheme.palette.onPhoneAction,
            disabledContainerColor = TraderTheme.palette.disabled,
            disabledContentColor = TraderTheme.palette.onDisabled
        ),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .testTag(if (choose) "partial_payment_choose_customer" else "review_partial_payment")
    ) {
        Text(if (choose) lang.tr("اختر زبوناً للسداد الجزئي", "Choose customer for partial payment")
            else lang.tr("مراجعة السداد الجزئي", "Review partial payment"))
    }
    if (reviewing && review != null) {
        val total = StitchBidiUtils.reviewMoney(state.basketNetTotalExact, review.currency, lang)
        val paid = StitchBidiUtils.formatHumanMoney2dp(review.cash, review.currency, lang)
        val due = StitchBidiUtils.reviewMoney(review.due, review.currency, lang)
        // Keep the number's origin inside its own measured box, even in an RTL row.
        val amountStyle = MaterialTheme.typography.bodyLarge.copy(
            textDirection = TextDirection.Ltr, fontWeight = FontWeight.SemiBold
        )
        TraderDialog(
            onDismissRequest = { reviewing = false },
            title = { Text(lang.tr("سداد جزئي", "Partial payment")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DetailLine {
                        Text(review.customer.name(lang), style = MaterialTheme.typography.titleSmall)
                        Text(
                            partyReference(review.customer.id, review.customer.code, review.customer.phone, state.currentSession.isDemoSession),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    DetailLine {
                        Text(lang.tr("إجمالي الفاتورة:", "Invoice total:"), style = MaterialTheme.typography.bodySmall)
                        Text(total, style = amountStyle)
                    }
                    DetailLine {
                        Text(lang.tr("المقبوض نقداً:", "Cash received:"), style = MaterialTheme.typography.bodySmall)
                        Text(paid, style = amountStyle)
                    }
                    Surface(Modifier.fillMaxWidth(), color = TraderTheme.palette.balance,
                        contentColor = TraderTheme.palette.onBalance, shape = MaterialTheme.shapes.small) {
                        Column(Modifier.padding(8.dp)) {
                            Text(lang.tr("المتبقي على حساب الزبون:", "Balance due on account:"),
                                style = MaterialTheme.typography.bodySmall)
                            Text(due, Modifier.fillMaxWidth(), fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            },
            confirmButton = {
                StitchPrimaryButton(onClick = { reviewing = false; confirm(review) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_partial_payment")) {
                    Text(lang.tr("تأكيد البيع", "Confirm sale"))
                }
            },
            dismissButton = {
                TextButton(onClick = { reviewing = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(lang.tr("إلغاء", "Cancel"))
                }
            }
        )
    }
}

/** Use the full line before reducing the display size. Leave system text scaling intact. */
@Composable
private fun PaymentTotal(amount: String) {
    val measurer = rememberTextMeasurer()
    val base = MaterialTheme.typography.displayLarge.copy(textDirection = TextDirection.Ltr,
        textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val width = constraints.maxWidth
        val size = remember(amount, width, density, base, measurer) {
            listOf(29, 26, 24, 22, 20, 18, 16).firstOrNull { sp ->
                measurer.measure(amount, style = base.copy(fontSize = sp.sp), softWrap = false).size.width <= width
            }
        }
        // Reserve a scrollable, untruncated fallback for values wider than the whole card.
        val overflow = if (size == null) Modifier.horizontalScroll(rememberScrollState()) else Modifier
        Text(amount, Modifier.fillMaxWidth().then(overflow).testTag("payment_total_due_text"),
            style = base.copy(fontSize = (size ?: 16).sp), color = TraderTheme.palette.onTotal,
            softWrap = false, maxLines = 1)
    }
}

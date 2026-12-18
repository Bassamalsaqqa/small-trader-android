package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Customer
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericOutlinedTextField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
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
    onAcknowledgeRejectedSale: () -> Unit = {},
    onCompletePartialSale: ((PartialSaleReview) -> Unit)? = null
) {
    val lang = state.language
    val financial = TraderTheme.financial
    val currency = state.businessInfo.defaultCurrency
    val focusManager = LocalFocusManager.current
    val scrollState = rememberScrollState()
    var isCustomerPickerOpen by rememberSaveable(state.saleSessionId) { mutableStateOf(false) }

    var paymentMode by rememberSaveable(state.saleSessionId) { mutableStateOf(PaymentMode.CASH) }
    var isKeypadVisible by rememberSaveable(state.saleSessionId) { mutableStateOf(false) }

    val selectedCustomer = state.selectedCustomer
    val sufficient = state.isCashSufficient
    val isExact = state.isExactCashTendered
    val errorMsg = state.checkoutErrorMessage

    if (state.isPaymentUnverifiedHold) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("cash_payment_screen")
        ) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("held_sale_status_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = if (state.activeReceipt?.outboxStatus == "rejected") lang.tr(
                                "رُفض البيع — يلزم تأكيد معالجة النقد", "Sale rejected — cash handling needs acknowledgement"
                            ) else lang.tr(
                                "العملية قيد التحقق — يرجى الانتظار لتأكيد الدفع",
                                "Payment pending verification — awaiting confirmation"
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    if (state.activeReceipt?.outboxStatus == "rejected") {
                        Text(lang.tr(
                            "رُفض البيع ولم تُصدر فاتورة. عالج النقد المستلم خارج التطبيق ثم أكد. هذا الإقرار لا يسجل دفعة أو استرداداً.",
                            "Sale rejected; no invoice was issued. Handle any collected cash outside the app, then acknowledge. This records no payment or refund."
                        ))
                        Text(if (state.activeReceipt.hasLocalTenderDetails) lang.tr(
                            "النقد المستلم: \u2066${state.activeReceipt.cashReceivedExact.toPlainString()}\u2069 — الباقي: \u2066${state.activeReceipt.changeReturnedExact.toPlainString()}\u2069",
                            "Tender collected: \u2066${state.activeReceipt.cashReceivedExact.toPlainString()}\u2069 — change: \u2066${state.activeReceipt.changeReturnedExact.toPlainString()}\u2069"
                        ) else lang.tr("تفاصيل النقد السابقة غير معروفة. تحقق منها بنفسك.", "Historical tender and change are unknown. Verify cash handling yourself."))
                        Button(onClick = onAcknowledgeRejectedSale, enabled = !state.isSubmittingSale,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("acknowledge_rejected_cash")) {
                            Text(lang.tr("أؤكد معالجة النقد — العودة لتعديل البيع", "I have handled the cash — return to edit sale"))
                        }
                    }
                    Button(
                        onClick = onCheckHeldStatus,
                        enabled = !state.isSubmittingSale,
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("check_held_status_button")
                    ) {
                        Text(
                            text = if (state.isSubmittingSale) {
                                lang.tr("جارٍ التحقق من الدفع…", "Checking payment status…")
                            } else lang.tr("التحقق من حالة الدفع", "Check Payment Status"),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }
        }
        return
    }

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
                    color = financial.debitContainer,
                    border = BorderStroke(1.dp, financial.debit.copy(alpha = 0.45f)),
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
                            tint = financial.debit,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = financial.debit,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissCheckoutError,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = lang.tr("إغلاق التنبيه", "Dismiss error"),
                                tint = financial.debit,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // 1. Dominant Total Due Card (ST-10 / ST-11 Canonical Hero)
            StitchCard(
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (paymentMode == PaymentMode.CASH) {
                                lang.tr("المبلغ المطلوب سداده", "Amount Due")
                            } else {
                                lang.tr("المبلغ المطلوب تقييده ديناً", "Credit Amount Due")
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang),
                                style = MaterialTheme.typography.displayMedium.copy(
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("payment_total_due_text")
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${WesternFormatters.formatInt(state.basket.size)} ${lang.tr("أصناف في السلة", "items in basket")}",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        )
                    }

                    // Quick invoice edit affordance
                    Surface(
                        onClick = onEditInvoice,
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
            }

            // 2. Compact Segmented Cash / Credit Mode Selector (Min 48dp touch targets)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Cash tab
                    Surface(
                        onClick = {
                            paymentMode = PaymentMode.CASH
                            focusManager.clearFocus()
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (paymentMode == PaymentMode.CASH) MaterialTheme.colorScheme.surface else Color.Transparent,
                        border = if (paymentMode == PaymentMode.CASH) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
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
                        onClick = {
                            paymentMode = PaymentMode.CREDIT
                            focusManager.clearFocus()
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (paymentMode == PaymentMode.CREDIT) MaterialTheme.colorScheme.surface else Color.Transparent,
                        border = if (paymentMode == PaymentMode.CREDIT) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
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
            if (paymentMode == PaymentMode.CASH) {
                StitchCard(
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr("المبلغ المستلم نقداً", "Cash Received"),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("payment_cash_received_text")
                            )
                        }

                        // Large Numeric Input Container (ST-10)
                        SelectAllNumericOutlinedTextField(
                            value = state.cashInputText,
                            onValueChange = { input ->
                                val cleaned = input.filter { it.isDigit() || it == '.' }
                                onUpdateCashText(cleaned)
                            },
                            singleLine = true,
                            label = {
                                Text(
                                    lang.tr(
                                        if (currency == "ILS") "المبلغ المستلم بالشيكل" else "المبلغ المستلم ($currency)",
                                        "Tender Amount ($currency)"
                                    )
                                )
                            },
                            placeholder = {
                                Text(WesternFormatters.formatHumanDecimal2dp(state.basketNetTotalExact))
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Payments,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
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
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("cash_tender_input")
                        )

                        // Quick Denominations Section (ST-10)
                        Text(
                            text = lang.tr("فئات نقدية سريعة:", "Quick Cash Presets:"),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Exact Match Preset Button (Prefills exact net due)
                        Surface(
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
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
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
                                    text = StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang),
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("cash_bill_$bill")
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 6.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = "$bill",
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = if (isSelectedBill || coversDue) FontWeight.Bold else FontWeight.Medium,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = when {
                                                isSelectedBill -> MaterialTheme.colorScheme.onPrimaryContainer
                                                coversDue -> MaterialTheme.colorScheme.onSurface
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                            }
                                        )
                                        Text(
                                            text = currencyShortTag,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                                            color = when {
                                                isSelectedBill -> MaterialTheme.colorScheme.primary
                                                coversDue -> MaterialTheme.colorScheme.onSurfaceVariant
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                            }
                                        )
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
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
                                        text = lang.tr("الباقي للزبون (الفكة المستحقة)", "Change to Customer"),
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

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang)} - ${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}",
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                                    color = financial.income
                                )
                                StitchBadge(
                                    text = if (isExact) lang.tr("حساب متطابق", "Exact") else lang.tr("مكتمل", "Covered"),
                                    tone = StitchBadgeTone.SUCCESS
                                )
                            }
                        }
                    }
                } else {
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
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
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
                                        text = lang.tr("المبلغ المستلم غير كافٍ (نقص نقدي)", "Cash Shortfall"),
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
                                        "استلم كامل المبلغ (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}) لإتمام البيع النقدي",
                                        "Collect full amount (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}) to complete cash sale"
                                    ),
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                    color = financial.warning.copy(alpha = 0.95f),
                                    modifier = Modifier.weight(1f)
                                )

                                if (state.basket.isNotEmpty()) {
                                    FilledTonalButton(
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

                if (state.isCashCollectionUnrepresentable) {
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
                                text = lang.tr(
                                    "المبلغ الصافي (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}) يحتوي على كسور نقدية غير قابلة للتحصيل — اختر البيع الآجل أو عدّل السلة.",
                                    "Net amount (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}) has fractions unpayable in cash — select credit sale or adjust basket."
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

                if (onCompletePartialSale != null && state.hasPartialTender) {
                    PartialPaymentAction(state, { isCustomerPickerOpen = true }, onCompletePartialSale)
                }

                // Quick secondary option: Convert to Credit Sale (ST-10 Section 4)
                val convertToCreditLabel = lang.tr("تحويل إلى بيع آجل (على الحساب)", "Convert to Credit Sale")
                Surface(
                    onClick = {
                        paymentMode = PaymentMode.CREDIT
                        focusManager.clearFocus()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics {
                            role = Role.Button
                            contentDescription = convertToCreditLabel
                        }
                        .testTag("convert_to_credit_sale_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountBalanceWallet,
                            contentDescription = null,
                            tint = financial.debit,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = convertToCreditLabel,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = financial.debit,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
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
                            financial.debit.copy(alpha = 0.5f)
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
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            val phone = selectedCustomer.phone
                                            if (!phone.isNullOrBlank()) {
                                                Text(
                                                    text = phone,
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        fontSize = 12.sp,
                                                        fontFamily = MonoFontFamily
                                                    ),
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            StitchBadge(
                                                text = lang.tr("زبون معتمد", "Verified Customer"),
                                                tone = StitchBadgeTone.SUCCESS
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    onClick = { isCustomerPickerOpen = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                                                color = if (overLimit) financial.debit else MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        LinearProgressIndicator(
                                            progress = { consumptionRatio },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(4.dp)),
                                            color = if (overLimit) financial.debit else MaterialTheme.colorScheme.primary,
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
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                                            text = "${StitchBidiUtils.formatHumanMoney2dp(if (isCustBalKnown) custBalanceExact else null, currency, lang)} + ${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}",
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
                                        color = if (overLimit) financial.debit else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }

                            // Over-limit Warning Alert Banner
                            if (overLimit) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = financial.debitContainer,
                                    border = BorderStroke(1.dp, financial.debit.copy(alpha = 0.45f)),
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
                                            tint = financial.debit,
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
                                            color = financial.debit,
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
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                                    "سيسجل المبلغ كاملاً (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}) كذمة مستحقة على حساب الزبون. المقبوض نقداً: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}.",
                                    "Full amount (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}) will be debited to customer account. Cash received: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}."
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
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (paymentMode == PaymentMode.CASH) {
                    // Consequence line for cash sale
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
                            state.isCashCollectionUnrepresentable -> lang.tr(
                                "كسور نقدية غير قابلة للتحصيل — اختر البيع الآجل أو عدّل السلة.",
                                "Unpayable cash fractions — select credit sale or adjust basket."
                            )
                            !sufficient -> lang.tr(
                                "المتبقي لإتمام البيع: ${StitchBidiUtils.formatHumanMoney2dp(state.remainingUnpaidExact, currency, lang)}",
                                "Shortfall: ${StitchBidiUtils.formatHumanMoney2dp(state.remainingUnpaidExact, currency, lang)}"
                            )
                            state.changeDueExact > java.math.BigDecimal.ZERO -> lang.tr(
                                "المقبوض: ${StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang)} • الباقي: ${StitchBidiUtils.formatHumanMoney2dp(state.changeDueExact, currency, lang)}",
                                "Received: ${StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang)} • Change: ${StitchBidiUtils.formatHumanMoney2dp(state.changeDueExact, currency, lang)}"
                            )
                            else -> lang.tr(
                                "المقبوض: ${StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang)} • بدون باقي (مطابق)",
                                "Received: ${StitchBidiUtils.formatHumanMoney2dp(state.cashTenderedExact, currency, lang)} • Exact"
                            )
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = if (state.isPaymentUnverifiedHold || state.hasRecoveryScopeMismatch || state.hasInsufficientBasketStock || state.isCashCollectionUnrepresentable) financial.warning else if (sufficient) MaterialTheme.colorScheme.onSurfaceVariant else financial.warning,
                        maxLines = if (state.hasRecoveryScopeMismatch || state.hasInsufficientBasketStock) Int.MAX_VALUE else 2,
                        overflow = if (state.hasRecoveryScopeMismatch || state.hasInsufficientBasketStock) TextOverflow.Clip else TextOverflow.Ellipsis
                    )

                    // Primary confirmation button (ST-10)
                    Button(
                        onClick = onCompleteSale,
                        enabled = state.basket.isNotEmpty() && sufficient && !state.hasRecoveryScopeMismatch && !state.hasInsufficientBasketStock && !state.isCashCollectionUnrepresentable && !state.hasUnresolvedSaleTax && !state.isSubmittingSale && !state.isPaymentUnverifiedHold,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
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
                                "تأكيد واستلام النقد (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)})",
                                "Confirm Cash Sale (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)})"
                            ),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }


                } else {
                    // Consequence line for credit sale
                    val overLimit = state.wouldCreditExceedCustomerLimit
                    val isDetailLoading = selectedCustomer != null && !selectedCustomer.isDetailLoaded
                    val isConfiguredLimitUnknownBalance = selectedCustomer != null && selectedCustomer.creditLimitExact != null && !state.isCustomerBalanceKnown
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
                            selectedCustomer == null -> lang.tr(
                                "يلزم اختيار زبون مسجل للبيع الآجل",
                                "Select a customer for credit sale"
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
                            selectedCustomer.creditLimitExact == null -> lang.tr(
                                "سقف الائتمان غير محدد (إرشادي) • قيد على الحساب: ${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}",
                                "Credit limit unset (advisory) • Debit: ${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)}"
                            )
                            else -> lang.tr(
                                "قيد على الحساب: ${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)} • الصندوق: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}",
                                "Account Debit: ${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)} • Cash: ${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)}"
                            )
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = if (!state.hasRecoveryScopeMismatch && !state.hasInsufficientBasketStock && selectedCustomer != null && !overLimit && !isConfiguredLimitUnknownBalance && !isDetailLoading) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            financial.debit
                        },
                        maxLines = if (state.hasRecoveryScopeMismatch || state.hasInsufficientBasketStock) Int.MAX_VALUE else 1,
                        overflow = if (state.hasRecoveryScopeMismatch || state.hasInsufficientBasketStock) TextOverflow.Clip else TextOverflow.Ellipsis
                    )

                    // Primary confirmation button (ST-11)
                    Button(
                        onClick = onCompleteCreditSale,
                        enabled = selectedCustomer != null && !isDetailLoading && !overLimit && !isConfiguredLimitUnknownBalance && state.basket.isNotEmpty() && !state.hasRecoveryScopeMismatch && !state.hasInsufficientBasketStock && !state.hasUnresolvedSaleTax && !state.isSubmittingSale && !state.isPaymentUnverifiedHold,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selectedCustomer != null && !isDetailLoading && !overLimit && !isConfiguredLimitUnknownBalance) financial.debit else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (selectedCustomer != null && !isDetailLoading && !overLimit && !isConfiguredLimitUnknownBalance) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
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
                                selectedCustomer == null -> lang.tr(
                                    "البيع الآجل غير متاح بدون زبون",
                                    "Credit Disabled: No Customer"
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
                                    "تأكيد البيع على الحساب (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)})",
                                    "Confirm Credit Sale (${StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, lang)})"
                                )
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }


                }
            }
        }
    }

    if (isCustomerPickerOpen) {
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
                                .height(48.dp)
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
    val action = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    TextButton(
        onClick = chooseCustomer,
        enabled = !state.isSubmittingSale && !state.isActionBusy,
        modifier = action.testTag("partial_payment_customer")
    ) {
        Text(if (customer == null) lang.tr("اختر زبوناً للسداد الجزئي", "Choose customer for partial payment")
             else lang.tr("تغيير الزبون: ${customer.name(lang)}", "Change customer: ${customer.name(lang)}"))
    }
    if (customer == null) return
    FilledTonalButton(
        onClick = { reviewing = true },
        enabled = review != null,
        modifier = action.testTag("review_partial_payment")
    ) {
        Text(when {
            !customer.isDetailLoaded -> lang.tr("تحقق من بيانات الزبون", "Check customer details")
            state.isCreditSaleBlockedByUnknownBalance -> lang.tr("رصيد الزبون غير معروف", "Customer balance unknown")
            state.partialExceedsLimit -> lang.tr("المتبقي يتجاوز سقف الدين", "Remainder exceeds credit limit")
            else -> lang.tr("مراجعة السداد الجزئي", "Review partial payment")
        })
    }
    if (reviewing && review != null) {
        val paid = StitchBidiUtils.formatHumanMoney2dp(review.cash, review.currency, lang)
        val due = StitchBidiUtils.formatHumanMoney2dp(review.due, review.currency, lang)
        AlertDialog(
            onDismissRequest = { reviewing = false },
            title = { Text(lang.tr("سداد جزئي", "Partial payment")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(review.customer.name(lang))
                    Text(lang.tr("المقبوض نقداً: $paid", "Cash received: $paid"))
                    Text(lang.tr("المتبقي على حساب الزبون: $due", "Balance due on account: $due"))
                }
            },
            confirmButton = {
                Button(onClick = { reviewing = false; confirm(review) },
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

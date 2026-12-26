package com.example.ui.screens

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.toNullableString

import java.math.BigDecimal
import androidx.compose.material.icons.filled.Warning
import com.example.model.TraderScreen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.model.AppLanguage
import com.example.model.Customer
import com.example.model.CustomerTransaction
import com.example.model.InvoiceRecord
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericOutlinedTextField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.ui.navigation.canVerifyPayment
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import java.math.RoundingMode
import kotlin.math.abs
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
fun CustomersScreen(
    state: TraderUiState,
    onCustomerClick: (Customer) -> Unit,
    onOpenAddCustomerDialog: () -> Unit,
    onStartSaleForCustomer: (Customer) -> Unit,
    onQuickCollectPayment: ((Customer) -> Unit)? = null,
    onDismissFeedback: (() -> Unit)? = null,
    onRetryRefresh: (() -> Unit)? = null,
    onSearchCustomers: ((String) -> Unit)? = null,
    onVerifyPayment: (() -> Unit)? = null,
    onLoadMoreCustomers: (() -> Unit)? = null
) {
    val session = state.currentSession
    if (!session.canReadCustomers() || state.isScopeInvalidated) return
    val lang = state.language
    val collect = MerchantAction.COLLECT.allowed(session)
    fun contacts(rows: List<Customer>) = rows.map { customer ->
        DirectoryContact(
            customer, customer.id, customer.name(lang), customer.phone, customer.address(lang).takeIf { it.isNotBlank() },
            customer.code, customer.balanceExact, listOf(customer.nameAr, customer.nameEn, customer.addressAr, customer.addressEn)
        )
    }
    PartyDirectory(
        party = TradeParty.Customer, state = state, status = state.readStatusFor(TraderScreen.CUSTOMERS),
        contacts = remember(state.customers, lang) { contacts(state.customers) },
        results = remember(state.customerSearchResults, lang) { state.customerSearchResults?.let(::contacts) },
        serverQuery = state.customerSearchQuery, searching = state.isSearchingCustomers, searchFailed = state.customerSearchError != null,
        partial = state.customersHasMore, canReadBalance = true,
        feedback = listOfNotNull(
            state.customerPaymentCheck?.takeIf { session.canVerifyPayment(false) }?.text(lang),
            lang.tr(state.lastCustomerPaymentMessageAr.orEmpty(), state.lastCustomerPaymentMessageEn.orEmpty()).ifBlank { null }
        ).joinToString("\n"),
        onMore = onLoadMoreCustomers,
        onOpen = onCustomerClick, onSearch = onSearchCustomers, onRetry = onRetryRefresh, onDismiss = onDismissFeedback,
        onCreate = onOpenAddCustomerDialog.takeIf { MerchantAction.CUSTOMER.allowed(session) },
        onCollect = onQuickCollectPayment.takeIf { collect },
        onVerify = onVerifyPayment.takeIf { state.isCustomerPaymentRecovering && session.canVerifyPayment(supplier = false) }
    )
}

@Composable
fun CustomerDetailScreen(
    state: TraderUiState,
    onBack: () -> Unit,
    onOpenPaymentDialog: () -> Unit,
    onStartSaleForCustomer: (Customer) -> Unit,
    onOpenInvoice: ((InvoiceRecord) -> Unit)? = null,
    onDismissFeedback: (() -> Unit)? = null,
    onUpdateCustomer: ((customerId: String, name: String, phone: String, address: String, creditLimitIls: Double) -> Unit)? = null,
    onUpdateCustomerWithResult: ((customerId: String, name: String, phone: String, address: String, creditLimitIls: Double, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    onUpdateCustomerWithDetails: ((customerId: String, name: String, phone: String, address: String, updatePhone: Boolean, updateAddress: Boolean, updateCreditLimit: Boolean, creditLimit: BigDecimal?, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    onFormatStatementText: ((String) -> String)? = null,
    onRetryStatement: ((String) -> Unit)? = null,
    canExportStatement: () -> Boolean = { false },
    verifyStatementExport: suspend () -> Boolean = { false }
) {
    val lang = state.language
    val financial = TraderTheme.financial
    if (!state.currentSession.canReadCustomers() || state.isScopeInvalidated) return
    val customer = state.selectedCustomerForDetail ?: return
    val transactions = remember(state.customerTransactions, customer.id) {
        state.customerTransactions.filter { it.customerId == customer.id }
    }
    var isEditCustomerOpen by rememberSaveable(customer.id, state.currentSession) { mutableStateOf(false) }

    val isDemo = state.currentSession.isDemoSession
    val canEdit = MerchantAction.CUSTOMER.allowed(state.currentSession) &&
        (onUpdateCustomerWithDetails != null || onUpdateCustomerWithResult != null || onUpdateCustomer != null)
    val statementAllowed = state.currentSession.canReadCustomerStatement()
    val liveStatement = if (statementAllowed && !isDemo && !state.isLoadingCustomerStatement &&
        state.customerStatementError == null && state.selectedCustomerStatement?.customerId == customer.id) {
        state.selectedCustomerStatement
    } else null
    val canPreviewStatement = statementAllowed && (isDemo || (liveStatement != null && onFormatStatementText != null))
    // A change in customer, session or statement must require a new review.
    var isStatementPreviewOpen by remember(customer, state.currentSession, liveStatement,
        state.customerStatementRevision, state.currentScreen, canPreviewStatement, lang, state.businessInfo) {
        mutableStateOf(false)
    }
    var exportBlocked by remember(customer, state.currentSession, liveStatement, lang) { mutableStateOf(false) }
    fun exportAllowed(): Boolean {
        exportBlocked = !canExportStatement()
        return !exportBlocked
    }
    val statementError = if (statementAllowed && !isDemo) state.customerStatementError else null
    val isStatementLoading = statementAllowed && !isDemo && state.isLoadingCustomerStatement

    val currency = state.businessInfo.defaultCurrency
    val balExact = customer.balanceExact
    val isDebtor = balExact != null && balExact > BigDecimal.ZERO
    val isAdvance = balExact != null && balExact < BigDecimal.ZERO
    val limitExact = customer.creditLimitExact
    val availableCreditExact: BigDecimal? = if (limitExact != null && balExact != null) {
        limitExact.subtract(balExact.coerceAtLeast(BigDecimal.ZERO)).coerceAtLeast(BigDecimal.ZERO)
    } else {
        null
    }
    val creditUsagePercent = when {
        limitExact != null && limitExact > BigDecimal.ZERO && balExact != null ->
            balExact.coerceAtLeast(BigDecimal.ZERO)
                .divide(limitExact, 4, RoundingMode.HALF_UP)
                .toFloat()
                .coerceIn(0f, 1f)
        limitExact != null && balExact != null && balExact > BigDecimal.ZERO -> 1f
        else -> 0f
    }

    val feedbackMessage = lang.tr(
        state.lastCustomerPaymentMessageAr ?: "",
        state.lastCustomerPaymentMessageEn ?: ""
    ).takeIf { it.isNotBlank() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("customer_detail_screen")
    ) {
        // Sticky Header with Back Button & Customer Context
        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = lang.tr("رجوع", "Back"),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = customer.name(lang),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = customer.phone ?: "",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = MonoFontFamily,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (customer.address(lang).isNotBlank()) {
                            Text("•", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                text = customer.address(lang),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (feedbackMessage != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = financial.incomeContainer,
                        border = BorderStroke(1.dp, financial.income.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_payment_feedback_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = financial.income,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = feedbackMessage,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = financial.income
                                )
                            }
                            if (onDismissFeedback != null) {
                                IconButton(
                                    onClick = onDismissFeedback,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Clear,
                                        contentDescription = lang.tr("إغلاق", "Dismiss"),
                                        tint = financial.income,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1. Balance Status Card (ST-34 Outstanding Debt vs ST-36 Customer Advance vs Live Multi-Currency)
            item {
                if (isStatementLoading) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_statement_loading")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                text = lang.tr("جارٍ تحميل كشف الحساب من الخادم...", "Loading statement from server..."),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else if (!isDemo && statementError != null) {
                    val localizedStatementError = if (statementError.contains(" | ")) {
                        lang.tr(statementError.substringBefore(" | "), statementError.substringAfter(" | "))
                    } else {
                        lang.tr(
                            "تعذر تحميل كشف حساب الزبون. يرجى المحاولة مرة أخرى.",
                            "Could not load customer statement. Please try again."
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_statement_error")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = localizedStatementError,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center
                            )
                            if (onRetryStatement != null) {
                                OutlinedButton(
                                    onClick = { onRetryStatement(customer.id) },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("customer_statement_retry_button")
                                ) {
                                    Text(
                                        text = lang.tr("إعادة المحاولة", "Retry"),
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                } else if (liveStatement != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        liveStatement.currencies.forEach { (currCode, currSummary) ->
                            val isDebtorLive = currSummary.closingBalance.compareTo(BigDecimal.ZERO) > 0
                            val isAdvanceLive = currSummary.closingBalance.compareTo(BigDecimal.ZERO) < 0
                            val formattedBalance = StitchBidiUtils.formatHumanMoney2dp(currSummary.closingBalance.abs(), currCode, lang)

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("customer_currency_statement_$currCode")
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = when {
                                                isDebtorLive -> lang.tr("رصيد مستحق ($currCode)", "Outstanding Debt ($currCode)")
                                                isAdvanceLive -> lang.tr("رصيد دائن / أمانة ($currCode)", "Credit Balance ($currCode)")
                                                else -> lang.tr("رصيد الحساب ($currCode)", "Account Balance ($currCode)")
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        StitchBadge(
                                            text = when {
                                                isDebtorLive -> lang.tr("ذمة قائمة", "Debt")
                                                isAdvanceLive -> lang.tr("رصيد دائن", "Credit")
                                                else -> lang.tr("خالص", "Settled")
                                            },
                                            tone = when {
                                                isDebtorLive -> StitchBadgeTone.DANGER
                                                isAdvanceLive -> StitchBadgeTone.SUCCESS
                                                else -> StitchBadgeTone.NEUTRAL
                                            },
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                    }

                                    Text(
                                        text = formattedBalance,
                                        style = MaterialTheme.typography.displayMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = MonoFontFamily
                                        ),
                                        color = when {
                                            isDebtorLive -> financial.debit
                                            isAdvanceLive -> financial.income
                                            else -> MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.testTag("customer_detail_balance_value")
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "${lang.tr("إجمالي المدين:", "Total Debits:")} ${StitchBidiUtils.formatHumanMoney2dp(currSummary.totalDebits, currCode, lang)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "${lang.tr("إجمالي الدائن:", "Total Credits:")} ${StitchBidiUtils.formatHumanMoney2dp(currSummary.totalCredits, currCode, lang)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = financial.income
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (isAdvance) {
                    // ST-36: Customer Advance Credit (+50.00 ₪)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = lang.tr("رصيد أمانة مقدم للزبون", "Customer Advance Deposit"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                StitchBadge(
                                    text = lang.tr("رصيد مقدم", "Advance"),
                                    tone = StitchBadgeTone.SUCCESS,
                                    shape = RoundedCornerShape(8.dp)
                                )
                            }

                            // Advance Highlight Box (#EEF4FF Container)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.15f),
                                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = lang.tr("له رصيد مقدم (دائن لصالح الزبون)", "Advance Credit Balance (Customer Credit)"),
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    val advanceStr = StitchBidiUtils.formatHumanMoney2dp(balExact!!.abs(), currency, lang)
                                    Text(
                                        text = advanceStr,
                                        style = MaterialTheme.typography.displayLarge.copy(
                                            fontWeight = FontWeight.ExtraBold
                                        ),
                                        color = financial.income,
                                        modifier = Modifier.testTag("customer_detail_balance_value")
                                    )
                                    Text(
                                        text = lang.tr(
                                            "له بذمتنا $advanceStr",
                                            "Store holds $advanceStr (prepaid credit balance)"
                                        ),
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // ST-34: Outstanding Debt or Settled
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isDebtor) {
                                        lang.tr("إجمالي الرصيد المستحق (لنا بذمته)", "Total Outstanding Debt (Owed to Store)")
                                    } else {
                                        lang.tr("حالة الحساب الحالي", "Current Account Status")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                StitchBadge(
                                    text = if (balExact == null) lang.tr("غير متاح", "Unavailable") else if (isDebtor) lang.tr("ذمة قائمة", "Outstanding Debt") else lang.tr("حساب خالص", "Settled"),
                                    tone = if (balExact == null) StitchBadgeTone.NEUTRAL else if (isDebtor) StitchBadgeTone.DANGER else StitchBadgeTone.SUCCESS,
                                    shape = RoundedCornerShape(8.dp)
                                )
                            }

                            // Big Outstanding Debt Amount
                            Text(
                                text = if (balExact == null) lang.tr("غير متاح", "Unavailable") else StitchBidiUtils.formatHumanMoney2dp(balExact, currency, lang),
                                style = MaterialTheme.typography.displayLarge.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = if (balExact == null) MaterialTheme.colorScheme.onSurfaceVariant else if (isDebtor) financial.debit else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("customer_detail_balance_value")
                            )

                            // Credit Limit & Available Credit Indicator
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${lang.tr("سقف الائتمان:", "Credit Limit:")} ${if (limitExact != null) StitchBidiUtils.formatHumanMoney2dp(limitExact, currency, lang) else lang.tr("غير محدد", "Not set")}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "${lang.tr("المتبقي المسموح:", "Available:")} ${
                                            when {
                                                limitExact == null -> lang.tr("غير محدد", "Not set")
                                                availableCreditExact == null -> lang.tr("غير متاح", "Unavailable")
                                                else -> StitchBidiUtils.formatHumanMoney2dp(availableCreditExact, currency, lang)
                                            }
                                        }",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (availableCreditExact != null) financial.income else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                // Tactile Progress Bar (plain Box track avoids Surface propagateMinConstraints forcing 100% fill width)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                        .testTag("customer_detail_credit_usage_track")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(creditUsagePercent)
                                            .fillMaxHeight()
                                            .testTag("customer_detail_credit_usage_fill")
                                            .background(
                                                if (creditUsagePercent > 0.85f) financial.debit
                                                else MaterialTheme.colorScheme.primary
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. Primary Fast Actions Grid (>= 48dp Touch Targets)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (MerchantAction.COLLECT.allowed(state.currentSession)) {
                        Button(
                            onClick = onOpenPaymentDialog,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("collect_payment_button")
                        ) {
                            Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isDebtor) lang.tr("قبض دفعة", "Collect Payment")
                                else lang.tr("تسجيل دفعة أمانة", "Record Deposit"),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }

                    if (MerchantAction.SALE.allowed(state.currentSession)) OutlinedButton(
                        onClick = { onStartSaleForCustomer(customer) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("customer_new_sale_button")
                    ) {
                        Icon(Icons.Default.PointOfSale, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isAdvance) lang.tr("بيع خصماً من الرصيد", "Credit Sale")
                            else lang.tr("بيع آجل جديد", "New Credit Sale"),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }

            // 3. Secondary Utility Actions (Edit & Share Statement)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (canEdit) {
                        OutlinedButton(
                            onClick = { isEditCustomerOpen = true },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("edit_customer_button")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = lang.tr("تعديل البيانات والسقف", "Edit Info & Limit"),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                    if (statementAllowed) OutlinedButton(
                        onClick = { isStatementPreviewOpen = exportAllowed() },
                        enabled = canPreviewStatement,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("share_customer_statement_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isDemo) lang.tr("معاينة الكشف", "Preview statement")
                                else lang.tr("مشاركة الكشف", "Share statement"),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }
                }
            }

            if (statementAllowed && exportBlocked && statementError == null) {
                item {
                    Text(
                        text = lang.documentReviewRequired(),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }

            // The remainder of the list is ledger history. Directory access ends at the overview.
            if (!statementAllowed || (!isDemo && liveStatement == null && !isStatementLoading && statementError == null)) {
                return@LazyColumn
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = lang.tr("سجل الفواتير والحركات", "Transaction History"),
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val entryCount = if (!isDemo && liveStatement != null) {
                            liveStatement.currencies.values.sumOf { it.entries.size }
                        } else if (isDemo) {
                            transactions.size
                        } else {
                            0
                        }
                        StitchBadge(
                            text = "${WesternFormatters.formatInt(entryCount)} ${lang.tr("حركة", "entries")}",
                            tone = StitchBadgeTone.NEUTRAL,
                            shape = RoundedCornerShape(6.dp)
                        )
                    }
                }
            }

            if (!isDemo && isStatementLoading) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            } else if (!isDemo && statementError != null) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = lang.tr(
                                    "تعذر تحميل سجل الحركات من الخادم",
                                    "Could not load transaction history"
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            if (onRetryStatement != null) {
                                TextButton(
                                    onClick = { onRetryStatement(customer.id) },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("customer_statement_history_retry_button")
                                ) {
                                    Text(
                                        text = lang.tr("إعادة المحاولة", "Retry"),
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (!isDemo && liveStatement != null) {
                val liveEntries = liveStatement.currencies.flatMap { (code, statement) -> statement.entries.map { code to it } }
                if (liveEntries.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = lang.tr(
                                    "لا توجد حركات مسجلة لهذا الزبون في كشف الحساب.",
                                    "No transactions recorded for this customer in statement."
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                } else {
                    items(liveEntries) { (entryCurrency, entry) ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${entry.type} • ${entry.date}",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (!entry.number.isNullOrBlank()) {
                                        Text(
                                            text = "${lang.tr("مستند:", "Doc:")} ${entry.number}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    if (entry.debit.compareTo(BigDecimal.ZERO) > 0) {
                                        Text(
                                            text = "+${StitchBidiUtils.formatHumanMoney2dp(entry.debit, entryCurrency, lang)}",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = financial.debit
                                        )
                                    }
                                    if (entry.credit.compareTo(BigDecimal.ZERO) > 0) {
                                        Text(
                                            text = "-${StitchBidiUtils.formatHumanMoney2dp(entry.credit, entryCurrency, lang)}",
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = MonoFontFamily
                                            ),
                                            color = financial.income
                                        )
                                    }
                                    Text(
                                        text = "${lang.tr("الرصيد:", "Bal:")} ${StitchBidiUtils.formatHumanMoney2dp(entry.balance, entryCurrency, lang)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (transactions.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lang.tr(
                                "لا توجد حركات سابقة مسجلة لهذا الزبون بعد.",
                                "No transactions recorded for this customer yet."
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(transactions, key = { it.id }) { tx ->
                    val linkedInvoice = remember(tx.invoiceNumber, state.invoices) {
                        tx.invoiceNumber?.let { num -> state.invoices.firstOrNull { it.invoiceNumber == num } }
                    }
                    CustomerStatementRow(
                        tx = tx,
                        lang = lang,
                        onOpenInvoice = if (linkedInvoice != null && onOpenInvoice != null) {
                            { onOpenInvoice(linkedInvoice) }
                        } else null
                    )
                }
            }
        }
    }

    if (isEditCustomerOpen && canEdit) {
        EditCustomerDialog(
            customer = customer,
            currency = currency,
            lang = lang,
            onDismiss = { isEditCustomerOpen = false },
            onConfirmUpdate = { name, phone, address, upPhone, upAddr, upLimit, limitExact, limitIls ->
                if (onUpdateCustomerWithDetails != null) {
                    onUpdateCustomerWithDetails(customer.id, name, phone, address, upPhone, upAddr, upLimit, limitExact) { success ->
                        if (success) isEditCustomerOpen = false
                    }
                } else if (onUpdateCustomerWithResult != null) {
                    onUpdateCustomerWithResult(customer.id, name, phone, address, limitIls) { success ->
                        if (success) isEditCustomerOpen = false
                    }
                } else {
                    onUpdateCustomer?.invoke(customer.id, name, phone, address, limitIls)
                    isEditCustomerOpen = false
                }
            }
        )
    }

    if (isStatementPreviewOpen && canPreviewStatement) {
        val statementText = remember(customer, state.currentSession, liveStatement, state.customerStatementRevision, lang, state.businessInfo) {
            val text = onFormatStatementText?.invoke(customer.id).orEmpty()
            if (isDemo) {
                val sample = text.ifBlank {
                    val balance = balExact?.let { StitchBidiUtils.formatHumanMoney2dp(it, currency, lang) } ?: "—"
                    "${customer.name(lang)} — $balance"
                }
                lang.tr("كشف تجريبي", "Demo statement") + "\n" + sample
            } else text
        }
        CustomerStatementShareDialog(
            statementText = statementText,
            lang = lang,
            isDemo = isDemo,
            canExport = ::exportAllowed,
            verify = {
                verifyStatementExport().also { verified -> if (!verified) exportBlocked = true }
            },
            onDismiss = { isStatementPreviewOpen = false }
        )
    }
}

@Composable
private fun EditCustomerDialog(
    customer: Customer,
    currency: String = "ILS",
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onConfirmUpdate: (
        name: String,
        phone: String,
        address: String,
        updatePhone: Boolean,
        updateAddress: Boolean,
        updateCreditLimit: Boolean,
        creditLimit: BigDecimal?,
        creditLimitIls: Double
    ) -> Unit
) {
    var nameText by rememberSaveable(customer.id) { mutableStateOf(customer.nameAr) }
    var phoneText by rememberSaveable(customer.id) { mutableStateOf(customer.phone ?: "") }
    var addressText by rememberSaveable(customer.id) { mutableStateOf(customer.addressAr ?: "") }
    var limitText by rememberSaveable(customer.id) {
        mutableStateOf(customer.creditLimitExact?.toPlainString() ?: "")
    }

    var nameModified by rememberSaveable(customer.id) { mutableStateOf(false) }
    var phoneModified by rememberSaveable(customer.id) { mutableStateOf(false) }
    var addressModified by rememberSaveable(customer.id) { mutableStateOf(false) }
    var limitModified by rememberSaveable(customer.id) { mutableStateOf(false) }

    LaunchedEffect(customer) {
        if (!nameModified) nameText = customer.nameAr
        if (!phoneModified) phoneText = customer.phone ?: ""
        if (!addressModified) addressText = customer.addressAr ?: ""
        if (!limitModified) limitText = customer.creditLimitExact?.toPlainString() ?: ""
    }

    val parsedLimitExact = WesternFormatters.enteredDecimal(limitText)
    val isLimitValid = limitText.isBlank() || (parsedLimitExact != null && parsedLimitExact.scale() <= 6)
    val limitErrorMsg = if (!isLimitValid) {
        lang.tr("يرجى إدخال مبلغ صحيح (بحد أقصى 6 خانات عشرية)", "Enter a valid amount (up to 6 decimal places)")
    } else null

    val parsedLimitDouble = parsedLimitExact?.toDouble() ?: if (limitText.isBlank()) 0.0 else customer.creditLimitIls
    val canSave = nameText.trim().length >= 2 && isLimitValid

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = lang.tr("تعديل بيانات الزبون وسقف الائتمان", "Edit Customer & Credit Limit"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {

                OutlinedTextField(
                    value = nameText,
                    onValueChange = {
                        nameText = it
                        nameModified = true
                    },
                    label = { Text(lang.tr("اسم الزبون أو المنشأة *", "Customer Name *")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_customer_name_input")
                )
                OutlinedTextField(
                    value = phoneText,
                    onValueChange = {
                        phoneText = WesternFormatters.sanitizeWesternDigits(it)
                        phoneModified = true
                    },
                    label = { Text(lang.tr("رقم الجوال", "Phone Number")) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = MonoFontFamily,
                        textDirection = TextDirection.Ltr
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_customer_phone_input")
                )
                OutlinedTextField(
                    value = addressText,
                    onValueChange = {
                        addressText = it
                        addressModified = true
                    },
                    label = { Text(lang.tr("العنوان / المنطقة", "Neighborhood / Address")) },
                    placeholder = {
                        if (customer.addressAr == null) {
                            Text(lang.tr("غير محمل — اتركه فارغاً لعدم التعديل", "Unloaded — leave blank to keep unchanged"))
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_customer_address_input")
                )
                SelectAllNumericOutlinedTextField(
                    value = limitText,
                    onValueChange = {
                        limitText = WesternFormatters.decimalEdit(it)
                            .filter { ch -> ch.isDigit() || ch == '.' }
                        limitModified = true
                    },
                    label = {
                        val currencyTag = WesternFormatters.formatReceiptCurrencyTag(currency, lang)
                        Text(lang.tr("سقف الدين المسموح ($currencyTag)", "Credit Limit ($currencyTag)"))
                    },
                    placeholder = {
                        if (customer.creditLimitExact == null) {
                            Text(lang.tr("غير محدد — اتركه فارغاً للإبقاء عليه", "Not set — leave blank to keep unchanged"))
                        }
                    },
                    isError = !isLimitValid,
                    supportingText = limitErrorMsg?.let { msg -> { Text(msg, color = MaterialTheme.colorScheme.error) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_customer_limit_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (canSave) {
                        onConfirmUpdate(
                            nameText.trim(),
                            phoneText.trim(),
                            addressText.trim(),
                            phoneModified,
                            addressModified,
                            limitModified,
                            parsedLimitExact,
                            parsedLimitDouble
                        )
                    }
                },
                enabled = canSave,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_edit_customer_button")
            ) {
                Text(
                    text = lang.tr("حفظ التعديلات", "Save Changes"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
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
private fun CustomerStatementShareDialog(
    statementText: String,
    lang: AppLanguage,
    isDemo: Boolean,
    canExport: () -> Boolean,
    verify: suspend () -> Boolean,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    var feedback by remember { mutableStateOf<String?>(null) }
    val title = if (isDemo) lang.tr("كشف تجريبي", "Demo statement")
        else lang.tr("مشاركة كشف الحساب", "Share statement")
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var checking by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    val available = statementText.isNotBlank() && !checking && !dismissed

    fun dismiss() {
        dismissed = true
        onDismiss()
    }

    fun export(action: () -> String?) {
        if (checking || dismissed || statementText.isBlank()) return
        if (!canExport()) return dismiss()
        checking = true
        feedback = if (isDemo) null else lang.tr("جارٍ التحقق من الكشف…", "Checking statement…")
        scope.launch {
            try {
                val verified = isDemo || verify()
                ensureActive()
                if (dismissed) return@launch
                if (!verified || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !canExport()) {
                    dismiss()
                    return@launch
                }
                feedback = action()
            } finally {
                checking = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = ::dismiss,
        shape = RoundedCornerShape(12.dp),
        title = { Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                feedback?.let {
                    Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Text(
                    text = statementText.ifBlank { lang.tr("حدّث الكشف وحاول مجدداً", "Refresh the statement and try again.") },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.verticalScroll(rememberScrollState()).testTag("customer_statement_preview_text")
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = available,
                onClick = {
                    export {
                        try {
                            clipboard.setText(AnnotatedString(statementText))
                            lang.tr("تم نسخ الكشف", "Statement copied")
                        } catch (_: RuntimeException) {
                            lang.tr("تعذّر نسخ الكشف", "Couldn’t copy the statement")
                        }
                    }
                },
                modifier = Modifier.heightIn(min = 48.dp).testTag("copy_customer_statement_button")
            ) { Text(lang.tr("نسخ", "Copy")) }
            if (!isDemo) {
                Button(
                    enabled = available,
                    onClick = {
                        export {
                            if (context.openTextChooser(title, statementText)) null
                            else lang.tr("تعذّرت المشاركة. حاول مجدداً أو اختر «نسخ».", "Couldn’t open sharing options. Try again or choose Copy.")
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("share_reviewed_statement_button")
                ) { Text(lang.tr("مشاركة", "Share")) }
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(lang.tr("إغلاق", "Close"))
            }
        }
    )
}

@Composable
private fun CustomerStatementRow(
    tx: CustomerTransaction,
    lang: AppLanguage,
    onOpenInvoice: (() -> Unit)?
) {
    val financial = TraderTheme.financial
    val isCreditPurchase = tx.debitExact > BigDecimal.ZERO && tx.creditExact <= BigDecimal.ZERO
    val isPaidInvoice = tx.debitExact > BigDecimal.ZERO && tx.creditExact >= tx.debitExact
    val isPaymentCollection = tx.creditExact > BigDecimal.ZERO && tx.debitExact <= BigDecimal.ZERO

    val runningBal = tx.runningBalanceExact
    val runningBalLabel = when {
        runningBal == null -> lang.tr("الرصيد بعدها: غير متاح", "Balance after: Unavailable")
        runningBal > BigDecimal.ZERO -> lang.tr(
            "الرصيد بعدها: عليه ${StitchBidiUtils.formatHumanMoney2dp(runningBal, tx.currency, lang)}",
            "Balance after: Owes ${StitchBidiUtils.formatHumanMoney2dp(runningBal, tx.currency, lang)}"
        )
        runningBal < BigDecimal.ZERO -> lang.tr(
            "الرصيد بعدها: له ${StitchBidiUtils.formatHumanMoney2dp(runningBal.abs(), tx.currency, lang)}",
            "Balance after: In credit ${StitchBidiUtils.formatHumanMoney2dp(runningBal.abs(), tx.currency, lang)}"
        )
        else -> lang.tr(
            "الرصيد بعدها: خالص (${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, tx.currency, lang)})",
            "Balance after: Settled (${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, tx.currency, lang)})"
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("customer_tx_${tx.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = tx.type(lang),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = tx.date,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (tx.note.isNotBlank()) {
                        Text(
                            text = tx.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    when {
                        isCreditPurchase -> {
                            Text(
                                text = "+ ${StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, tx.currency, lang)}",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = financial.debit
                            )
                            Text(
                                text = lang.tr("دين مضاف", "Added to Debt"),
                                style = MaterialTheme.typography.labelSmall,
                                color = financial.debit
                            )
                        }
                        isPaymentCollection -> {
                            Text(
                                text = "- ${StitchBidiUtils.formatHumanMoney2dp(tx.creditExact, tx.currency, lang)}",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = financial.income
                            )
                            Text(
                                text = lang.tr("دفعة مقبوضة", "Payment Received"),
                                style = MaterialTheme.typography.labelSmall,
                                color = financial.income
                            )
                        }
                        isPaidInvoice -> {
                            Text(
                                text = StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, tx.currency, lang),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = lang.tr("مسددة نقداً", "Paid Cash"),
                                style = MaterialTheme.typography.labelSmall,
                                color = financial.income
                            )
                        }
                        else -> {
                            if (tx.debitExact > BigDecimal.ZERO) {
                                Text(
                                    text = "+ ${StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, tx.currency, lang)}",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = financial.debit
                                )
                            }
                            if (tx.creditExact > BigDecimal.ZERO) {
                                Text(
                                    text = "- ${StitchBidiUtils.formatHumanMoney2dp(tx.creditExact, tx.currency, lang)}",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = financial.income
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = runningBalLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (onOpenInvoice != null && tx.invoiceNumber != null) {
                    TextButton(
                        onClick = onOpenInvoice,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = StitchBidiUtils.formatInvoiceCode(tx.invoiceNumber, lang.tr("فاتورة", "Invoice")),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Minimal Add Customer Modal Sheet / Dialog (ST-39 Stitch Specification).
 * Fields: Name (required), Phone (required, 05X format), Address (optional).
 */
@Composable
fun AddCustomerDialog(
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onConfirm: (name: String, phone: String, address: String) -> Unit,
    onConfirmWithResult: ((name: String, phone: String, address: String, onComplete: (Boolean) -> Unit) -> Unit)? = null,
    initialDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    isRecovering: Boolean = false
) {
    var newCustName by rememberSaveable {
        mutableStateOf(initialDraft?.properties?.get("name_ar").toNullableString() ?: "")
    }
    var newCustPhone by rememberSaveable {
        mutableStateOf(initialDraft?.properties?.get("phone").toNullableString() ?: "")
    }
    var newCustAddr by rememberSaveable {
        mutableStateOf(initialDraft?.properties?.get("address_ar").toNullableString() ?: "")
    }
    var isSubmitting by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        shape = RoundedCornerShape(12.dp),
        title = {
            Text(
                text = lang.tr("إضافة زبون جديد", "New Customer"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isRecovering) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = lang.tr("جاري استعادة العملية السابقة والتحقق من حالتها...", "Recovering in-flight operation from local store..."),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = newCustName,
                    onValueChange = { newCustName = it },
                    enabled = !isSubmitting && !isRecovering,
                    label = { Text(lang.tr("اسم الزبون أو المنشأة *", "Customer Name *")) },
                    placeholder = { Text(lang.tr("مثال: خليل شاهين", "e.g. Khalil Shaheen")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_customer_name_input")
                )
                OutlinedTextField(
                    value = newCustPhone,
                    onValueChange = { newCustPhone = WesternFormatters.sanitizeWesternDigits(it) },
                    enabled = !isSubmitting && !isRecovering,
                    label = { Text(lang.tr("رقم الجوال (05X...) *", "Phone Number (05X...) *")) },
                    placeholder = { Text("059X-XXXXXX") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = MonoFontFamily,
                        textDirection = TextDirection.Ltr
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_customer_phone_input")
                )
                OutlinedTextField(
                    value = newCustAddr,
                    onValueChange = { newCustAddr = it },
                    enabled = !isSubmitting && !isRecovering,
                    label = { Text(lang.tr("العنوان أو الحي (اختياري)", "Address / Area (Optional)")) },
                    placeholder = { Text(lang.tr("نابلس — رفيديا", "Nablus - Rafidia")) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_customer_address_input")
                )
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting && (isRecovering || newCustName.isNotBlank()),
                onClick = {
                    if (!isSubmitting && (isRecovering || newCustName.isNotBlank())) {
                        val trimmedName = newCustName.trim()
                        val trimmedPhone = newCustPhone.trim()
                        val trimmedAddr = newCustAddr.trim()
                        if (onConfirmWithResult != null) {
                            isSubmitting = true
                            onConfirmWithResult(trimmedName, trimmedPhone, trimmedAddr) { success ->
                                isSubmitting = false
                                if (success) {
                                    onDismiss()
                                }
                            }
                        } else {
                            onConfirm(trimmedName, trimmedPhone, trimmedAddr)
                        }
                    }
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_add_customer_button")
            ) {
                Text(
                    text = lang.tr("حفظ الزبون", "Save Customer"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = { if (!isSubmitting) onDismiss() },
                enabled = !isSubmitting,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

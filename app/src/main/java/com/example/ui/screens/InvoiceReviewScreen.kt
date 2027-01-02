package com.example.ui.screens

import com.example.ui.components.DocumentPreviewText
import com.example.ui.components.TraderDialog
import com.example.ui.components.TraderFilter
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.StitchTonalButton
import com.example.ui.components.TraderField
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Discount
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.example.data.PartySearch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.Customer
import com.example.model.DiscountPreset
import com.example.model.Product
import com.example.model.SaleDraft
import com.example.model.WesternFormatters
import com.example.ui.components.SelectAllNumericField
import com.example.ui.components.StitchBadge
import com.example.ui.components.StitchBadgeTone
import com.example.ui.components.StitchBidiUtils
import com.example.ui.components.StitchCard
import com.example.ui.components.basketSummary
import com.example.ui.components.stockDeductionSummary
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import com.example.data.mobile.readclient.BootstrapTax
import com.example.viewmodel.formatQuantityWithUnit
import com.example.viewmodel.isPackagedUnit
import com.example.viewmodel.isValidPositiveQuantityScaleAndMagnitude
import com.example.viewmodel.maxUnitQuantityForBaseStock
import com.example.viewmodel.normalizedConversionToBase
import java.math.BigDecimal

internal fun SaleDraft.displayTotal(currency: String, lang: AppLanguage): String {
    netTotalExact?.let { return StitchBidiUtils.formatHumanMoney2dp(it, currency, lang) }
    // Legacy values may already be rounded. Never derive a discount or a precise zero from them.
    val saved = netTotalIls.takeIf { it.isFinite() }?.let { BigDecimal.valueOf(it) }
    val display = StitchBidiUtils.formatHumanMoney2dp(saved, currency, lang)
    return if (saved?.signum() == 0) lang.tr("المحفوظ بعد التقريب $display", "Saved rounded total $display")
        else display
}

// Display copies only. Resume, recovery and deletion still address the original draft by ID.
private fun TraderUiState.draftsForReview(): List<SaleDraft> {
    if (savedDrafts.none { it.customerId != null }) return savedDrafts
    val allowed = currentSession.canReadCustomers() && !isScopeInvalidated
    if (allowed && currentSession.isDemoSession) return savedDrafts
    val directory = if (allowed) customers.associateBy { it.id } else emptyMap()
    return savedDrafts.map { draft ->
        val id = draft.customerId ?: return@map draft
        val customer = directory[id]
        when {
            customer == null -> draft.copy(
                titleAr = "مسودة بيع — الزبون غير متاح",
                titleEn = "Sale draft — Customer unavailable"
            )
            // A custom title is saved verbatim in both languages. Never reuse a generated name.
            draft.titleAr == draft.titleEn -> draft
            else -> draft.copy(titleAr = "مسودة: ${customer.nameAr}", titleEn = "Draft: ${customer.nameEn}")
        }
    }
}

/**
 * Rebuilt Native Invoice Review Screen for Small Trader (التاجر الصغير).
 *
 * Implements Google Stitch Canonical Direction (ST-09 / DESIGN_LOCK.md):
 * 1. Line Items Prioritized First: Immediate view and tactile editing of products,
 *    quantities, unit prices, and line totals in a cohesive StitchCard container.
 * 2. Progressive Disclosure for Customer: Compact Walk-in vs. Linked Customer selector
 *    reveals accounting consequences, credit limit checks, and notes on demand.
 * 3. Transparent Financial Summary & Discounts: Clear breakdown of subtotal, discount presets,
 *    and bold net total due with zero VAT/tax distortion.
 * 4. Safe Non-Posting Quotations & Drafts: Enables held sales and quotation previews with
 *    clipboard copy feedback that strictly avoid posting financial transactions.
 * 5. Shell-Safe Dock: Docked checkout bar with net total due and primary 'متابعة للدفع' action,
 *    relying on Shell-managed window insets without duplicate navigation bar padding.
 */
@Composable
fun InvoiceReviewScreen(
    state: TraderUiState,
    onAddMoreItems: () -> Unit,
    onIncrementProduct: (Product) -> Unit,
    onDecrementProduct: (String) -> Unit,
    onRemoveProduct: (String) -> Unit,
    onSelectDiscountPreset: (DiscountPreset) -> Unit,
    onUpdateCustomDiscount: (String) -> Unit,
    onUpdateCustomerNote: (String) -> Unit,
    onAssignCustomer: (Customer?) -> Unit,
    onProceedToCashPayment: () -> Unit,
    onSaveDraft: (() -> Unit)? = null,
    onResumeDraft: ((String) -> Unit)? = null,
    onDeleteDraft: ((String) -> Unit)? = null,
    onFormatQuotation: (() -> String)? = null,
    onSearchCustomers: ((String) -> Unit)? = null,
    onSelectLineTax: ((String, String?) -> Unit)? = null,
    onIncrementLine: ((String) -> Unit)? = null,
    onDecrementLine: ((String) -> Unit)? = null,
    onRemoveLine: ((String) -> Unit)? = null,
    onSelectBasketLineTax: ((String, String?) -> Unit)? = null,
    onCancelDraftRecovery: (() -> Unit)? = null,
    onUpdateLineQuantity: ((String, BigDecimal) -> Unit)? = null,
    onLoadMoreCustomers: (() -> Unit)? = null,
    verifyQuotationExport: suspend (TraderUiState) -> Boolean = { false }
) {
    val lang = state.language
    var isCustomerPickerOpen by rememberSaveable { mutableStateOf(false) }
    // Retire the reviewed state even if denial and reauthorization arrive in the same frame.
    val party = state.selectedCustomer
    var quotation by remember(
        state.currentSession, state.isScopeInvalidated, state.selectedCustomerId,
        party?.name(lang), state.customerDirectoryRevision,
        state.offlineRefreshRevision, state.checkingOfflineTender
    ) {
        mutableStateOf<Pair<TraderUiState, String>?>(null)
    }
    var pendingReplaceDraftId by rememberSaveable { mutableStateOf<String?>(null) }
    val reviewDrafts = remember(state.savedDrafts, state.customers, state.currentSession, state.isScopeInvalidated) {
        state.draftsForReview()
    }
    val activePendingDraft = pendingReplaceDraftId?.let { id -> reviewDrafts.firstOrNull { it.id == id } }
    if (pendingReplaceDraftId != null && (
            activePendingDraft == null ||
                state.basket.isEmpty() ||
                state.isResumingDraft ||
                activePendingDraft.id == state.activeRecoveryDraftId
            )
    ) {
        pendingReplaceDraftId = null
    }
    var editingQuantityLineId by rememberSaveable { mutableStateOf<String?>(null) }
    val activeEditingLine = editingQuantityLineId?.let { id -> state.basket.firstOrNull { it.lineId == id } }
    if (editingQuantityLineId != null && (activeEditingLine == null || state.isResumingDraft || onUpdateLineQuantity == null)) {
        editingQuantityLineId = null
    }
    var editingQuantityText by rememberSaveable(editingQuantityLineId) {
        mutableStateOf(activeEditingLine?.let { WesternFormatters.formatQuantity(it.quantity) }.orEmpty())
    }
    var editingQuantityError by rememberSaveable(editingQuantityLineId) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("invoice_review_screen")
    ) {
        if (state.basket.isEmpty()) {
            EmptyReviewBasketState(
                lang = lang,
                currency = state.businessInfo.defaultCurrency,
                savedDrafts = reviewDrafts,
                isResumingDraft = state.isResumingDraft,
                resumingDraftId = state.resumingDraftId,
                activeRecoveryDraftId = state.activeRecoveryDraftId,
                onReturnToCatalog = onAddMoreItems,
                onResumeDraft = onResumeDraft,
                onDeleteDraft = onDeleteDraft,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
            ) {
                // 1. Customer Account Selector Card (ST-09 Section 2)
                item(key = "customer_impact_card") {
                    if (state.needsCustomerDecision) {
                        UnavailableSaleCustomer(
                            lang = lang,
                            onClear = { onAssignCustomer(null) },
                            onChoose = if (state.currentSession.canReadCustomers()) ({ isCustomerPickerOpen = true }) else null
                        )
                    } else CustomerAndAccountImpactCard(
                        demo = state.currentSession.isDemoSession,
                        selectedCustomer = state.selectedCustomer,
                        projectedBalanceIfCreditExact = state.projectedCustomerBalanceIfCreditExact,
                        wouldCreditExceedLimit = state.wouldCreditExceedCustomerLimit,
                        customerNote = state.customerNote,
                        currency = state.businessInfo.defaultCurrency,
                        lang = lang,
                        onOpenCustomerPicker = { isCustomerPickerOpen = true },
                        onClearCustomer = { onAssignCustomer(null) },
                        onUpdateCustomerNote = onUpdateCustomerNote
                    )
                }

                item(key = "spacer_after_customer") { Spacer(modifier = Modifier.height(12.dp)) }

                // 2. Editable Invoice Line Items Ledger (ST-09 Section 3)
                val selectItemTax: ((BasketItem, String?) -> Unit)? =
                    if (onSelectBasketLineTax != null || onSelectLineTax != null) {
                        { line, taxId ->
                            if (onSelectBasketLineTax != null) {
                                onSelectBasketLineTax(line.lineId, taxId)
                            } else {
                                onSelectLineTax?.invoke(line.product.id, taxId)
                            }
                        }
                    } else {
                        null
                    }
                editableInvoiceLinesItems(
                    state = state,
                    currency = state.businessInfo.defaultCurrency,
                    taxes = state.saleTaxOptions,
                    lang = lang,
                    onAddMoreItems = onAddMoreItems,
                    onIncrementItem = { line -> onIncrementLine?.invoke(line.lineId) ?: onIncrementProduct(line.product) },
                    onDecrementItem = { line -> onDecrementLine?.invoke(line.lineId) ?: onDecrementProduct(line.product.id) },
                    onRemoveItem = { line -> onRemoveLine?.invoke(line.lineId) ?: onRemoveProduct(line.product.id) },
                    onSelectItemTax = selectItemTax,
                    onOpenQuantityEditor = if (onUpdateLineQuantity != null) {
                        { line ->
                            editingQuantityLineId = line.lineId
                            editingQuantityText = WesternFormatters.formatQuantity(line.quantity)
                            editingQuantityError = null
                        }
                    } else null,
                    onUpdateLineQuantity = onUpdateLineQuantity
                )

                // 3. Permitted Discount & Rounding Section (ST-09 Section 4)
                // In demo mode, show interactive discount/rounding presets and custom input.
                // In authenticated production V2, hide unsupported controls; if a restored draft contains a nonzero discount,
                // display an actionable bilingual recovery card with draft intact.
                if (state.currentSession.isDemoSession && state.currentSession.canApplyDiscounts()) {
                    item(key = "spacer_before_discount") { Spacer(modifier = Modifier.height(12.dp)) }
                    item(key = "discount_and_rounding_card") {
                        DiscountAndRoundingCard(
                            state = state,
                            lang = lang,
                            onSelectDiscountPreset = onSelectDiscountPreset,
                            onUpdateCustomDiscount = onUpdateCustomDiscount
                        )
                    }
                } else if (state.hasUnsupportedProductionDiscount) {
                    item(key = "spacer_before_discount") { Spacer(modifier = Modifier.height(12.dp)) }
                    item(key = "restored_unsupported_discount_card") {
                        RestoredUnsupportedDiscountCard(
                            state = state,
                            lang = lang,
                            onClearDiscount = {
                                onUpdateCustomDiscount("")
                                onSelectDiscountPreset(DiscountPreset.NONE)
                            }
                        )
                    }
                }

                item(key = "spacer_before_drafts") { Spacer(modifier = Modifier.height(12.dp)) }

                // 4. Drafts & Quotation Action Bar + Collapsed Saved Drafts Group (ST-09 Section 5)
                item(key = "drafts_and_quotation_bar") {
                    DraftsAndQuotationBar(
                        savedDrafts = reviewDrafts,
                        isResumingDraft = state.isResumingDraft,
                        resumingDraftId = state.resumingDraftId,
                        activeRecoveryDraftId = state.activeRecoveryDraftId,
                        lang = lang,
                        currency = state.businessInfo.defaultCurrency,
                        onSaveDraft = onSaveDraft,
                        canOpenQuotation = !state.needsCustomerDecision,
                        onOpenQuotation = { quotation = state to onFormatQuotation?.invoke().orEmpty() },
                        onResumeDraft = onResumeDraft?.let { _ ->
                            { draftId ->
                                if (!state.isResumingDraft && draftId != state.activeRecoveryDraftId) {
                                    pendingReplaceDraftId = draftId
                                }
                            }
                        },
                        onDeleteDraft = onDeleteDraft
                    )
                }
            }

            // 5. Sticky Bottom Action Dock (ST-09 Section 6)
            ReviewCheckoutDock(
                state = state,
                lang = lang,
                onProceedToCashPayment = onProceedToCashPayment,
                onCancelDraftRecovery = onCancelDraftRecovery
            )
        }
    }

    if (activeEditingLine != null && onUpdateLineQuantity != null) {
        val availability = state.scopedAvailabilityFor(activeEditingLine.product)
        EditLineQuantityDialog(
            activeEditingLine = activeEditingLine,
            isStockTracked = availability.isStockTracked,
            remainingBaseForLine = state.remainingBaseForLine(activeEditingLine, availability.availableQuantityExact),
            editingQuantityText = editingQuantityText,
            editingQuantityError = editingQuantityError,
            lang = lang,
            onTextChange = { raw ->
                editingQuantityText = WesternFormatters.sanitizeWesternDigits(raw)
                editingQuantityError = null
            },
            onError = { editingQuantityError = it },
            onConfirm = { qty ->
                onUpdateLineQuantity(activeEditingLine.lineId, qty)
                editingQuantityLineId = null
            },
            onDismiss = { editingQuantityLineId = null }
        )
    }

    if (activePendingDraft != null && onResumeDraft != null) {
        TraderDialog(
            onDismissRequest = { pendingReplaceDraftId = null },
            modifier = Modifier.testTag("confirm_replace_basket_dialog"),
            title = {
                Text(
                    text = lang.tr("استبدال السلة الحالية؟", "Replace current basket?"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Text(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    text = lang.tr(
                        "سيتم استبدال أصناف السلة الحالية بمسودة «${activePendingDraft.titleAr}».",
                        "Your current basket items will be replaced with \"${activePendingDraft.titleEn}\"."
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                StitchPrimaryButton(
                    onClick = {
                        val targetId = activePendingDraft.id
                        pendingReplaceDraftId = null
                        onResumeDraft(targetId)
                    },
                    enabled = !state.isResumingDraft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("confirm_replace_basket_button")
                ) {
                    Text(lang.tr("استبدال وفتح", "Replace & Open"))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingReplaceDraftId = null },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("cancel_replace_basket_button")
                ) {
                    Text(lang.tr("إلغاء", "Cancel"))
                }
            }
        )
    }

    // Modal Customer Picker Sheet
    if (isCustomerPickerOpen) {
        CustomerPickerModalSheet(
            customers = state.customers,
            selectedCustomerId = if (state.needsCustomerDecision) state.selectedCustomerId else party?.id,
            basketNetTotalIls = state.basketNetTotalIls,
            lang = lang,
            onDismiss = { isCustomerPickerOpen = false },
            onSelectCustomer = { cust ->
                onAssignCustomer(cust)
                isCustomerPickerOpen = false
            },
            state = state,
            onSearchCustomers = onSearchCustomers,
            onLoadMoreCustomers = onLoadMoreCustomers
        )
    }

    // Non-Posting Quotation Preview Dialog
    quotation?.let { (reviewed, text) ->
        QuotationPreviewDialog(
            state = reviewed,
            quotationText = text,
            lang = reviewed.language,
            verify = { verifyQuotationExport(reviewed) },
            onDismiss = { quotation = null }
        )
    }
}

/**
 * Empty Review Basket State: Friendly recovery prompting merchant to return to catalog.
 */
@Composable
private fun EmptyReviewBasketState(
    lang: AppLanguage,
    currency: String = "ILS",
    savedDrafts: List<SaleDraft>,
    isResumingDraft: Boolean = false,
    resumingDraftId: String? = null,
    activeRecoveryDraftId: String? = null,
    onReturnToCatalog: () -> Unit,
    onResumeDraft: ((String) -> Unit)? = null,
    onDeleteDraft: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.ShoppingBag,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            Text(
                text = lang.tr("لم يتبقَّ أي صنف في الفاتورة", "No items left in the invoice"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = lang.tr(
                    "أضف أصنافاً من القائمة لمتابعة مراجعة الفاتورة والدفع.",
                    "Add items from the catalog to review and complete the sale."
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onReturnToCatalog,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("invoice_add_more_items_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = lang.tr("العودة لاختيار الأصناف", "Return to Products"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }

            if (savedDrafts.isNotEmpty() && onResumeDraft != null) {
                Spacer(modifier = Modifier.height(10.dp))
                SavedSaleDraftsCard(
                    savedDrafts = savedDrafts,
                    isResumingDraft = isResumingDraft,
                    resumingDraftId = resumingDraftId,
                    activeRecoveryDraftId = activeRecoveryDraftId,
                    lang = lang,
                    currency = currency,
                    onResumeDraft = onResumeDraft,
                    onDeleteDraft = onDeleteDraft
                )
            }
        }
    }
}

/**
 * Customer Selection & Account Consequence Card (ST-09 Section 2):
 * - Displays walk-in default or linked customer details with balance & limit warning.
 * - Minimum 48dp touch targets and progressive disclosure for customer notes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomerAndAccountImpactCard(
    demo: Boolean,
    selectedCustomer: Customer?,
    projectedBalanceIfCreditExact: BigDecimal? = null,
    wouldCreditExceedLimit: Boolean,
    customerNote: String,
    currency: String = "ILS",
    lang: AppLanguage,
    onOpenCustomerPicker: () -> Unit,
    onClearCustomer: () -> Unit,
    onUpdateCustomerNote: (String) -> Unit
) {
    val financial = TraderTheme.financial
    var isExpanded by rememberSaveable(selectedCustomer?.id) {
        mutableStateOf(selectedCustomer != null || customerNote.isNotEmpty())
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (selectedCustomer != null) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (selectedCustomer != null) {
                    Modifier.testTag("selected_customer_card")
                } else Modifier
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Let the controls move below the customer instead of squeezing names on narrow phones.
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isExpanded = !isExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (selectedCustomer != null) Icons.Default.Person else Icons.Default.PersonOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (selectedCustomer == null) {
                                    lang.tr("زبون نقدي (افتراضي)", "Cash Customer (Default)")
                                } else {
                                    selectedCustomer.name(lang)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (selectedCustomer == null) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(financial.income)
                                )
                            }
                        }

                        Text(
                            text = if (selectedCustomer == null) {
                                lang.tr("بيع نقدي مباشر", "Direct cash sale")
                            } else {
                                val balanceText = StitchBidiUtils.formatHumanMoney2dp(selectedCustomer.balanceExact, currency, lang)
                                val reference = partyReference(selectedCustomer.id, selectedCustomer.code, selectedCustomer.phone, demo)
                                "$balanceText • $reference"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (selectedCustomer != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.CenterVertically),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StitchTonalButton(
                        onClick = onOpenCustomerPicker,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("select_customer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.SwitchAccount,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (selectedCustomer == null) {
                                lang.tr("ربط زبون", "Select")
                            } else {
                                lang.tr("تغيير", "Change")
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                    }

                    IconButton(
                        onClick = { isExpanded = !isExpanded },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("toggle_customer_section_button")
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (isExpanded) lang.tr("طي", "Collapse") else lang.tr("توسيع", "Expand"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (selectedCustomer != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = lang.tr("الرصيد الحالي:", "Current balance:"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val custBalExact = selectedCustomer.balanceExact
                                    val isBalKnown = custBalExact != null
                                    Text(
                                        text = StitchBidiUtils.formatHumanMoney2dp(custBalExact, currency, lang),
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = if (!isBalKnown) MaterialTheme.colorScheme.onSurfaceVariant else if (custBalExact!! > BigDecimal.ZERO) financial.debit else financial.income
                                    )
                                }

                                if (projectedBalanceIfCreditExact != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = lang.tr("الرصيد التقديري في حال البيع الآجل:", "Projected if sold on credit:"),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = StitchBidiUtils.formatHumanMoney2dp(projectedBalanceIfCreditExact, currency, lang),
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                            color = if (wouldCreditExceedLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }

                                if (wouldCreditExceedLimit) {
                                    StitchBadge(
                                        text = lang.tr(
                                            "عند البيع على الحساب سيتجاوز الدين مبلغ التنبيه (${StitchBidiUtils.formatHumanMoney2dp(selectedCustomer.creditLimitExact, currency, lang)})",
                                            "Full credit would exceed the debt alert (${StitchBidiUtils.formatHumanMoney2dp(selectedCustomer.creditLimitExact, currency, lang)})"
                                        ),
                                        tone = StitchBadgeTone.DANGER
                                    )
                                }

                                TextButton(
                                    onClick = onClearCustomer,
                                    modifier = Modifier
                                        .align(Alignment.End)
                                        .heightIn(min = 40.dp)
                                        .testTag("clear_selected_customer_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = lang.tr("إلغاء ربط الزبون (العودة للزبون العام)", "Unlink customer"),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }

                    // Optional customer/sale note input (10dp radius per DESIGN_LOCK)
                    TraderField(
                        value = customerNote,
                        onValueChange = onUpdateCustomerNote,
                        label = { Text(lang.tr("ملاحظة", "Note")) },
                        placeholder = {
                            Text(
                                text = lang.tr(
                                    "اكتب ملاحظة مختصرة للزبون أو للأرشيف...",
                                    "Brief note for customer or invoice archive..."
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        singleLine = false,
                        maxLines = 3,

                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("customer_note_input")
                    )
                }
            }
        }
    }
}

/**
 * Itemized Basket List & Editable Line Items (ST-09 Section 3):
 * - Emits header and each basket line as LazyColumn items inside a unified rounded card frame.
 * - Line item displays product name, unit price, quantity, and line total.
 * - Tactile 48dp stepper buttons and remove action.
 */
private fun LazyListScope.editableInvoiceLinesItems(
    state: TraderUiState,
    currency: String,
    taxes: List<BootstrapTax>,
    lang: AppLanguage,
    onAddMoreItems: () -> Unit,
    onIncrementItem: (BasketItem) -> Unit,
    onDecrementItem: (BasketItem) -> Unit,
    onRemoveItem: (BasketItem) -> Unit,
    onSelectItemTax: ((BasketItem, String?) -> Unit)?,
    onOpenQuantityEditor: ((BasketItem) -> Unit)?,
    onUpdateLineQuantity: ((String, BigDecimal) -> Unit)?
) {
    val basket = state.basket
    val summary = basket.basketSummary(lang)
    val subtotal = state.basketSubtotalExact.takeUnless { state.hasUnresolvedSaleTax }
    val isInteractionLocked = state.isResumingDraft
    val insufficientStockProductIds = state.insufficientStockProductIds
    val resolvedDemand = state.basketBaseDemandByProduct
    val resolvedCounts = state.basketLineCountByProduct

    item(key = "basket_lines_header") {
        val outlineColor = MaterialTheme.colorScheme.outlineVariant
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                .background(MaterialTheme.colorScheme.surface)
                .drawBehind {
                    val strokePx = 1.dp.toPx()
                    val half = strokePx / 2f
                    val r = 12.dp.toPx()
                    val w = size.width
                    val h = size.height
                    val path = Path().apply {
                        moveTo(half, h)
                        lineTo(half, r)
                        quadraticTo(half, half, r, half)
                        lineTo(w - r, half)
                        quadraticTo(w - half, half, w - half, r)
                        lineTo(w - half, h)
                    }
                    drawPath(path, color = outlineColor, style = Stroke(width = strokePx))
                }
        ) {
            // Header Row: Summary & Add More Items CTA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = lang.tr("الأصناف في السلة", "Basket Items"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = lang.tr(
                            "$summary • المجموع\n${StitchBidiUtils.formatHumanMoney2dp(subtotal, currency, lang)}",
                            "$summary • Total\n${StitchBidiUtils.formatHumanMoney2dp(subtotal, currency, lang)}"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                StitchTonalButton(
                    onClick = onAddMoreItems,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("invoice_add_more_items_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = lang.tr("تعديل السلة", "Add Items"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            HorizontalDivider(color = outlineColor)
        }
    }

    itemsIndexed(basket, key = { _, item -> item.lineId }) { index, item ->
        val financial = TraderTheme.financial
        val outlineColor = MaterialTheme.colorScheme.outlineVariant
        val isLast = index == basket.lastIndex
        val rowShape = if (isLast) {
            RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
        } else {
            RectangleShape
        }

        val product = item.product
        val itemConv = product.normalizedConversionToBase()
        val isPackagedUnit = product.isPackagedUnit()
        val baseDemandForProduct = resolvedDemand[product.id] ?: BigDecimal.ZERO
        val availability = state.scopedAvailabilityFor(product)
        val isOverStock = product.id in insufficientStockProductIds
        val remainingBaseAfterSale = availability.availableQuantityExact - baseDemandForProduct
        val cannotIncrementByOne = availability.isStockTracked && remainingBaseAfterSale < itemConv
        val isMaxStock = availability.isStockTracked && (
            remainingBaseAfterSale <= BigDecimal.ZERO ||
                (isPackagedUnit && remainingBaseAfterSale < itemConv)
            )
        val stockRemainingAfterSale = remainingBaseAfterSale.coerceAtLeast(BigDecimal.ZERO)
        val isUniqueProductLine = (resolvedCounts[product.id] ?: 0) == 1
        val otherBaseDemand = state.otherBaseDemandForLine(item)
        val remainingBaseForLine = state.remainingBaseForLine(item, availability.availableQuantityExact)
        val maxQtyForLine = maxUnitQuantityForBaseStock(remainingBaseForLine, itemConv)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .background(MaterialTheme.colorScheme.surface)
                .drawBehind {
                    val strokePx = 1.dp.toPx()
                    val half = strokePx / 2f
                    val w = size.width
                    val h = size.height
                    if (isLast) {
                        val r = 12.dp.toPx()
                        val path = Path().apply {
                            moveTo(half, 0f)
                            lineTo(half, h - r)
                            quadraticTo(half, h - half, r, h - half)
                            lineTo(w - r, h - half)
                            quadraticTo(w - half, h - half, w - half, h - r)
                            lineTo(w - half, 0f)
                        }
                        drawPath(path, color = outlineColor, style = Stroke(width = strokePx))
                    } else {
                        drawLine(
                            color = outlineColor,
                            start = androidx.compose.ui.geometry.Offset(half, 0f),
                            end = androidx.compose.ui.geometry.Offset(half, h),
                            strokeWidth = strokePx
                        )
                        drawLine(
                            color = outlineColor,
                            start = androidx.compose.ui.geometry.Offset(w - half, 0f),
                            end = androidx.compose.ui.geometry.Offset(w - half, h),
                            strokeWidth = strokePx
                        )
                    }
                }
        ) {
            if (index > 0) {
                HorizontalDivider(
                    color = outlineColor.copy(alpha = 0.5f),
                    modifier = Modifier.padding(horizontal = 14.dp)
                )
            }

            val rowContent: @Composable () -> Unit = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("invoice_line_${item.lineId}"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (product.saleCurrencyMinorUnits != null && onSelectItemTax != null) {
                                var showTaxes by remember(item.lineId) { mutableStateOf(false) }
                                val noTax = lang.tr("بدون ضريبة", "No tax")
                                val selectedTax = taxes.firstOrNull { it.id.value == item.taxRateId }
                                Box {
                                    StitchTonalButton(
                                        onClick = { showTaxes = true },
                                        enabled = !isInteractionLocked,
                                        modifier = Modifier.heightIn(min = 44.dp).testTag("sale_tax_${item.lineId}")
                                    ) {
                                        Text(selectedTax?.name ?: if (item.hasResolvedTax) noTax else lang.tr("اختر الضريبة", "Select tax"))
                                    }
                                    DropdownMenu(expanded = showTaxes, onDismissRequest = { showTaxes = false }) {
                                        DropdownMenuItem(text = { Text(noTax) }, onClick = {
                                            onSelectItemTax(item, null)
                                            showTaxes = false
                                        })
                                        taxes.forEach { tax ->
                                            val calculation = if (tax.calculation == "inclusive") {
                                                lang.tr("شاملة", "inclusive")
                                            } else lang.tr("إضافية", "exclusive")
                                            DropdownMenuItem(
                                                text = { Text("${tax.name} · ${tax.rate.value.stripTrailingZeros().toPlainString()}% · $calculation") },
                                                onClick = {
                                                    onSelectItemTax(item, tax.id.value)
                                                    showTaxes = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // Top Row: Index + Title | Line Total
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "${WesternFormatters.formatInt(index + 1)}.",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 1.dp)
                                    )
                                    Text(
                                        text = product.name(lang),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }

                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(
                                        item.lineTotalExact.takeIf { item.hasResolvedTax || product.saleCurrencyMinorUnits == null },
                                        currency,
                                        lang
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }

                            // Bottom Row: Unit Price & Stock Note | Stepper Controls
                            val unitPriceExact = if (product.priceExact != null) item.unitPriceExact else null
                            val unitPriceDisplay = StitchBidiUtils.formatHumanMoney2dp(unitPriceExact, currency, lang)
                            val quantity = formatQuantityWithUnit(item.quantity, product, lang)
                            val qtyAndPriceText = lang.tr(
                                "الكمية: $quantity • سعر الوحدة: $unitPriceDisplay",
                                "Qty: $quantity • Unit price: $unitPriceDisplay"
                            )
                            val availInLineUnit = if (availability.isStockTracked) {
                                maxUnitQuantityForBaseStock(availability.availableQuantityExact, itemConv)
                            } else {
                                BigDecimal.ZERO
                            }
                            val availWithUnit = formatQuantityWithUnit(availInLineUnit, product, lang)
                            val remainingWithUnit = formatQuantityWithUnit(
                                if (availability.isStockTracked) {
                                    maxUnitQuantityForBaseStock(stockRemainingAfterSale, itemConv)
                                } else {
                                    BigDecimal.ZERO
                                },
                                product,
                                lang
                            )
                            val maxLineWithUnit = formatQuantityWithUnit(maxQtyForLine, product, lang)
                            val stockStatusMessage = if (availability.isStockTracked) {
                                when {
                                    isOverStock && availability.availableQuantityExact <= BigDecimal.ZERO -> lang.tr(
                                        "غير متوفر بالمخزون ($availWithUnit) — احذف الصنف للمتابعة",
                                        "Out of stock ($availWithUnit) — remove item to proceed"
                                    )
                                    isOverStock && availInLineUnit <= BigDecimal.ZERO -> lang.tr(
                                        "المتاح أقل من عبوة واحدة ($availWithUnit) — احذف الصنف أو استخدم وحدة أصغر",
                                        "Less than 1 package available ($availWithUnit) — remove item or use smaller unit"
                                    )
                                    isOverStock && otherBaseDemand > BigDecimal.ZERO && maxQtyForLine <= BigDecimal.ZERO -> lang.tr(
                                        "لا يتبقى متاح لهذا السطر ($availWithUnit) — أنقص الأسطر الأخرى أو احذف",
                                        "No remaining stock for this line ($availWithUnit) — reduce other lines or remove"
                                    )
                                    isOverStock && otherBaseDemand > BigDecimal.ZERO && maxQtyForLine < availInLineUnit -> lang.tr(
                                        "يتجاوز المتاح ($availWithUnit؛ المتبقي لهذا السطر $maxLineWithUnit) — أنقص الكمية أو احذف",
                                        "Exceeds available ($availWithUnit; max for line $maxLineWithUnit) — reduce or remove"
                                    )
                                    isOverStock -> lang.tr(
                                        "يتجاوز المخزون المتاح ($availWithUnit) — أنقص الكمية أو احذف الصنف",
                                        "Exceeds available stock ($availWithUnit) — reduce qty or remove"
                                    )
                                    isMaxStock && otherBaseDemand > BigDecimal.ZERO -> lang.tr(
                                        "الحد الأقصى لهذا السطر ($maxLineWithUnit)",
                                        "Maximum for this line ($maxLineWithUnit)"
                                    )
                                    isMaxStock -> lang.tr(
                                        "الحد الأقصى بالمخزون ($availWithUnit)",
                                        "Max available stock ($availWithUnit)"
                                    )
                                    else -> lang.tr(
                                        "يتبقى بالمخزون بعد البيع: $remainingWithUnit",
                                        "Remaining after sale: $remainingWithUnit"
                                    )
                                }
                            } else {
                                null
                            }
                            val canReduceToAvailable = availability.isStockTracked &&
                                isOverStock &&
                                maxQtyForLine > BigDecimal.ZERO &&
                                !isInteractionLocked &&
                                onUpdateLineQuantity != null

                            val stockStatusText: @Composable (Modifier) -> Unit = { statusModifier ->
                                if (stockStatusMessage != null) {
                                    Text(
                                        text = stockStatusMessage,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            isOverStock -> MaterialTheme.colorScheme.error
                                            isMaxStock -> financial.warning
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = if (isOverStock) {
                                            statusModifier.testTag("line_stock_shortage_${item.lineId}")
                                        } else {
                                            statusModifier
                                        }
                                    )
                                }
                            }

                            val reduceActionButton: @Composable (Boolean) -> Unit = { fullWidth ->
                                if (canReduceToAvailable) {
                                    val reduceLabel = lang.tr(
                                        "ضبط للمتاح ($maxLineWithUnit)",
                                        "Reduce to available ($maxLineWithUnit)"
                                    )
                                    if (fullWidth) {
                                        StitchTonalButton(
                                            onClick = { onUpdateLineQuantity?.invoke(item.lineId, maxQtyForLine) },
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 44.dp)
                                                .testTag("reduce_to_available_${item.lineId}")
                                        ) {
                                            Text(
                                                text = reduceLabel,
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    } else {
                                        TextButton(
                                            onClick = { onUpdateLineQuantity?.invoke(item.lineId, maxQtyForLine) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            modifier = Modifier
                                                .heightIn(min = 44.dp)
                                                .testTag("reduce_to_available_${item.lineId}")
                                        ) {
                                            Text(
                                                text = reduceLabel,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                                            )
                                        }
                                    }
                                }
                            }

                            val stepperControls: @Composable () -> Unit = {
                                // Stepper Action Group (Min 48dp touch hit targets)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = { onRemoveItem(item) },
                                        enabled = !isInteractionLocked,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("remove_line_${item.lineId}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = lang.tr("حذف الصنف", "Remove item"),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            IconButton(
                                                onClick = { onDecrementItem(item) },
                                                enabled = !isInteractionLocked,
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("dec_line_${item.lineId}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Remove,
                                                    contentDescription = lang.tr("إنقاص", "Decrease"),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }

                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 44.dp, minHeight = 48.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable(enabled = !isInteractionLocked && onOpenQuantityEditor != null) {
                                                        onOpenQuantityEditor?.invoke(item)
                                                    }
                                                    .padding(horizontal = 6.dp)
                                                    .testTag("qty_line_${item.lineId}")
                                            ) {
                                                Text(
                                                    text = WesternFormatters.formatQuantity(item.quantity),
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }

                                            IconButton(
                                                onClick = { onIncrementItem(item) },
                                                enabled = !isOverStock && !cannotIncrementByOne && !isInteractionLocked,
                                                modifier = Modifier
                                                    .size(48.dp)
                                                    .testTag("inc_line_${item.lineId}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Add,
                                                    contentDescription = lang.tr("زيادة", "Increase"),
                                                    tint = if (isOverStock || cannotIncrementByOne || isInteractionLocked) {
                                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                                                    } else {
                                                        MaterialTheme.colorScheme.primary
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                                val fontScale = LocalDensity.current.fontScale
                                val isNarrowRow = maxWidth < 360.dp || fontScale > 1.15f
                                val stackQtyAboveStepper = maxWidth < 290.dp || fontScale > 1.15f

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isNarrowRow && availability.isStockTracked && isOverStock) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            stockStatusText(Modifier.fillMaxWidth())
                                            reduceActionButton(true)
                                        }
                                    }
                                    if (stackQtyAboveStepper) {
                                        Text(
                                            text = qtyAndPriceText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        if (availability.isStockTracked && !isOverStock) {
                                            stockStatusText(Modifier.fillMaxWidth())
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            stepperControls()
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = qtyAndPriceText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (!isNarrowRow && availability.isStockTracked) {
                                                    stockStatusText(Modifier)
                                                    reduceActionButton(false)
                                                }
                                            }
                                            stepperControls()
                                        }
                                        if (isNarrowRow && availability.isStockTracked && !isOverStock) {
                                            stockStatusText(Modifier.fillMaxWidth())
                                        }
                                    }
                                }
                            }
                        }
                    }

            if (isUniqueProductLine) {
                Box(modifier = Modifier.testTag("invoice_line_${product.id}")) {
                    rowContent()
                }
            } else {
                rowContent()
            }
        }
    }
}

@Composable
private fun EditLineQuantityDialog(
    activeEditingLine: BasketItem,
    isStockTracked: Boolean,
    remainingBaseForLine: BigDecimal,
    editingQuantityText: String,
    editingQuantityError: String?,
    lang: AppLanguage,
    onTextChange: (String) -> Unit,
    onError: (String) -> Unit,
    onConfirm: (BigDecimal) -> Unit,
    onDismiss: () -> Unit
) {
    val editProduct = activeEditingLine.product
    val editConv = editProduct.normalizedConversionToBase()
    val editIsPackaged = editProduct.isPackagedUnit()
    val editMaxQty = maxUnitQuantityForBaseStock(remainingBaseForLine, editConv)
    val editMaxText = formatQuantityWithUnit(editMaxQty, editProduct, lang)
    val editUnitLabel = editProduct.unit(lang).trim()

    TraderDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("edit_line_quantity_dialog"),
        title = {
            Text(
                text = editProduct.name(lang),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            val form = rememberScrollState()
            var focused by remember { mutableStateOf(false) }
            var fieldHeight by remember { mutableIntStateOf(0) }
            // The field includes a label above the number. After the keyboard resizes the
            // dialog, reveal the editable row, leaving the rest of the form scrollable.
            LaunchedEffect(focused, form.viewportSize, fieldHeight, editingQuantityError) {
                if (focused && form.viewportSize > 0 && editingQuantityError == null) {
                    form.scrollTo((fieldHeight - form.viewportSize).coerceAtLeast(0))
                }
            }
            Column(Modifier.verticalScroll(form), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectAllNumericField(
                    value = editingQuantityText,
                    onValueChange = onTextChange,
                    label = {
                        Text(
                            if (editUnitLabel.isNotEmpty()) {
                                lang.tr("الكمية ($editUnitLabel)", "Quantity ($editUnitLabel)")
                            } else {
                                lang.tr("الكمية", "Quantity")
                            }
                        )
                    },
                    isError = editingQuantityError != null,
                    errorDescription = editingQuantityError,
                    supportingText = editingQuantityError?.let { message ->
                        { Text(message, Modifier.testTag("edit_line_quantity_error").semantics(mergeDescendants = true) {}) }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (editIsPackaged) KeyboardType.Number else KeyboardType.Decimal
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .onSizeChanged { fieldHeight = it.height }
                        .testTag("edit_line_quantity_input")
                )
                if (isStockTracked) {
                    Text(
                        text = lang.tr(
                            "المتاح لهذا السطر: $editMaxText",
                            "Available for line: $editMaxText"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

            }
        },
        confirmButton = {
            StitchPrimaryButton(
                onClick = {
                    val sanitized = WesternFormatters.sanitizeWesternDigits(editingQuantityText).trim()
                    val validChars = sanitized.isNotEmpty() &&
                        sanitized.all { it in '0'..'9' || it == '.' } &&
                        sanitized.count { it == '.' } <= 1
                    val parsed = if (validChars) {
                        sanitized.toBigDecimalOrNull()?.stripTrailingZeros()
                    } else {
                        null
                    }
                    when {
                        parsed == null || !isValidPositiveQuantityScaleAndMagnitude(parsed) -> {
                            onError(
                                lang.tr(
                                    "أدخل كمية صالحة أكبر من صفر (حتى 6 منازل عشرية)",
                                    "Enter a valid quantity > 0 (up to 6 decimal places)"
                                )
                            )
                        }
                        editIsPackaged && parsed.scale() > 0 -> {
                            onError(
                                lang.tr(
                                    "الكميات الكسرية غير مسموحة لهذه العبوة — أدخل عدداً صحيحاً",
                                    "Fractional quantities are not allowed for this package — enter a whole number"
                                )
                            )
                        }
                        isStockTracked && parsed > activeEditingLine.quantity && parsed.multiply(editConv) > remainingBaseForLine -> {
                            onError(
                                lang.tr(
                                    "الكمية تتجاوز المتاح ($editMaxText)",
                                    "Quantity exceeds available ($editMaxText)"
                                )
                            )
                        }
                        else -> onConfirm(parsed)
                    }
                },
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("confirm_line_quantity_button")
            ) {
                Text(lang.tr("تطبيق", "Apply"))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cancel_line_quantity_button")
            ) {
                Text(lang.tr("إلغاء", "Cancel"))
            }
        }
    )
}

/**
 * RestoredUnsupportedDiscountCard:
 * Actionable recovery banner displayed in authenticated production V2 when a restored draft
 * contains an unsupported nonzero discount. Informs merchant and offers explicit removal while
 * preserving draft items, customer, and notes intact. Adheres to Stitch / BoardUI design.
 */
@Composable
private fun RestoredUnsupportedDiscountCard(
    state: TraderUiState,
    lang: AppLanguage,
    onClearDiscount: () -> Unit
) {
    val financial = TraderTheme.financial
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = financial.warningContainer,
        border = BorderStroke(1.dp, financial.warning),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("unsupported_discount_recovery_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = financial.warning,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = lang.tr(
                        "خصم غير مدعوم في هذا الإصدار",
                        "Unsupported Discount in Current Version"
                    ),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = financial.warning
                )
            }

            val discountFormatted = StitchBidiUtils.formatHumanMoney2dp(
                state.calculatedDiscountExact, state.businessInfo.defaultCurrency, lang
            )
            Text(
                text = lang.tr(
                    "أزل الخصم ($discountFormatted) للمتابعة. ستبقى الأصناف والكميات والزبون.",
                    "Remove the discount ($discountFormatted) to continue. Items, quantities, and the customer stay in the draft."
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Button(
                onClick = onClearDiscount,
                colors = ButtonDefaults.buttonColors(
                    containerColor = financial.warning,
                    contentColor = MaterialTheme.colorScheme.surface
                ),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .testTag("remove_unsupported_discount_button")
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = lang.tr("إزالة الخصم والمتابعة للدفع", "Remove Discount & Proceed"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

/**
 * Financial Summary & Discount Card (ST-09 Section 4):
 * - Subtotal, expandable discount presets, and prominent grand net total due.
 * - Zero VAT or unauthorized tax additions per financial integrity mandates.
 */
private fun formatDiscountDisplay(state: TraderUiState, lang: AppLanguage): String =
    if (state.hasUnresolvedSaleTax) {
        lang.tr("غير متاح", "Unavailable")
    } else {
        "- ${StitchBidiUtils.formatHumanMoney2dp(state.calculatedDiscountExact, state.businessInfo.defaultCurrency, lang)}"
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscountAndRoundingCard(
    state: TraderUiState,
    lang: AppLanguage,
    onSelectDiscountPreset: (DiscountPreset) -> Unit,
    onUpdateCustomDiscount: (String) -> Unit
) {
    val financial = TraderTheme.financial
    val currency = state.businessInfo.defaultCurrency
    val unresolvedTax = state.hasUnresolvedSaleTax
    val currencyTag = WesternFormatters.formatReceiptCurrencyTag(currency, lang)
    val hasDiscount = state.hasDiscount
    var isExpanded by rememberSaveable(hasDiscount) { mutableStateOf(hasDiscount) }
    val isCustomCapped = state.discountPreset == DiscountPreset.CUSTOM_ILS &&
        state.calculatedDiscountExact >= state.basketSubtotalExact &&
        state.basketSubtotalExact > BigDecimal.ZERO

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Subtotal Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = lang.tr("المجموع الفرعي", "Subtotal"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = StitchBidiUtils.formatHumanMoney2dp(
                        state.basketSubtotalExact.takeUnless { unresolvedTax },
                        currency,
                        lang
                    ),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            // Discount Row with Edit / Toggle Trigger
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isExpanded = !isExpanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Discount,
                        contentDescription = null,
                        tint = if (hasDiscount) financial.income else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = lang.tr("خصم إضافي", "Additional Discount"),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (hasDiscount) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = financial.incomeContainer
                        ) {
                            Text(
                                text = formatDiscountDisplay(state, lang),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = financial.income,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    } else {
                        Text(
                            text = lang.tr("بدون خصم", "None"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { isExpanded = !isExpanded },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("toggle_discount_section_button")
                    ) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (isExpanded) lang.tr("طي", "Collapse") else lang.tr("توسيع", "Expand"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DiscountPreset.entries.forEach { preset ->
                            val selected = state.discountPreset == preset
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                TraderFilter(
                                    selected = selected,
                                    onClick = { onSelectDiscountPreset(preset) },
                                    label = {
                                        val presetLabel = if (preset == DiscountPreset.CUSTOM_ILS) {
                                            lang.tr("خصم ثابت $currencyTag", "Fixed $currencyTag")
                                        } else {
                                            lang.tr(preset.labelAr, preset.labelEn)
                                        }
                                        Text(
                                            text = presetLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium
                                        )
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 40.dp)
                                        .testTag("discount_chip_${preset.name}")
                                )
                            }
                        }
                    }

                    AnimatedVisibility(visible = state.discountPreset == DiscountPreset.CUSTOM_ILS) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            SelectAllNumericField(
                                value = state.customDiscountText,
                                onValueChange = onUpdateCustomDiscount,
                                label = {
                                    Text(lang.tr("قيمة الخصم ($currencyTag)", "Discount Amount ($currencyTag)"))
                                },
                                placeholder = { Text("5.00") },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_discount_input")
                            )
                            if (isCustomCapped) {
                                val cappedSubtotalText = StitchBidiUtils.formatHumanMoney2dp(
                                    state.basketSubtotalExact.takeUnless { unresolvedTax },
                                    currency,
                                    lang
                                )
                                Text(
                                    text = lang.tr(
                                        "تم تقييد الخصم بحد أقصى يساوي المجموع الفرعي ($cappedSubtotalText)",
                                        "Discount capped at subtotal ($cappedSubtotalText)"
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = financial.warning
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Grand Net Total Due Row (Large display typography)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = lang.tr("الإجمالي المطلوب", "Net Total Due"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = lang.tr("صافي الفاتورة للدفع", "Final payable amount"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = StitchBidiUtils.formatHumanMoney2dp(
                        state.basketNetTotalExact.takeUnless { unresolvedTax },
                        currency,
                        lang
                    ),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("invoice_net_total_text")
                )
            }
        }
    }
}

/**
 * Drafts & Quotation Bar + Collapsed Saved Drafts (ST-09 Section 5):
 * - Non-posting quotation generation and draft parking.
 */
@Composable
private fun DraftsAndQuotationBar(
    savedDrafts: List<SaleDraft>,
    isResumingDraft: Boolean = false,
    resumingDraftId: String? = null,
    activeRecoveryDraftId: String? = null,
    lang: AppLanguage,
    currency: String = "ILS",
    onSaveDraft: (() -> Unit)?,
    canOpenQuotation: Boolean,
    onOpenQuotation: () -> Unit,
    onResumeDraft: ((String) -> Unit)?,
    onDeleteDraft: ((String) -> Unit)?
) {
    var isDraftsExpanded by rememberSaveable { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onSaveDraft != null) {
                StitchTonalButton(
                    onClick = onSaveDraft,
                    enabled = !isResumingDraft,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("save_draft_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.BookmarkBorder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (activeRecoveryDraftId != null) {
                            lang.tr("حفظ التعديلات", "Save Changes")
                        } else {
                            lang.tr("حفظ كمسودة", "Save Draft")
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }
            StitchTonalButton(
                onClick = onOpenQuotation,
                enabled = canOpenQuotation,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("open_quotation_preview_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = lang.tr("عرض سعر", "Price Quotation"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }

        if (savedDrafts.isNotEmpty() && onResumeDraft != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isDraftsExpanded = !isDraftsExpanded }
                    .testTag("toggle_saved_drafts_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.BookmarkBorder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = lang.tr(
                                "المسودات المعلقة (${WesternFormatters.formatInt(savedDrafts.size)})",
                                "Held Drafts (${WesternFormatters.formatInt(savedDrafts.size)})"
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Icon(
                        imageVector = if (isDraftsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(
                visible = isDraftsExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                SavedSaleDraftsCard(
                    savedDrafts = savedDrafts,
                    isResumingDraft = isResumingDraft,
                    resumingDraftId = resumingDraftId,
                    activeRecoveryDraftId = activeRecoveryDraftId,
                    lang = lang,
                    currency = currency,
                    onResumeDraft = onResumeDraft,
                    onDeleteDraft = onDeleteDraft
                )
            }
        }
    }
}

/**
 * Saved Sale Drafts Card: Lists held transactions with resume and delete triggers.
 */
@Composable
private fun SavedSaleDraftsCard(
    savedDrafts: List<SaleDraft>,
    isResumingDraft: Boolean = false,
    resumingDraftId: String? = null,
    activeRecoveryDraftId: String? = null,
    lang: AppLanguage,
    currency: String = "ILS",
    onResumeDraft: (String) -> Unit,
    onDeleteDraft: ((String) -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("saved_sale_drafts_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = lang.tr(
                    "مسودات بيع معلقة (${WesternFormatters.formatInt(savedDrafts.size)}) — لا تخصم من المخزون حتى اعتمادها",
                    "Held Sale Drafts (${WesternFormatters.formatInt(savedDrafts.size)}) — Not posted to stock/cash yet"
                ),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface
            )
            savedDrafts.forEach { draft ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = draft.title(lang),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val draftTotalDisplay = draft.displayTotal(currency, lang)
                            val editingSuffix = if (draft.id == activeRecoveryDraftId) {
                                lang.tr(" • قيد التعديل", " • Editing")
                            } else {
                                ""
                            }
                            Text(
                                text = "${draft.items.basketSummary(lang)} • $draftTotalDisplay • \u2066${draft.timestamp}\u2069$editingSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (draft.id == activeRecoveryDraftId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val isThisDraftResuming = isResumingDraft && resumingDraftId == draft.id
                            val isCurrentRecoveryDraft = draft.id == activeRecoveryDraftId
                            StitchTonalButton(
                                onClick = { onResumeDraft(draft.id) },
                                enabled = !isResumingDraft && !isCurrentRecoveryDraft,
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("resume_draft_${draft.id}")
                            ) {
                                if (isThisDraftResuming) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .testTag("resuming_draft_spinner_${draft.id}"),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text(
                                    text = if (isThisDraftResuming) {
                                        lang.tr("جاري التحقق...", "Verifying...")
                                    } else {
                                        lang.tr("استئناف", "Resume")
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                                )
                            }
                            if (onDeleteDraft != null) {
                                IconButton(
                                    onClick = { onDeleteDraft(draft.id) },
                                    enabled = !isResumingDraft,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("delete_draft_${draft.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = lang.tr("حذف المسودة", "Delete draft"),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(19.dp)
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

/**
 * Non-Posting Quotation Preview Dialog:
 * Shows a plain-text quotation document with copy action and clear non-posting guarantee.
 */
@Composable
private fun QuotationPreviewDialog(
    state: TraderUiState,
    quotationText: String,
    lang: AppLanguage,
    verify: suspend () -> Boolean,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var checking by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    var focusLost by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf<Boolean?>(null) }

    fun dismiss() {
        dismissed = true
        onDismiss()
    }

    fun copyReviewed() {
        if (checking || dismissed) return
        checking = true
        focusLost = false
        copied = null
        scope.launch {
            try {
                val allowed = lifecycle.verifyForHandoff(verify)
                if (dismissed) return@launch
                copied = if (allowed && !focusLost && quotationText.isNotBlank()) {
                    clipboard.setText(AnnotatedString(quotationText))
                    true
                } else false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                copied = false
            } finally {
                checking = false
            }
        }
    }

    val displayDoc = quotationText.ifBlank {
        buildString {
            appendLine(lang.tr("عرض سعر مرجعي (غير مرحّل)", "Price Quotation (Non-Posting)"))
            appendLine(
                "${lang.tr("الصافي التقديري:", "Estimated Net Total:")} ${
                    StitchBidiUtils.formatHumanMoney2dp(
                        state.basketNetTotalExact.takeUnless { state.hasUnresolvedSaleTax },
                        state.businessInfo.defaultCurrency,
                        lang
                    )
                }"
            )
        }
    }

    TraderDialog(
        onDismissRequest = ::dismiss,
        title = {
            Text(
                text = lang.tr("معاينة عرض سعر للزبون", "Customer Price Quotation Preview"),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (checking || copied != null) {
                    Text(
                        text = when {
                            checking -> lang.tr("جارٍ التحقق من عرض السعر…", "Checking quotation…")
                            copied == true -> lang.tr("تم نسخ نص عرض السعر للحافظة", "Quotation copied to clipboard")
                            else -> lang.tr(
                                "تعذّر النسخ. تحقق من الاتصال والصلاحيات، ثم افتح عرض السعر وراجعه من جديد.",
                                "Couldn’t copy. Check your connection and access, then reopen and review the quotation."
                            )
                        },
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (copied == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = TraderTheme.financial.warningContainer.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, TraderTheme.financial.warning.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = TraderTheme.financial.warning,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = lang.tr(
                                "وثيقة تسعير فقط: لا تخصم من المخزون ولا تسجل نقداً أو ذمة على الزبون حتى يتم اعتماد الفاتورة.",
                                "Non-posting quotation: Does not deduct inventory or record cash/debt until confirmed as a sale."
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    DocumentPreviewText(
                        document = displayDoc,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = MonoFontFamily),
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)
                            .testTag("quotation_preview_text")
                    )
                }
            }
        },
        confirmButton = {
            // Observe the dialog window itself. Opening it takes focus away from the activity.
            val view = LocalView.current
            DisposableEffect(view) {
                val observer = view.viewTreeObserver
                val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
                    if (checking && !focused) focusLost = true
                }
                observer.addOnWindowFocusChangeListener(listener)
                onDispose { if (observer.isAlive) observer.removeOnWindowFocusChangeListener(listener) }
            }
            Button(
                enabled = !checking && !dismissed && quotationText.isNotBlank(),
                onClick = ::copyReviewed,
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("copy_quotation_button")
            ) {
                Text(
                    text = if (copied == false) lang.tr("إعادة المحاولة", "Retry")
                        else lang.tr("نسخ عرض السعر", "Copy Quotation"),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = ::dismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(lang.tr("إغلاق", "Close"))
            }
        }
    )
}

/**
 * Sticky Bottom Checkout Dock (ST-09 Section 6):
 * - Displays net total due and primary 'متابعة للدفع' action.
 * - Relies on parent Shell Scaffold for window insets (zero duplicate insets).
 */
@Composable
private fun ReviewCheckoutDock(
    state: TraderUiState,
    lang: AppLanguage,
    onProceedToCashPayment: () -> Unit,
    onCancelDraftRecovery: (() -> Unit)? = null
) {
    val financial = TraderTheme.financial
    val hasDiscount = state.hasDiscount
    val linkedCustomer = state.selectedCustomer
    val shortWindow = LocalConfiguration.current.screenHeightDp < 600

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (shortWindow) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(if (shortWindow) 4.dp else 8.dp)
        ) {
            // Subtotal & Discount breakdown row when discount is applied
            if (hasDiscount) {
                val dockSubtotalText = StitchBidiUtils.formatHumanMoney2dp(
                    state.basketSubtotalExact.takeUnless { state.hasUnresolvedSaleTax },
                    state.businessInfo.defaultCurrency,
                    lang
                )
                val dockDiscountText = formatDiscountDisplay(state, lang)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = lang.tr(
                            "المجموع الفرعي: $dockSubtotalText",
                            "Subtotal: $dockSubtotalText"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = lang.tr(
                            "الخصم المعتمد: $dockDiscountText",
                            "Discount: $dockDiscountText"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = financial.income
                    )
                }
            }

            // Transaction Consequence Strip (Stock & Account Debt Impact)
            val stockText = buildString {
                append(state.stockDeductionSummary())
                if (state.customLinesCount > 0) {
                    append(
                        lang.tr(
                            " (+${WesternFormatters.formatInt(state.customLinesCount)} حرة)",
                            " (+${WesternFormatters.formatInt(state.customLinesCount)} custom)"
                        )
                    )
                }
            }
            val accountText = if (state.needsCustomerDecision) {
                lang.tr("راجع الزبون المحدّد", "Review the selected customer")
            } else if (linkedCustomer != null) {
                lang.tr(
                    "الحساب: ${linkedCustomer.name(lang)}",
                    "Account: ${linkedCustomer.name(lang)}"
                )
            } else {
                lang.tr("القيد: زبون نقدي مباشر", "Account: Walk-in (Cash only)")
            }
            val accountColor = if (linkedCustomer != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            val stockStyle = MaterialTheme.typography.labelSmall
            val accountStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
            val textMeasurer = rememberTextMeasurer()
            val density = LocalDensity.current

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val fontScale = density.fontScale
                val separationGap = 12.dp
                val stockWidthDp = with(density) {
                    textMeasurer.measure(text = stockText, style = stockStyle).size.width.toDp()
                } + 20.dp
                val remainingForAccount = maxWidth - stockWidthDp - separationGap
                val canShareRow = shortWindow && linkedCustomer == null && with(density) {
                    textMeasurer.measure(text = accountText, style = accountStyle).size.width.toDp()
                } <= remainingForAccount
                val shouldStack = !canShareRow && (maxWidth < 325.dp || fontScale > 1.15f || remainingForAccount < 140.dp)

                val stockSummary: @Composable (Modifier, Int) -> Unit = { rowModifier, maxLines ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = rowModifier.testTag("dock_stock_impact")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Inventory2,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = stockText,
                            style = stockStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = maxLines,
                            softWrap = maxLines > 1,
                            modifier = Modifier.testTag("dock_stock_impact_text")
                        )
                    }
                }

                val accountSummary: @Composable (Modifier, TextAlign, Int) -> Unit = { textModifier, textAlign, maxLines ->
                    Text(
                        text = accountText,
                        style = accountStyle,
                        color = accountColor,
                        textAlign = textAlign,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis,
                        modifier = textModifier
                            .semantics { contentDescription = accountText }
                            .testTag("dock_account_impact_text")
                    )
                }

                if (shouldStack) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        stockSummary(Modifier.fillMaxWidth(), 2)
                        accountSummary(Modifier.fillMaxWidth(), TextAlign.Start, 2)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(separationGap),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        stockSummary(Modifier, 1)
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            accountSummary(Modifier, TextAlign.End, 1)
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (state.isSaleQueueLocked) {
                Text(state.saleLockMessage(lang), color = MaterialTheme.colorScheme.error)
            }
            val checkoutBlock = state.checkoutBlock
            if (state.basket.isNotEmpty() && !state.isSaleQueueLocked && !state.hasUnsupportedProductionDiscount &&
                !state.hasUnresolvedSaleTax && !state.hasInsufficientBasketStock && !state.hasRecoveryScopeMismatch
            ) {
                if (checkoutBlock != null) {
                    Text(lang.tr(checkoutBlock.ar, checkoutBlock.en), color = MaterialTheme.colorScheme.error)
                } else if (state.saleBlock(paid = true) != null) {
                    Text(lang.tr("البيع الآجل فقط. لا تقبض نقدًا.", "Credit sale only. Do not collect cash."))
                }
            }
            val offlineCustomerUnsupported = state.isNetworkOffline && state.selectedCustomerId != null &&
                state.selectedCustomerId != state.activeOfflineSaleLease?.walkInCustomerId?.value
            if (offlineCustomerUnsupported && checkoutBlock == null) Text(lang.tr(
                "البيع دون اتصال متاح للزبون النقدي فقط. اختيارك محفوظ؛ اتصل للمتابعة أو اختر الزبون النقدي.",
                "Offline capture supports walk-in sales only. Your customer is retained; reconnect or choose walk-in to continue."))
            val hasUnsupportedDiscount = state.hasUnsupportedProductionDiscount
            if (hasUnsupportedDiscount) {
                Text(
                    text = lang.tr(
                        "يرجى إزالة الخصم أولاً لإتمام الدفع في هذا الإصدار",
                        "Please remove discount first to proceed to payment"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("dock_unsupported_discount_warning")
                )
            }

            if (state.hasRecoveryScopeMismatch) {
                Text(
                    text = lang.tr(
                        "تغيّر نطاق الجلسة أو المستودع منذ فتح المسودة — ألغِ التعديل ثم أعد فتح المسودة للتحقق",
                        "Session or warehouse changed since opening draft — cancel adjustment and reopen draft to verify"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("recovery_scope_mismatch_warning")
                )
            }

            if (state.hasInsufficientBasketStock) {
                Text(
                    text = lang.tr(
                        "أصناف (${WesternFormatters.formatInt(state.insufficientStockProductIds.size)}) تتجاوز المخزون المتاح — أنقص الكمية أو احذفها للمتابعة",
                        "${WesternFormatters.formatInt(state.insufficientStockProductIds.size)} item(s) exceed available stock — reduce or remove to proceed"
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("dock_insufficient_stock_warning")
                )
            }

            if (state.activeRecoveryDraftId != null && onCancelDraftRecovery != null) {
                TextButton(
                    onClick = onCancelDraftRecovery,
                    enabled = !state.isResumingDraft,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = 44.dp)
                        .testTag("cancel_draft_recovery_button")
                ) {
                    Text(
                        text = lang.tr(
                            "إلغاء التعديل والاحتفاظ بالمسودة الأصلية",
                            "Cancel adjustment & keep original draft"
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            }

            if (state.hasUnresolvedSaleTax) {
                Text(
                    text = lang.tr("اختر ضريبة كل صنف للمتابعة", "Select a tax treatment for each item to continue"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Single Authoritative Net Total Due + Primary Continue Action
            Row(
                modifier = Modifier.fillMaxWidth().background(TraderTheme.palette.nav, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = if (shortWindow) 6.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = lang.tr("الصافي المطلوب للدفع", "Net Total Due"),
                        style = MaterialTheme.typography.labelMedium,
                        color = TraderTheme.palette.totalCaption
                    )
                    Text(
                        text = StitchBidiUtils.formatHumanMoney2dp(
                            state.basketNetTotalExact.takeUnless { state.hasUnresolvedSaleTax },
                            state.businessInfo.defaultCurrency,
                            lang
                        ),
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = TraderTheme.palette.onTotal,
                        modifier = Modifier.testTag("invoice_net_total_text")
                    )
                }

                Button(
                    onClick = {
                        if (!hasUnsupportedDiscount && !state.hasInsufficientBasketStock && !state.hasRecoveryScopeMismatch) {
                            onProceedToCashPayment()
                        }
                    },
                    enabled = state.basket.isNotEmpty() &&
                        checkoutBlock == null &&
                        !state.isSaleQueueLocked &&
                        !state.needsCustomerDecision &&
                        !offlineCustomerUnsupported &&
                        !hasUnsupportedDiscount &&
                        !state.hasRecoveryScopeMismatch &&
                        !state.hasInsufficientBasketStock &&
                        !state.hasUnresolvedSaleTax &&
                        !state.isResumingDraft,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TraderTheme.palette.phoneAction,
                        contentColor = TraderTheme.palette.onPhoneAction,
                        disabledContainerColor = TraderTheme.palette.disabled,
                        disabledContentColor = TraderTheme.palette.onDisabled
                    ),
                    modifier = Modifier.weight(1f)
                        .heightIn(min = 52.dp)
                        .testTag("proceed_to_cash_payment_button")
                ) {
                    Text(
                        text = lang.tr("متابعة للدفع", "Proceed to Payment"),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * CustomerPickerModalSheet:
 * Searchable customer picker sheet adhering to Stitch styling with min 48dp hit targets.
 * Shared across screens via internal visibility (preserved API contract).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomerPickerModalSheet(
    customers: List<Customer>,
    selectedCustomerId: String?,
    basketNetTotalIls: Double,
    lang: AppLanguage,
    onDismiss: () -> Unit,
    onSelectCustomer: (Customer?) -> Unit,
    state: TraderUiState? = null,
    onSearchCustomers: ((String) -> Unit)? = null,
    partialDue: BigDecimal? = null,
    onLoadMoreCustomers: (() -> Unit)? = null
) {
    val financial = TraderTheme.financial
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable(state?.currentSession?.id) { mutableStateOf("") }
    val currency = state?.businessInfo?.defaultCurrency ?: "ILS"
    val netTotalExact = partialDue ?: state?.basketNetTotalExact ?: BigDecimal(basketNetTotalIls.toString())

    val allowed = state == null || (state.currentSession.canReadCustomers() && !state.isScopeInvalidated)
    val remote = allowed && state != null && onSearchCustomers != null && searchQuery.isNotBlank()
    val current = state?.customerSearchQuery?.trim().equals(searchQuery.trim(), ignoreCase = true)
    val searching = remote && (!current || state?.isSearchingCustomers == true)
    val failed = remote && current && state?.customerSearchError != null
    LaunchedEffect(state?.currentSession?.id) {
        if (remote && !current) onSearchCustomers?.invoke(searchQuery)
    }
    val matches = when {
        !allowed || failed || searching -> emptyList()
        remote -> state?.customerSearchResults.orEmpty()
        searchQuery.isBlank() -> customers
        else -> customers.filter(PartySearch(searchQuery)::matches)
    }
    val filteredCustomers = if (partialDue == null) matches else matches.filterNot { it.isWalkIn }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("customer_picker_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = lang.tr("اختيار الزبون للفاتورة", "Select Customer for Invoice"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = lang.tr(
                            "ابحث بالاسم أو الهاتف أو الرمز",
                            "Search by name, phone or code"
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = lang.tr("إغلاق", "Close")
                    )
                }
            }

            if (!allowed) {
                Text(lang.tr("لا تملك صلاحية عرض الزبائن.", "You don’t have access to customers."))
            } else TraderField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    onSearchCustomers?.invoke(it)
                },
                singleLine = true,
                label = { Text(lang.tr("بحث الزبائن", "Find a customer")) },
                placeholder = {
                    Text(
                        text = lang.tr(
                            "ابحث عن اسم الزبون أو رقم الجوال...",
                            "Search customer name or phone..."
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = androidx.compose.material3.LocalContentColor.current
                    )
                },
                trailingIcon = {
                    if (searching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = androidx.compose.material3.LocalContentColor.current
                        )
                    } else if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                searchQuery = ""
                                onSearchCustomers?.invoke("")
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = lang.tr("مسح", "Clear")
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("customer_picker_search_input")
            )

            // Walk-ins cannot carry the unpaid portion.
            if (partialDue == null) Surface(
                onClick = { onSelectCustomer(null) },
                shape = RoundedCornerShape(10.dp),
                color = if (selectedCustomerId == null) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                },
                border = BorderStroke(
                    1.dp,
                    if (selectedCustomerId == null) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("picker_walk_in_option")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PersonOutline,
                            contentDescription = null,
                            tint = if (selectedCustomerId == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = lang.tr("زبون نقدي عام (بدون تسجيل حساب)", "Walk-in Cash Customer (No account)"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = if (selectedCustomerId == null) FontWeight.Bold else FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (selectedCustomerId == null) {
                        StitchBadge(
                            text = lang.tr("الحالي", "Current"),
                            tone = StitchBadgeTone.PRIMARY
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (failed) {
                Text(lang.tr("تعذّر البحث.", "Search unavailable."), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { onSearchCustomers?.invoke(searchQuery) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("customer_picker_retry")) {
                    Text(lang.tr("إعادة المحاولة", "Retry"))
                }
            } else if (allowed && !searching && searchQuery.isNotBlank() && filteredCustomers.isEmpty()) {
                Text(lang.tr("لا توجد نتائج مطابقة.", "No matches."))
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredCustomers, key = { it.id }) { cust ->
                    val isCustSelected = cust.id == selectedCustomerId
                    val custBalExact = cust.balanceExact
                    val isCustBalKnown = custBalExact != null
                    val projectedExact = if (isCustBalKnown) custBalExact!!.add(netTotalExact) else null
                    val limitExact = cust.creditLimitExact
                    val wouldExceed = if (projectedExact != null && limitExact != null && limitExact >= BigDecimal.ZERO) {
                        projectedExact > limitExact
                    } else {
                        false
                    }

                    Surface(
                        onClick = { onSelectCustomer(cust) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isCustSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isCustSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("customer_option_${cust.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cust.name(lang),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (isCustSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = listOfNotNull(
                                        partyReference(cust.id, cust.code, cust.phone, state?.currentSession?.isDemoSession == true),
                                        cust.address(lang).takeIf { it.isNotBlank() }
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = StitchBidiUtils.formatHumanMoney2dp(if (isCustBalKnown) custBalExact else null, currency, lang),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (!isCustBalKnown) MaterialTheme.colorScheme.onSurfaceVariant else if (custBalExact!! > BigDecimal.ZERO) financial.debit else financial.income
                                )
                                if (wouldExceed) {
                                    Text(
                                        text = lang.tr("تنبيه عند البيع الآجل", "Full credit alert"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
                if (remote && !searching && !failed) item {
                    PartySearchContinuation(state, true, onLoadMoreCustomers)
                }
            }
        }
    }
}

@Composable
internal fun UnavailableSaleCustomer(
    lang: AppLanguage,
    onClear: () -> Unit,
    onChoose: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("sale_customer_review_required"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            lang.tr("الزبون المحدّد غير متاح. أصناف الفاتورة محفوظة.", "The selected customer is unavailable. Your items are still here."),
            style = MaterialTheme.typography.titleMedium
        )
        if (onChoose != null) {
            StitchPrimaryButton(onClick = onChoose, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(lang.tr("اختيار زبون", "Choose a customer"))
            }
        }
        StitchTonalButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp).testTag("sale_use_walk_in")) {
            Text(lang.tr("متابعة البيع لزبون نقدي", "Continue as a walk-in sale"))
        }
    }
}

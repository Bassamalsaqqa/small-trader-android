package com.example.viewmodel

import com.example.data.ProductionTraderRepository.TenderLease
import com.example.data.PurchaseHistoryStatus
import com.example.data.mobile.offline.OfflineQueueSummary
import com.example.data.mobile.contract.v2.OfflineSaleLease
import com.example.data.SaleBlock
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.data.mobile.readclient.BootstrapTax
import com.example.ui.navigation.TraderNavigationPolicy
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.OfflineDemoTraderRepository
import com.example.data.ProductSearch
import com.example.data.SampleCatalog
import com.example.data.TraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.BluetoothPrinterDevice
import com.example.model.BusinessInfo
import com.example.model.Customer
import com.example.model.CustomerTransaction
import com.example.model.DiscountPreset
import com.example.model.ExpenseCategory
import com.example.model.ExpenseEntry
import com.example.model.InvoiceRecord
import com.example.model.PrinterStatus
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.PurchaseBill
import com.example.model.PurchaseLineItem
import com.example.model.SaleDraft
import com.example.model.SettlementTarget
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.SupplierPayment
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.data.mobile.merchantread.MerchantReadValidationUtils
import com.example.data.mobile.merchantread.ShiftCloseResponse
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.model.WesternFormatters
import com.example.model.purchaseMoneyMax
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MissingProductEditStatus { CONFIRMED, UNCONFIRMED }

enum class ReadStatus { LOADING, FAILED, READY }

sealed interface ExpenseRecovery {
    data object Check : ExpenseRecovery
    data object MissingCategory : ExpenseRecovery
    data class Retry(
        val description: String,
        val amount: BigDecimal,
        val category: com.example.model.ServerExpenseCategory
    ) : ExpenseRecovery
}

data class PaymentFormError(val partyId: String, val message: String, val rejectedOperationId: String? = null)

/** Directory checks can finish after navigation, including for inactive parties. */
data class PaymentCheckMessage(val ar: String, val en: String) {
    fun text(lang: AppLanguage) = if (lang == AppLanguage.AR) ar else en
}

internal val InvoiceRecord.isServerInvoice: Boolean
    get() = serverInvoiceUlid != null || serverLifecycleStatus != null || serverPaymentStatus != null ||
        outboxStatus.equals("confirmed", ignoreCase = true)

// Transient presentation only. Never retain a completed draft, notes or amounts for feedback.
class CountFeedback(
    val outcome: Outcome,
    val saved: SavedCount? = null,
    val recordedDate: String? = null
) {
    enum class Outcome { VERIFIED, SAVED, ABSENT, STALE, PENDING, FAILED }

    fun message(lang: AppLanguage) = when (outcome) {
        Outcome.VERIFIED -> lang.tr("تأكّدنا من تسجيل العدّ السابق.", "Previous count confirmed.")
        Outcome.SAVED -> lang.tr("تم حفظ العدّ. الوردية ما زالت مفتوحة.", "Count saved. The shift is still open.")
        Outcome.ABSENT -> lang.tr("لم يُسجّل العدّ السابق. راجع الصندوق ثم عدّ النقد من جديد.",
            "The previous count wasn’t recorded. Review the drawer and count again.")
        Outcome.STALE -> lang.tr("حدّث التقرير وراجع الصندوق قبل إعادة العدّ.",
            "Refresh the report and review the drawer before counting again.")
        Outcome.PENDING -> lang.tr("لم يصل تأكيد العدّ. تحقّق من العدّ السابق قبل تسجيل عدّ جديد.",
            "Count unconfirmed. Check the previous count before recording a new one.")
        Outcome.FAILED -> lang.tr("تعذّر تسجيل العدّ. راجع المبلغ وحاول مجددًا.",
            "Couldn’t record the count. Check the amount and try again.")
    }
}

class SavedCount private constructor(
    val date: String,
    private val drawer: ServerUlid,
    private val fromReview: Boolean = false
) {
    fun matches(shift: LiveShiftSummary?) = shift != null && shift.shiftDate == date &&
        shift.approvedCashAccountId == drawer

    fun label(lang: AppLanguage, current: ServerUlid?): String {
        val relation = when (current) {
            null -> lang.tr("تعذّرت مقارنة الصندوقين", "Drawer comparison unavailable")
            drawer -> lang.tr("الصندوق الحالي نفسه", "Same as the current drawer")
            else -> lang.tr("صندوق مختلف عن الحالي", "Different from the current drawer")
        }
        val heading = if (fromReview) lang.tr("تاريخ العدّ", "Count date")
            else lang.tr("تاريخ العدّ المحفوظ", "Saved count date")
        return "$heading \u2066$date\u2069\n$relation"
    }

    companion object {
        fun reviewed(shift: LiveShiftSummary) = shift.approvedCashAccountId?.let {
            SavedCount(shift.shiftDate, it, fromReview = true)
        }

        fun from(draft: StrictJsonObject?): SavedCount? {
            if (draft == null) return null
            return runCatching {
                val date = draft.require("shift_date").asString()
                MerchantReadValidationUtils.validateDateString(date, "shift_date")
                SavedCount(date, MerchantReadValidationUtils.requireUlid(draft, "cash_account_id"))
            }.getOrNull()
        }
    }
}

data class TraderUiState(
    // Mobile V1 Merchant Live Read Authoritative Projections
    val liveHomeMetrics: com.example.data.mobile.merchantread.LiveHomeMetrics? = null,
    val liveShiftSummary: com.example.data.mobile.merchantread.LiveShiftSummary? = null,
    val liveTreasurySummary: com.example.data.mobile.merchantread.LiveTreasurySummary? = null,
    val reportAccessDenied: Boolean = false,
    val invoiceAccessDenied: Boolean = false,
    val invoicePageFailed: Boolean = false,
    val liveInvoicesHasMore: Boolean = false,
    val isLiveInvoicesLoading: Boolean = false,
    val selectedCustomerStatement: com.example.data.mobile.merchantread.LiveCustomerStatement? = null,
    val customerStatementRevision: Long = 0L,
    val isLoadingCustomerStatement: Boolean = false,
    val customerStatementError: String? = null,
    val selectedProductHistory: com.example.data.mobile.merchantread.LiveStockMovementHistory? = null,
    val isLoadingProductHistory: Boolean = false,
    val productHistoryError: String? = null,
    val isLoadingInvoiceDetail: Boolean = false,
    val selectedInvoiceDetail: com.example.data.mobile.merchantread.LiveInvoiceRecord? = null,
    val readStatus: Map<TraderScreen, ReadStatus> = emptyMap(),
    val isScopeInvalidated: Boolean = false,

    val language: AppLanguage = AppLanguage.AR,
    val isDarkTheme: Boolean = false,
    val currentScreen: TraderScreen = TraderScreen.HOME,
    val selectedRoot: TraderScreen = TraderScreen.HOME,
    val saleSessionId: Long = 0,
    val isQuickActionOpen: Boolean = false,
    val pendingAction: MerchantAction? = null,
    val saleSearchQuery: String = "",
    val inventorySearchQuery: String = "",
    val saleCategory: ProductCategory = ProductCategory.ALL,
    val inventoryCategory: ProductCategory = ProductCategory.ALL,
    val inventoryLowStockRequested: Boolean = false,
    val screenHistory: List<TraderScreen> = emptyList(),

    // Business & Authentication
    val currentSession: UserSession = SampleCatalog.demoStaff.first(),
    val availableUsers: List<UserSession> = SampleCatalog.demoStaff,
    val businessInfo: BusinessInfo = SampleCatalog.defaultBusiness,
    val saleTaxOptions: List<BootstrapTax> = emptyList(),

    // Products & Inventory
    val products: List<Product> = emptyList(),
    val productsHasMore: Boolean = false,
    val productSearchQuery: String = "",
    val productSearchResults: List<Product>? = null,
    val isSearchingProducts: Boolean = false,
    val productSearchError: String? = null,
    val stockMovements: List<StockMovement> = emptyList(),
    val missingProductEditStatus: MissingProductEditStatus? = null,
    val selectedProductForDetail: Product? = null,
    val searchQuery: String = "",
    val selectedCategory: ProductCategory = ProductCategory.ALL,
    val lastInventoryActionMessageAr: String? = null,
    val lastInventoryActionMessageEn: String? = null,
    val isInventoryActionError: Boolean = false,

    // Active Basket, Saved Drafts & POS
    val basket: List<BasketItem> = emptyList(),
    val savedDrafts: List<SaleDraft> = emptyList(),
    val isResumingDraft: Boolean = false,
    val resumingGeneration: Long? = null,
    val resumingDraftId: String? = null,
    val activeRecoveryDraftId: String? = null,
    val isRecoveryStockCheckActive: Boolean = false,
    val activeWarehouseScope: ScopedWarehouseAvailabilityKey? = null,
    val warehouseAvailabilityScope: ScopedWarehouseAvailabilityKey? = null,
    val warehouseAvailabilityByProduct: Map<String, ScopedProductAvailability> = emptyMap(),
    val discountPreset: DiscountPreset = DiscountPreset.NONE,
    val customDiscountText: String = "",
    val customerNote: String = "",
    val selectedCustomerId: String? = null,
    val cashInputText: String = "",
    val isSubmittingSale: Boolean = false,
    val isActionBusy: Boolean = false,
    val currentSaleClientEventId: String = java.util.UUID.randomUUID().toString(),
    val draftExpenseOperationId: String = java.util.UUID.randomUUID().toString(),
    // A corrected submission changes the command key, but keeps the same editable form.
    val expenseFormId: String = draftExpenseOperationId,
    val draftStockAdjustOperationId: String = java.util.UUID.randomUUID().toString(),
    val purchaseReview: com.example.data.PurchaseReview? = null,
    // Only the retained ViewModel owns a running submission. Never persist this in saved state.
    val submittingPurchaseFormId: String? = null,
    val restrictedPurchasePending: Boolean = false,
    val purchaseRecoveryRequired: Boolean = false,
    val recoveredPurchase: PurchaseBill? = null,
    val checkingPurchase: Boolean = false,
    val purchaseCheckFailed: Boolean = false,
    // A rejected submission gets a new operation ID while the merchant edits the same form.
    // Opening context stays fixed when the merchant changes the selected chip.
    val purchaseFormSupplierId: String? = null,
    val purchaseFormId: String = java.util.UUID.randomUUID().toString(),
    val draftPurchaseOperationId: String = java.util.UUID.randomUUID().toString(),
    val draftSupplierPaymentOperationId: String = java.util.UUID.randomUUID().toString(),
    val draftCustomerPaymentOperationId: String = java.util.UUID.randomUUID().toString(),
    val draftGrnOperationId: String = java.util.UUID.randomUUID().toString(),
    val draftCustomerCreateOperationId: String = "",
    // A workspace owns its editor. A rejected request changes only the command ID.
    val customerCreateFormId: String = java.util.UUID.randomUUID().toString(),
    val draftSupplierCreateOperationId: String = "",
    val draftShiftCloseOperationId: String = "",
    val isShiftCloseRecovering: Boolean = false,
    val activeShiftCloseDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    val isPaymentUnverifiedHold: Boolean = false,
    val heldSaleRetry: com.example.data.HeldSaleRetry? = null,
    val isSaleQueueLocked: Boolean = false,
    val isSaleRetryDenied: Boolean = false,
    val checkoutErrorAr: String? = null,
    val checkoutErrorEn: String? = null,

    // Genuine Disconnected Offline Sales (Revision 3)
    val isOfflineSalesCapabilityEnabled: Boolean = false,
    val isNetworkOffline: Boolean = false,
    val activeOfflineSaleLease: OfflineSaleLease? = null,
    val offlineTender: TenderLease? = null,
    val checkingOfflineTender: Boolean = false,
    val offlineRefreshRevision: Long = 0L,
    val offlineQueue: OfflineQueueSummary? = null,
    val offlineQueueUnavailable: Boolean = false,
    val isOfflineSyncing: Boolean = false,
    val offlineSyncFailed: Boolean = false,
    val offlineConfirmedCount: Int = 0,

    // Invoices, Cash Shift & Accounting
    val invoices: List<InvoiceRecord> = emptyList(),
    val activeReceipt: InvoiceRecord? = null,
    val isNewlyCompletedSale: Boolean = false,
    val receiptShareCount: Int = 0,
    val receiptCopyCount: Int = 0,
    val lastSharedReceiptText: String? = null,
    val startingDrawerCashIls: Double = 350.00,
    val countedPhysicalCashText: String = "",
    val isShiftClosedPreview: Boolean = false,
    val shiftClosedTimestamp: String? = null,
    val shiftObservedTimestamp: String? = null,
    val isShiftCloseDialogOpen: Boolean = false,
    val isShiftCloseSubmitting: Boolean = false,
    val shiftCloseReview: com.example.data.mobile.merchantread.LiveShiftSummary? = null,
    val shiftCloseError: String? = null,
    val countFeedback: CountFeedback? = null,
    val shiftCloseSuccessSnapshot: ShiftCloseResponse? = null,
    val shiftCloseCountedCashInput: String = "",
    val shiftCloseNotesInput: String = "",

    // Customers & Balances
    val customers: List<Customer> = emptyList(),
    val customersHasMore: Boolean = false,
    val customerDirectoryRevision: Long = 0,
    val customerSearchQuery: String = "",
    val customerSearchNextCursor: String? = null,
    val customerSearchHasMore: Boolean = false,
    val isLoadingMoreCustomers: Boolean = false,
    val customerSearchResults: List<Customer>? = null,
    val isSearchingCustomers: Boolean = false,
    val customerSearchError: String? = null,
    val customerTransactions: List<CustomerTransaction> = emptyList(),
    val selectedCustomerForDetail: Customer? = null,
    val customerBalanceMessageId: String? = null,
    val lastCustomerPaymentMessageAr: String? = null,
    val lastCustomerPaymentMessageEn: String? = null,
    val activeCustomerCreateDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    val isCustomerCreateRecovering: Boolean = false,
    val customerCreationDenied: Boolean = false,
    val activeCustomerPaymentDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    val isCustomerPaymentRecovering: Boolean = false,
    val isCustomerPaymentSubmitting: Boolean = false,
    val customerPaymentCheck: PaymentCheckMessage? = null,
    val customerPaymentError: PaymentFormError? = null,
    val customerSettlementTargets: List<SettlementTarget> = emptyList(),
    val isLoadingCustomerSettlementTargets: Boolean = false,
    val customerSettlementTargetsError: String? = null,
    val customerSettlementTargetsHasMore: Boolean = false,
    val customerSettlementTargetsNextCursor: String? = null,

    // Suppliers & Purchasing
    val suppliers: List<Supplier> = emptyList(),
    val suppliersHasMore: Boolean = false,
    val supplierDirectoryRevision: Long = 0,
    val supplierSearchQuery: String = "",
    val supplierSearchHasMore: Boolean = false,
    val supplierSearchResults: List<Supplier>? = null,
    val isSearchingSuppliers: Boolean = false,
    val supplierSearchError: String? = null,
    val activeSupplierCreateDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    val isSupplierCreateRecovering: Boolean = false,
    val activeSupplierPaymentDraft: com.example.data.mobile.contract.StrictJsonObject? = null,
    val isSupplierPaymentRecovering: Boolean = false,
    val isSupplierPaymentSubmitting: Boolean = false,
    val supplierPaymentCheck: PaymentCheckMessage? = null,
    val supplierPaymentError: PaymentFormError? = null,
    val supplierSettlementTargets: List<SettlementTarget> = emptyList(),
    val isLoadingSupplierSettlementTargets: Boolean = false,
    val supplierSettlementTargetsError: String? = null,
    val supplierSettlementTargetsHasMore: Boolean = false,
    val supplierSettlementTargetsNextCursor: String? = null,
    val purchaseHistoryStatus: PurchaseHistoryStatus = PurchaseHistoryStatus.COMPLETE,
    val purchaseBills: List<PurchaseBill> = emptyList(),
    val supplierPayments: List<SupplierPayment> = emptyList(),
    val selectedSupplierForDetail: Supplier? = null,
    val supplierFeedback: SupplierFeedback? = null,

    // Expenses
    val expenses: List<ExpenseEntry> = emptyList(),
    val expenseShopToday: String? = null,
    val expenseDenialRevision: Long = 0,
    val expenseRecovery: ExpenseRecovery? = null,
    val expenseCategoryStatus: ReadStatus? = null,
    val serverExpenseCategories: List<com.example.model.ServerExpenseCategory> = emptyList(),
    val lastExpenseActionMessageAr: String? = null,
    val lastExpenseActionMessageEn: String? = null,
    val isExpenseActionError: Boolean = false,

    // Hardware: Barcode scanner simulation + Camera status
    val isScannerSheetOpen: Boolean = false,
    val isFlashlightOn: Boolean = false,
    val manualBarcodeInput: String = "",
    val lastScannedBannerAr: String? = null,
    val lastScannedBannerEn: String? = null,
    val isBannerError: Boolean = false,
    val scanCountSession: Int = 0,

    // Dialog states
    val isCustomItemDialogOpen: Boolean = false,
    val isPaymentCollectionDialogOpen: Boolean = false,
    val isAddCustomerDialogOpen: Boolean = false,
    val isAddExpenseDialogOpen: Boolean = false,
    val isReceivePurchaseDialogOpen: Boolean = false,

    // Hardware: Simulated Bluetooth printer state
    val isPrinterSheetOpen: Boolean = false,
    val availablePrinters: List<BluetoothPrinterDevice> = SampleCatalog.simulatedPrinters,
    val connectedPrinter: BluetoothPrinterDevice? = SampleCatalog.simulatedPrinters.first(),
    val printerStatus: PrinterStatus = PrinterStatus.READY,
    val printProgressStepAr: String = "وضع المحاكاة: جاهز للمعاينة (58mm)",
    val printProgressStepEn: String = "Simulation mode: Ready for preview (58mm)",
    val printProgressFraction: Float = 0f,
    val receiptPaperWidthMm: Int = 58
) {
    internal val invoiceHistoryRestricted: Boolean
        get() = invoiceAccessDenied || (currentSession.permissions != null && !currentSession.canReadInvoices())

    // A just-completed checkout and a local pending sale have their own evidence.
    // History denial must not turn either into a failed sale or a fresh draft.
    internal fun canReviewReceipt(receipt: InvoiceRecord): Boolean =
        !isScopeInvalidated && (!invoiceHistoryRestricted || !receipt.isServerInvoice ||
            (isNewlyCompletedSale && receipt === activeReceipt))

    // Review survives history denial for a completed checkout or a local receipt.
    // External handoff always requires a confirmed invoice and current read rights.
    internal fun receiptExportBlock(): String? {
        if (currentSession.isDemoSession) return null
        val receipt = activeReceipt
        return when {
            receipt?.serverInvoiceUlid == null || isPaymentUnverifiedHold ||
                (receipt.outboxStatus != null && !receipt.outboxStatus.equals("confirmed", ignoreCase = true)) ->
                language.tr("النسخ والمشاركة متاحان فقط لفاتورة مؤكدة.", "Only confirmed invoices can be copied or shared.")
            invoiceAccessDenied || !currentSession.canReadInvoices() ->
                language.tr("لا تملك صلاحية نسخ الفاتورة أو مشاركتها.", "You don’t have permission to copy or share this invoice.")
            isNetworkOffline -> language.tr("اتصل بالإنترنت للنسخ أو المشاركة.", "Go online to copy or share.")
            receipt.needsPostedLines && (selectedInvoiceDetail?.id != receipt.serverInvoiceUlid ||
                selectedInvoiceDetail?.lines.isNullOrEmpty()) ->
                language.tr("حمّل الفاتورة المرحّلة وراجعها قبل النسخ أو المشاركة.",
                    "Load and review the posted invoice before copying or sharing.")
            else -> null
        }
    }

    fun readStatusFor(screen: TraderScreen): ReadStatus =
        readStatus[screen] ?: if (currentSession.isDemoSession) ReadStatus.READY else ReadStatus.LOADING

    val isDebouncingOrSearchingProducts: Boolean
        get() = !currentSession.isDemoSession &&
            !isScopeInvalidated &&
            searchQuery.isNotBlank() && (
                isSearchingProducts ||
                    (productSearchQuery.isNotBlank() &&
                        !productSearchQuery.trim().equals(searchQuery.trim(), ignoreCase = true))
            )

    fun categoryProductCount(category: ProductCategory = effectiveSelectedCategory): Int {
        if (isScopeInvalidated) return 0
        return if (category == ProductCategory.ALL) products.size else products.count { it.category == category }
    }

    @Volatile
    private var cachedVisibleCategoriesProductsRef: List<Product>? = null
    @Volatile
    private var cachedVisibleCategoriesSearchRef: List<Product>? = null
    @Volatile
    private var cachedVisibleCategoriesResult: List<ProductCategory>? = null

    val visibleProductCategories: List<ProductCategory>
        get() {
            if (isScopeInvalidated) return listOf(ProductCategory.ALL)
            if (currentSession.isDemoSession) return ProductCategory.entries
            val serverResults = productSearchResults
            val cached = cachedVisibleCategoriesResult
            if (cached != null &&
                cachedVisibleCategoriesProductsRef === products &&
                cachedVisibleCategoriesSearchRef === serverResults
            ) {
                return cached
            }
            val nonAllCount = ProductCategory.entries.size - 1
            val nonAllPresent = HashSet<ProductCategory>(nonAllCount * 2)
            for (product in products) {
                val cat = product.category
                if (cat != ProductCategory.ALL && nonAllPresent.add(cat) && nonAllPresent.size == nonAllCount) {
                    cachedVisibleCategoriesProductsRef = products
                    cachedVisibleCategoriesSearchRef = serverResults
                    cachedVisibleCategoriesResult = ProductCategory.entries
                    return ProductCategory.entries
                }
            }
            if (serverResults != null) {
                for (product in serverResults) {
                    val cat = product.category
                    if (cat != ProductCategory.ALL && nonAllPresent.add(cat) && nonAllPresent.size == nonAllCount) {
                        cachedVisibleCategoriesProductsRef = products
                        cachedVisibleCategoriesSearchRef = serverResults
                        cachedVisibleCategoriesResult = ProductCategory.entries
                        return ProductCategory.entries
                    }
                }
            }
            val computed = ProductCategory.entries.filter { it == ProductCategory.ALL || it in nonAllPresent }
            cachedVisibleCategoriesProductsRef = products
            cachedVisibleCategoriesSearchRef = serverResults
            cachedVisibleCategoriesResult = computed
            return computed
        }

    val effectiveSelectedCategory: ProductCategory
        get() = if (!currentSession.isDemoSession &&
            selectedCategory != ProductCategory.ALL &&
            selectedCategory !in visibleProductCategories
        ) {
            ProductCategory.ALL
        } else {
            selectedCategory
        }

    // Resolve the selling unit, price and stock together for the row, tap and verified scan.
    internal fun catalogProductForAddition(product: Product): Product =
        products.firstOrNull { it.id == product.id }
            ?: productSearchResults?.firstOrNull { it.id == product.id }
            ?: product

    internal fun catalogDecrementTarget(productId: String): BasketItem? {
        val product = effectiveProductSearchSource(searchQuery).singleOrNull { it.id == productId } ?: return null
        return basket.singleCatalogLine(catalogProductForAddition(product))
    }

    private fun effectiveProductSearchSource(currentQuery: String): List<Product> {
        if (isScopeInvalidated) return emptyList()
        val trimmedCurrent = currentQuery.trim()
        if (isNetworkOffline || trimmedCurrent.isBlank()) return products
        val committedQuery = productSearchQuery.trim()
        val serverResults = productSearchResults
        return when {
            serverResults != null && committedQuery.equals(trimmedCurrent, ignoreCase = true) -> serverResults
            isSearchingProducts && serverResults != null && committedQuery.isNotEmpty() &&
                (trimmedCurrent.startsWith(committedQuery, ignoreCase = true) ||
                    committedQuery.startsWith(trimmedCurrent, ignoreCase = true)) ->
                (products + serverResults).distinctBy { it.id }
            else -> products
        }
    }

    @Volatile
    private var cachedFilteredQuery: String? = null
    @Volatile
    private var cachedFilteredCategory: ProductCategory? = null
    @Volatile
    private var cachedFilteredProductsRef: List<Product>? = null
    @Volatile
    private var cachedFilteredScopeInvalidated: Boolean = false
    @Volatile
    private var cachedFilteredResult: List<Product>? = null

    val filteredProducts: List<Product>
        get() {
            if (isScopeInvalidated) return emptyList()
            val currentQuery = searchQuery
            val currentCategory = effectiveSelectedCategory
            val sourceProducts = effectiveProductSearchSource(currentQuery)
            val cachedResult = cachedFilteredResult
            if (cachedResult != null &&
                !cachedFilteredScopeInvalidated &&
                cachedFilteredQuery == currentQuery &&
                cachedFilteredCategory == currentCategory &&
                cachedFilteredProductsRef === sourceProducts
            ) {
                return cachedResult
            }
            val result = ProductSearch.search(
                products = sourceProducts,
                query = currentQuery,
                category = currentCategory,
                limit = 30,
                stockTrackedOnly = false
            )
            cachedFilteredQuery = currentQuery
            cachedFilteredCategory = currentCategory
            cachedFilteredProductsRef = sourceProducts
            cachedFilteredScopeInvalidated = isScopeInvalidated
            cachedFilteredResult = result
            return result
        }

    @Volatile
    private var cachedCountQuery: String? = null
    @Volatile
    private var cachedCountProductsRef: List<Product>? = null
    @Volatile
    private var cachedCountScopeInvalidated: Boolean = false
    @Volatile
    private var cachedCountResult: Int? = null

    val allCategoriesMatchCount: Int
        get() {
            if (isScopeInvalidated) return 0
            val currentQuery = searchQuery
            val sourceProducts = effectiveProductSearchSource(currentQuery)
            val cachedCount = cachedCountResult
            if (cachedCount != null &&
                !cachedCountScopeInvalidated &&
                cachedCountQuery == currentQuery &&
                cachedCountProductsRef === sourceProducts
            ) {
                return cachedCount
            }
            val count = ProductSearch.countMatches(
                products = sourceProducts,
                query = currentQuery,
                category = ProductCategory.ALL,
                stockTrackedOnly = false
            )
            cachedCountQuery = currentQuery
            cachedCountProductsRef = sourceProducts
            cachedCountScopeInvalidated = isScopeInvalidated
            cachedCountResult = count
            return count
        }

    val basketItemCountExact: BigDecimal
        get() = basket.fold(BigDecimal.ZERO) { acc, item -> acc + item.quantity }

    val basketItemCount: Int
        get() = basketItemCountExact.toInt()

    val basketSubtotalExact: BigDecimal
        get() = basket.fold(BigDecimal.ZERO) { acc, item ->
            acc.add(item.lineTotalExact)
        }

    val basketSubtotalIls: Double
        get() = basketSubtotalExact.toDouble()

    // Authoritative exact decimal discount input
    val calculatedDiscountExact: BigDecimal
        get() {
            val sub = basketSubtotalExact
            if (sub <= BigDecimal.ZERO) return BigDecimal.ZERO
            val rawDiscount = when (discountPreset) {
                DiscountPreset.NONE -> BigDecimal.ZERO
                DiscountPreset.PERCENT_5 -> sub.multiply(BigDecimal("0.05"))
                DiscountPreset.PERCENT_10 -> sub.multiply(BigDecimal("0.10"))
                DiscountPreset.ROUND_DOWN -> {
                    val multipleRemainder = sub.remainder(BigDecimal("5"))
                    if (sub > BigDecimal("5") && multipleRemainder.signum() > 0) {
                        multipleRemainder
                    } else {
                        sub.remainder(BigDecimal.ONE)
                    }
                }
                DiscountPreset.CUSTOM_ILS -> {
                    val sanitized = WesternFormatters.sanitizeWesternDigits(customDiscountText).trim()
                    try {
                        if (sanitized.isNotEmpty()) BigDecimal(sanitized) else BigDecimal.ZERO
                    } catch (_: NumberFormatException) {
                        BigDecimal.ZERO
                    }
                }
            }
            val discount = if (currentSession.isDemoSession) {
                rawDiscount.setScale(2, RoundingMode.HALF_UP)
            } else {
                rawDiscount
            }
            return discount.coerceIn(BigDecimal.ZERO, sub)
        }

    // Exact money value for discounts (Double projection of authoritative calculatedDiscountExact)
    val calculatedDiscountIls: Double
        get() = calculatedDiscountExact.toDouble()

    // Single exact nonzero check derived from authoritative decimal discount input
    val hasDiscount: Boolean
        get() = calculatedDiscountExact.compareTo(BigDecimal.ZERO) != 0

    val hasUnsupportedProductionDiscount: Boolean
        get() = !currentSession.isDemoSession && hasDiscount

    val basketNetTotalExact: BigDecimal
        get() {
            val sub = basketSubtotalExact
            val disc = calculatedDiscountExact
            return sub.subtract(disc).coerceAtLeast(BigDecimal.ZERO)
        }

    val basketNetTotalIls: Double
        get() = basketNetTotalExact.setScale(2, RoundingMode.HALF_UP).toDouble()

    private val parsedTender: BigDecimal?
        get() = WesternFormatters.enteredDecimal(cashInputText)?.takeIf { it <= purchaseMoneyMax }

    val hasInvalidTender: Boolean
        get() = cashInputText.isNotBlank() && parsedTender?.let {
            PaymentDecimalConsistency.fitsCashEntry(it, businessInfo.defaultCurrencyMinorUnits)
        } != true

    val cashTenderedExact: BigDecimal
        get() = parsedTender ?: BigDecimal.ZERO

    val cashTenderedIls: Double
        get() = cashTenderedExact.toDouble()

    val changeDueExact: BigDecimal
        get() = if (cashTenderedExact > basketNetTotalExact) {
            cashTenderedExact.subtract(basketNetTotalExact)
        } else {
            BigDecimal.ZERO
        }

    val changeDueIls: Double
        get() = changeDueExact.toDouble()

    val remainingUnpaidExact: BigDecimal
        get() = if (basketNetTotalExact > cashTenderedExact) {
            basketNetTotalExact.subtract(cashTenderedExact)
        } else {
            BigDecimal.ZERO
        }

    val remainingUnpaidIls: Double
        get() = remainingUnpaidExact.toDouble()

    /**
     * Fails safe when cash collection cannot represent the required amount with 2-decimal money entry.
     * Prevents arbitrary rounding (e.g. JOD 9.833 to 9.83 payment) before cash collection.
     */
    val hasUnresolvedSaleTax: Boolean
        get() = basket.any { it.product.saleCurrencyMinorUnits != null && !it.hasResolvedTax }

    internal fun saleBlock(paid: Boolean): SaleBlock? {
        if (currentSession.isDemoSession || isPaymentUnverifiedHold) return null
        if (isNetworkOffline && !isOfflineSalesCapabilityEnabled) return SaleBlock.OFFLINE_DISABLED
        SaleBlock.missingGrant(currentSession.permissions.orEmpty(), paid, isNetworkOffline)?.let { return it }
        if (isNetworkOffline) {
            if (checkingOfflineTender) return SaleBlock.OFFLINE_CHECKING
            val lease = activeOfflineSaleLease ?: return SaleBlock.OFFLINE_LEASE
            val tender = offlineTender?.takeIf { it.lease == lease } ?: return SaleBlock.OFFLINE_LEASE
            if (lease.actorId.value != currentSession.id || lease.currency != businessInfo.defaultCurrency ||
                lease.currencyMinorUnits != businessInfo.defaultCurrencyMinorUnits ||
                android.os.SystemClock.elapsedRealtime() >= tender.deadlineElapsed
            ) return SaleBlock.OFFLINE_LEASE
            if (selectedCustomerId != null && selectedCustomerId != lease.walkInCustomerId.value) {
                return SaleBlock.OFFLINE_CUSTOMER
            }
        }
        if (basket.isEmpty()) return null
        val total = basketNetTotalExact
        SaleBlock.invalidTotal(total, businessInfo.defaultCurrencyMinorUnits)?.let { return it }
        return if (isNetworkOffline) offlineTender?.blockFor(total, basket) else null
    }

    internal val canChooseCredit: Boolean
        get() = currentSession.canReadCustomers() && saleBlock(paid = false) == null

    internal val checkoutBlock: SaleBlock?
        get() = saleBlock(paid = true)?.takeUnless { canChooseCredit }

    internal fun cashFractionAdvice(lang: AppLanguage) = if (canChooseCredit) {
        lang.tr("اختر البيع الآجل أو عدّل السلة.", "Select credit sale or adjust the basket.")
    } else {
        lang.tr("عدّل السلة قبل قبض النقد.", "Adjust the basket before taking cash.")
    }

    internal val cashTotalFitsPrecision: Boolean
        get() = PaymentDecimalConsistency.fitsCashEntry(basketNetTotalExact, businessInfo.defaultCurrencyMinorUnits)

    internal val cashTotalExceedsLimit: Boolean
        get() = basketNetTotalExact > purchaseMoneyMax

    internal val cashTotalFitsEntry: Boolean
        get() = !cashTotalExceedsLimit && cashTotalFitsPrecision

    internal fun cashTotalLimitMessage(lang: AppLanguage) = lang.tr(
        "يتجاوز الإجمالي الحد الأقصى للدفع نقدًا.",
        "The total is too large for a cash payment."
    )

    val isCashCollectionUnrepresentable: Boolean
        get() = basket.isNotEmpty() && (!cashTotalFitsEntry || hasInvalidTender)

    val isCashSufficient: Boolean
        get() = basket.isNotEmpty() && !isCashCollectionUnrepresentable && cashTenderedExact >= basketNetTotalExact

    val isExactCashTendered: Boolean
        get() = isCashSufficient && cashTenderedExact.compareTo(basketNetTotalExact) == 0

    val selectedCustomer: Customer?
        get() = if (currentSession.canReadCustomers()) customers.firstOrNull { it.id == selectedCustomerId } else null

    val needsCustomerDecision: Boolean
        get() = selectedCustomerId != null && selectedCustomer == null &&
            selectedCustomerId != activeOfflineSaleLease?.walkInCustomerId?.value

    val stockUnitsToDeduct: Int
        get() = stockUnitsToDeductExact.toInt()

    val stockUnitsToDeductExact: BigDecimal
        get() = basket.fold(BigDecimal.ZERO) { total, item ->
            if (item.product.isStockTracked) total + item.quantity.multiply(item.product.normalizedConversionToBase())
            else total
        }

    val customLinesCount: Int
        get() = basket.count { !it.product.isStockTracked }

    val isCustomerBalanceKnown: Boolean
        get() = selectedCustomer?.let { it.balanceExact != null && !it.balanceIls.isNaN() } ?: false

    val isCreditSaleBlockedByUnknownBalance: Boolean
        get() = selectedCustomer?.let { it.creditLimitExact != null && !isCustomerBalanceKnown } ?: false

    val projectedCustomerBalanceIfCreditExact: BigDecimal?
        get() = if (!isCustomerBalanceKnown) null else selectedCustomer?.let { customer ->
            val bal = customer.balanceExact ?: return null
            bal.add(basketNetTotalExact)
        }

    val projectedCustomerBalanceIfCreditIls: Double?
        get() = projectedCustomerBalanceIfCreditExact?.toDouble()

    val wouldCreditExceedCustomerLimit: Boolean
        get() {
            if (!isCustomerBalanceKnown) return false
            val customer = selectedCustomer ?: return false
            val limitExact = customer.creditLimitExact ?: return false
            val projected = projectedCustomerBalanceIfCreditExact ?: return false
            return projected > limitExact
        }

    val creditCeilingExcessExact: BigDecimal
        get() {
            if (!isCustomerBalanceKnown) return BigDecimal.ZERO
            val customer = selectedCustomer ?: return BigDecimal.ZERO
            val limitExact = customer.creditLimitExact ?: return BigDecimal.ZERO
            val projected = projectedCustomerBalanceIfCreditExact ?: return BigDecimal.ZERO
            return if (projected > limitExact) projected.subtract(limitExact) else BigDecimal.ZERO
        }

    val creditCeilingExcessIls: Double
        get() = creditCeilingExcessExact.toDouble()

    internal fun saleRetryDeniedMessage(lang: AppLanguage) = lang.tr(
        "ليس لديك صلاحية إعادة إرسال هذا البيع. اطلب من المدير مراجعة صلاحياتك، ثم سجّل الدخول من جديد وتحقّق من حالة البيع. لا تكرّر البيع أو تقبض المبلغ مرة أخرى.",
        "You don’t have permission to retry this sale. Ask your manager to review your permissions, then sign back in and check the sale status. Do not repeat the sale or collect cash again."
    )

    internal fun saleLockMessage(lang: AppLanguage) = lang.tr(
        "المبيعات مقفلة. لا تقبض أي مبلغ. اطلب من المدير مراجعة المبيعات على هذا الجهاز.",
        "Sales are locked. Do not collect cash. Ask your manager to review sales on this device."
    )

    val checkoutErrorMessage: String?
        get() = language.tr(checkoutErrorAr ?: "", checkoutErrorEn ?: "").takeIf { it.isNotBlank() }

    // Defined Dates & Shift Boundaries
    val todayDate: String
        get() = WesternFormatters.currentDate()

    val todayInvoices: List<InvoiceRecord>
        get() = invoices.filter { it.timestamp.startsWith(todayDate) }

    val todaySalesTotalIls: Double
        get() = todayInvoices.fold(BigDecimal.ZERO) { acc, inv ->
            acc.add(BigDecimal(inv.netTotalIls.toString()))
        }.setScale(2, RoundingMode.HALF_UP).toDouble()

    val todayInvoiceCount: Int
        get() = todayInvoices.size

    val averageBasketIls: Double
        get() = if (todayInvoiceCount == 0) 0.0 else todaySalesTotalIls / todayInvoiceCount

    val totalExpensesIls: Double
        get() = expenses.filter { !it.reversed && it.currency == "ILS" }.fold(BigDecimal.ZERO) { acc, exp ->
            acc.add(exp.amountExact)
        }.setScale(2, RoundingMode.HALF_UP).toDouble()

    // Physical cash drawer reflects only net cash physically collected or disbursed in this shift
    val shiftCashSalesIls: Double
        get() = todayInvoices.fold(BigDecimal.ZERO) { acc, inv ->
            val netCash = max(0.0, inv.cashReceivedIls - inv.changeReturnedIls)
            acc.add(BigDecimal(netCash.toString()))
        }.setScale(2, RoundingMode.HALF_UP).toDouble()

    val shiftCustomerCollectionsIls: Double
        get() = customerTransactions
            .filter { it.date.startsWith(todayDate) && it.invoiceNumber == null && it.creditIls > 0.0 }
            .fold(BigDecimal.ZERO) { acc, tx -> acc.add(BigDecimal(tx.creditIls.toString())) }
            .setScale(2, RoundingMode.HALF_UP).toDouble()

    val canViewPurchaseHistory: Boolean
        get() = !isScopeInvalidated && currentSession.canReadBills()

    val hasCompletePurchaseHistory: Boolean
        get() = canViewPurchaseHistory && purchaseHistoryStatus == PurchaseHistoryStatus.COMPLETE

    val canRetryPurchaseHistory: Boolean
        get() = canViewPurchaseHistory && (purchaseHistoryStatus == PurchaseHistoryStatus.INCOMPLETE ||
            purchaseHistoryStatus == PurchaseHistoryStatus.FAILED)

    val shiftSupplierDisbursementsIls: Double
        get() {
            val fromBills = purchaseBills
                .filter { it.isPosted && it.date.startsWith(todayDate) && it.paidExact.signum() > 0 }
                .fold(BigDecimal.ZERO) { acc, bill -> acc.add(bill.paidExact) }
            val fromPayments = supplierPayments
                .filter { it.date.startsWith(todayDate) && it.amountIls > 0.0 }
                .fold(BigDecimal.ZERO) { acc, pay -> acc.add(BigDecimal(pay.amountIls.toString())) }
            return fromBills.add(fromPayments).setScale(2, RoundingMode.HALF_UP).toDouble()
        }

    val shiftExpensesIls: Double
        get() = expenses
            .filter { !it.reversed && it.currency == "ILS" && it.date.startsWith(todayDate) && it.amountExact.signum() > 0 }
            .fold(BigDecimal.ZERO) { acc, exp -> acc.add(exp.amountExact) }
            .setScale(2, RoundingMode.HALF_UP).toDouble()

    val historicalExpensesIls: Double
        get() = BigDecimal(totalExpensesIls.toString())
            .subtract(BigDecimal(shiftExpensesIls.toString()))
            .setScale(2, RoundingMode.HALF_UP)
            .toDouble()
            .coerceAtLeast(0.0)

    val shiftCreditSalesIls: Double
        get() = todayInvoices
            .fold(BigDecimal.ZERO) { acc, inv -> acc.add(BigDecimal(inv.remainingDebitIls.toString())) }
            .setScale(2, RoundingMode.HALF_UP)
            .toDouble()

    val drawerTotalCashIls: Double
        get() {
            val starting = BigDecimal(startingDrawerCashIls.toString())
            val salesCash = BigDecimal(shiftCashSalesIls.toString())
            val collections = BigDecimal(shiftCustomerCollectionsIls.toString())
            val disbursements = BigDecimal(shiftSupplierDisbursementsIls.toString())
            val exp = BigDecimal(shiftExpensesIls.toString())
            return starting.add(salesCash).add(collections).subtract(disbursements).subtract(exp)
                .setScale(2, RoundingMode.HALF_UP).toDouble()
        }

    val expectedBookCashIls: Double
        get() = drawerTotalCashIls

    val countedPhysicalCashIls: Double?
        get() {
            val sanitized = WesternFormatters.sanitizeWesternDigits(countedPhysicalCashText.trim())
            if (sanitized.isEmpty()) return null
            val parsed = sanitized.toDoubleOrNull() ?: return null
            return BigDecimal(parsed.toString()).setScale(2, RoundingMode.HALF_UP).toDouble()
        }

    val shiftCashVarianceIls: Double?
        get() {
            val counted = countedPhysicalCashIls ?: return null
            return BigDecimal(counted.toString())
                .subtract(BigDecimal(expectedBookCashIls.toString()))
                .setScale(2, RoundingMode.HALF_UP)
                .toDouble()
        }

    val isShiftClosed: Boolean
        get() {
            val snap = shiftCloseSuccessSnapshot
            if (snap != null) {
                val expectedDate = liveShiftSummary?.shiftDate ?: todayDate
                if (snap.shiftDate == expectedDate && snap.isShiftClosed) {
                    return true
                }
            }
            return isShiftClosedPreview
        }

    val shiftClosureTimestamp: String?
        get() {
            val snap = shiftCloseSuccessSnapshot
            if (snap != null) {
                val expectedDate = liveShiftSummary?.shiftDate ?: todayDate
                if (snap.shiftDate == expectedDate && snap.isShiftClosed) {
                    return snap.closedAt ?: snap.observedAt
                }
            }
            return shiftClosedTimestamp
        }

    val shiftObservationTimestamp: String?
        get() {
            val snap = shiftCloseSuccessSnapshot
            if (snap != null) {
                val expectedDate = liveShiftSummary?.shiftDate ?: todayDate
                if (snap.shiftDate == expectedDate) {
                    return snap.observedAt ?: snap.closedAt
                }
            }
            return shiftObservedTimestamp
        }

    val drawerCashSalesIls: Double get() = shiftCashSalesIls
    val totalCustomerCollectionsIls: Double get() = shiftCustomerCollectionsIls
    val totalSupplierDisbursementsIls: Double get() = shiftSupplierDisbursementsIls

    // A directory without authorized balances cannot establish an aggregate.
    private fun directoryTotal(values: List<BigDecimal?>, sign: Int): Double {
        if (values.any { it == null }) return Double.NaN // Legacy display-only unknown sentinel.
        return values.filterNotNull().filter { it.signum() == sign }
            .fold(BigDecimal.ZERO) { sum, value -> sum.add(value.abs()) }.toDouble()
    }
    private fun directoryTotalExact(values: List<BigDecimal?>, sign: Int): BigDecimal? {
        if (values.any { it == null }) return null
        return values.filterNotNull().filter { it.signum() == sign }
            .fold(BigDecimal.ZERO) { sum, value -> sum.add(value.abs()) }
    }
    val totalCustomerDebtsExact: BigDecimal?
        get() = if (customersHasMore) null else directoryTotalExact(customers.map { it.balanceExact }, 1)
    val totalCustomerAdvancesExact: BigDecimal?
        get() = if (customersHasMore) null else directoryTotalExact(customers.map { it.balanceExact }, -1)
    val totalSupplierPayablesExact: BigDecimal?
        get() = if (suppliersHasMore) null else directoryTotalExact(suppliers.map { it.balanceOwedExact }, 1)
    val totalSupplierAdvancesExact: BigDecimal?
        get() {
            if (suppliersHasMore) return null
            val effectiveAdvances = suppliers.map { s ->
                when {
                    s.advancesExact != null -> s.advancesExact
                    s.balanceOwedExact != null && s.balanceOwedExact < BigDecimal.ZERO -> s.balanceOwedExact.abs()
                    s.balanceOwedExact != null -> BigDecimal.ZERO
                    else -> null
                }
            }
            return directoryTotalExact(effectiveAdvances, 1)
        }
    val totalCustomerDebtsIls: Double get() = directoryTotal(customers.map { it.balanceExact }, 1)
    val totalCustomerAdvancesIls: Double get() = directoryTotal(customers.map { it.balanceExact }, -1)
    val totalSupplierPayablesIls: Double
        get() {
            if (suppliersHasMore) return Double.NaN
            return directoryTotal(suppliers.map { it.balanceOwedExact }, 1)
        }
    val totalSupplierAdvancesIls: Double
        get() {
            if (suppliersHasMore) return Double.NaN
            val effectiveAdvances = suppliers.map { s ->
                when {
                    s.advancesExact != null -> s.advancesExact
                    s.balanceOwedExact != null && s.balanceOwedExact < BigDecimal.ZERO -> s.balanceOwedExact.abs()
                    s.balanceOwedExact != null -> BigDecimal.ZERO
                    else -> null
                }
            }
            return directoryTotal(effectiveAdvances, 1)
        }

    val liveLowStockCount: Int?
        get() = if (currentSession.isDemoSession || isScopeInvalidated) null else liveHomeMetrics?.lowStockCount

    val lowStockProducts: List<Product>
        get() = products.filter { it.isLowStock }.sortedBy { it.stockCountExact }

    val isRootDestination: Boolean
        get() = currentScreen in ROOT_DESTINATIONS

    val isStoreOperationDestination: Boolean
        get() = currentScreen in STORE_OPERATION_DESTINATIONS

    val isAccountOrSettingsDestination: Boolean
        get() = currentScreen in ACCOUNT_SETTINGS_DESTINATIONS

    val isCheckoutFlowDestination: Boolean
        get() = currentScreen in CHECKOUT_FLOW_DESTINATIONS

    fun quantityInBasket(productId: String): Int =
        quantityInBasketExact(productId).toInt()

    fun quantityInBasketExact(productId: String): BigDecimal =
        basket.filter { it.product.id == productId }
            .fold(BigDecimal.ZERO) { acc, item -> acc.add(item.quantity) }

    val isDraftRecoveryActive: Boolean
        get() = activeRecoveryDraftId != null || isRecoveryStockCheckActive

    private fun hasValidScopedAvailabilityKey(): Boolean =
        !isScopeInvalidated &&
            warehouseAvailabilityScope != null &&
            (activeWarehouseScope == null || warehouseAvailabilityScope == activeWarehouseScope) &&
            warehouseAvailabilityScope.sessionId == currentSession.id &&
            warehouseAvailabilityScope.isDemoSession == currentSession.isDemoSession

    @Volatile
    private var cachedStockCalc: StockCalcCache? = null

    private fun basketStockSummary(): BasketStockSummary {
        val cached = cachedStockCalc
        if (cached != null &&
            cached.basket === basket &&
            cached.products === products &&
            cached.avail === warehouseAvailabilityByProduct &&
            cached.availScope == warehouseAvailabilityScope &&
            cached.activeScope == activeWarehouseScope &&
            cached.scopeInvalidated == isScopeInvalidated &&
            cached.sessionId == currentSession.id &&
            cached.isDemo == currentSession.isDemoSession &&
            cached.activeRecoveryDraftId == activeRecoveryDraftId &&
            cached.isRecoveryStockCheckActive == isRecoveryStockCheckActive
        ) {
            return cached.summary
        }
        val baseDemand = LinkedHashMap<String, BigDecimal>()
        val lineCounts = LinkedHashMap<String, Int>()
        val firstProductById = LinkedHashMap<String, Product>()
        for (item in basket) {
            val pid = item.product.id
            lineCounts[pid] = (lineCounts[pid] ?: 0) + 1
            firstProductById.putIfAbsent(pid, item.product)
            val conv = item.product.normalizedConversionToBase()
            baseDemand[pid] = (baseDemand[pid] ?: BigDecimal.ZERO).add(item.quantity.multiply(conv))
        }
        val recoveryActive = isDraftRecoveryActive
        val hasValidScope = hasValidScopedAvailabilityKey()
        val scopeMismatch = recoveryActive && !hasValidScope
        val insufficient = if (recoveryActive && hasValidScope && baseDemand.isNotEmpty()) {
            val bad = LinkedHashSet<String>()
            if (currentSession.isDemoSession) {
                val liveById = HashMap<String, Product>(baseDemand.size)
                for (p in products) {
                    if (p.id in baseDemand) liveById[p.id] = p
                }
                for ((pid, demand) in baseDemand) {
                    val liveProd = liveById[pid] ?: firstProductById[pid] ?: continue
                    if (liveProd.isStockTracked && demand > liveProd.stockCountExact) {
                        bad.add(pid)
                    }
                }
            } else {
                for ((pid, demand) in baseDemand) {
                    val avail = warehouseAvailabilityByProduct[pid]
                        ?: firstProductById[pid]?.let { ScopedProductAvailability(it.isStockTracked, it.stockCountExact) }
                        ?: continue
                    if (avail.isStockTracked && demand > avail.availableQuantityExact) {
                        bad.add(pid)
                    }
                }
            }
            bad
        } else {
            emptySet()
        }
        val computed = BasketStockSummary(
            baseDemandByProduct = baseDemand,
            lineCountByProduct = lineCounts,
            insufficientStockProductIds = insufficient,
            hasRecoveryScopeMismatch = scopeMismatch
        )
        cachedStockCalc = StockCalcCache(
            basket = basket,
            products = products,
            avail = warehouseAvailabilityByProduct,
            availScope = warehouseAvailabilityScope,
            activeScope = activeWarehouseScope,
            scopeInvalidated = isScopeInvalidated,
            sessionId = currentSession.id,
            isDemo = currentSession.isDemoSession,
            activeRecoveryDraftId = activeRecoveryDraftId,
            isRecoveryStockCheckActive = isRecoveryStockCheckActive,
            summary = computed
        )
        return computed
    }

    val basketBaseDemandByProduct: Map<String, BigDecimal>
        get() = basketStockSummary().baseDemandByProduct

    val basketLineCountByProduct: Map<String, Int>
        get() = basketStockSummary().lineCountByProduct

    val insufficientStockProductIds: Set<String>
        get() = basketStockSummary().insufficientStockProductIds

    val hasInsufficientBasketStock: Boolean
        get() = insufficientStockProductIds.isNotEmpty()

    val hasRecoveryScopeMismatch: Boolean
        get() = basketStockSummary().hasRecoveryScopeMismatch

    fun basketBaseDemandExact(productId: String): BigDecimal =
        basketBaseDemandByProduct[productId] ?: BigDecimal.ZERO

    internal fun otherBaseDemandForLine(line: BasketItem): BigDecimal {
        val conv = line.product.normalizedConversionToBase()
        return (basketBaseDemandExact(line.product.id) - line.quantity.multiply(conv))
            .coerceAtLeast(BigDecimal.ZERO)
    }

    internal fun remainingBaseForLine(line: BasketItem, availableBase: BigDecimal): BigDecimal =
        (availableBase - otherBaseDemandForLine(line)).coerceAtLeast(BigDecimal.ZERO)

    /**
     * Authoritative stock visibility/cap for [product] in the currently active scope and warehouse.
     * In demo sessions, reflects live catalog [products] stock; in authenticated sessions, prefers
     * retained exact-ID lookup availability when scope, session, generation, and warehouse match;
     * otherwise falls back safely to the [product]'s own tracked stock metadata.
     */
    fun scopedAvailabilityFor(product: Product): ScopedProductAvailability {
        if (currentSession.isDemoSession) {
            val liveProd = products.firstOrNull { it.id == product.id } ?: product
            return ScopedProductAvailability(
                isStockTracked = liveProd.isStockTracked,
                availableQuantityExact = liveProd.stockCountExact
            )
        }
        val retained = if (hasValidScopedAvailabilityKey()) {
            warehouseAvailabilityByProduct[product.id]
        } else {
            null
        }
        return retained ?: ScopedProductAvailability(
            isStockTracked = product.isStockTracked,
            availableQuantityExact = product.stockCountExact
        )
    }

    val isSupplierActionError: Boolean get() = supplierFeedback?.isError == true

    companion object {
        val ROOT_DESTINATIONS = setOf(
            TraderScreen.HOME,
            TraderScreen.PRODUCTS_CATALOG,
            TraderScreen.INVOICES_HISTORY,
            TraderScreen.PEOPLE
        )

        val STORE_OPERATION_DESTINATIONS = setOf(
            TraderScreen.PRODUCTS_CATALOG,
            TraderScreen.SUPPLIERS,
            TraderScreen.EXPENSES,
            TraderScreen.FINANCIAL_REPORTS
        )

        val ACCOUNT_SETTINGS_DESTINATIONS = setOf(
            TraderScreen.USER_PROFILE,
            TraderScreen.BUSINESS_SETTINGS
        )

        val CHECKOUT_FLOW_DESTINATIONS = setOf(
            TraderScreen.NEW_SALE,
            TraderScreen.INVOICE_REVIEW,
            TraderScreen.CASH_PAYMENT
        )

        fun normalizeForSearch(raw: String): String = ProductSearch.normalize(raw)
    }
}

data class ScopedWarehouseAvailabilityKey(
    val companyId: String?,
    val actorId: String?,
    val deviceId: String?,
    val generation: Long?,
    val sessionId: String,
    val isDemoSession: Boolean,
    val warehouseId: String?
)

data class ScopedProductAvailability(
    val isStockTracked: Boolean,
    val availableQuantityExact: BigDecimal
)

// A product-level action cannot choose between lines, even with the same unit and price.
internal fun List<BasketItem>.singleCatalogLine(catalog: Product): BasketItem? {
    if (catalog.id.isBlank() || catalog.conversionToBaseExact.signum() <= 0) return null
    val line = singleOrNull { it.product.id == catalog.id } ?: return null
    val unit = line.product
    if (unit.productUnitId != catalog.productUnitId ||
        unit.conversionToBaseExact.compareTo(catalog.conversionToBaseExact) != 0) return null
    // Legacy demo products have no unit ID. Require matching labels in both languages.
    if (catalog.productUnitId.isNullOrBlank() &&
        (unit.unitAr != catalog.unitAr || unit.unitEn != catalog.unitEn ||
            (unit.unitAr.isBlank() && unit.unitEn.isBlank()))) return null
    return line
}

internal fun Product.normalizedConversionToBase(): BigDecimal =
    conversionToBaseExact.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE

internal fun Product.isPackagedUnit(): Boolean =
    normalizedConversionToBase().compareTo(BigDecimal.ONE) != 0

internal fun Product.withScopedAvailability(availability: ScopedProductAvailability): Product =
    copy(
        isStockTracked = availability.isStockTracked,
        stockCountExact = availability.availableQuantityExact,
        stockCount = availability.availableQuantityExact.toInt()
    )

internal fun isValidPositiveQuantityScaleAndMagnitude(normalizedQty: BigDecimal): Boolean =
    normalizedQty > BigDecimal.ZERO &&
        normalizedQty.scale() <= 6 &&
        normalizedQty <= com.example.data.mobile.contract.PositiveDecimalQuantity.MAX_MAGNITUDE

internal fun isValidPositiveLineQuantity(normalizedQty: BigDecimal, isPackagedUnit: Boolean): Boolean =
    isValidPositiveQuantityScaleAndMagnitude(normalizedQty) &&
        (!isPackagedUnit || normalizedQty.scale() <= 0)

internal fun formatQuantityWithUnit(quantity: BigDecimal, product: Product, lang: AppLanguage): String {
    return quantityWithUnitLabel(quantity, product.unit(lang))
}

internal fun quantityWithUnitLabel(quantity: BigDecimal, unit: String): String {
    val amount = WesternFormatters.formatQuantity(quantity)
    val label = unit.trim()
    return when {
        label.isEmpty() -> amount
        label.any(Char::isDigit) -> "$amount × $label"
        else -> "$amount $label"
    }
}

/**
 * Computes the maximum valid quantity in line units for [availableBase] base-unit stock.
 * Base units (conversion == 1) allow fractional quantities up to 6 decimal places;
 * packaged units (conversion != 1) allow whole packages only.
 */
fun maxUnitQuantityForBaseStock(
    availableBase: BigDecimal,
    unitConversionToBase: BigDecimal
): BigDecimal {
    val conv = unitConversionToBase.takeIf { it > BigDecimal.ZERO } ?: BigDecimal.ONE
    val nonNegativeBase = availableBase.coerceAtLeast(BigDecimal.ZERO)
    return if (conv.compareTo(BigDecimal.ONE) == 0) {
        nonNegativeBase.setScale(6, RoundingMode.DOWN).stripTrailingZeros()
    } else {
        nonNegativeBase.divideToIntegralValue(conv).stripTrailingZeros()
    }
}

/**
 * Checks whether [availabilityScope] still matches [liveScope].
 * When [liveScope.companyId] is null (e.g. repository without an auth scope provider),
 * companyId is not treated as mismatched against a batch-stamped companyId.
 */
fun matchesWarehouseScope(
    availabilityScope: ScopedWarehouseAvailabilityKey?,
    liveScope: ScopedWarehouseAvailabilityKey
): Boolean {
    if (availabilityScope == null) return false
    val companyMatches = liveScope.companyId == null || availabilityScope.companyId == liveScope.companyId
    return companyMatches &&
        availabilityScope.actorId == liveScope.actorId &&
        availabilityScope.deviceId == liveScope.deviceId &&
        availabilityScope.generation == liveScope.generation &&
        availabilityScope.sessionId == liveScope.sessionId &&
        availabilityScope.isDemoSession == liveScope.isDemoSession &&
        availabilityScope.warehouseId == liveScope.warehouseId
}

private data class BasketStockSummary(
    val baseDemandByProduct: Map<String, BigDecimal>,
    val lineCountByProduct: Map<String, Int>,
    val insufficientStockProductIds: Set<String>,
    val hasRecoveryScopeMismatch: Boolean
)

private class StockCalcCache(
    val basket: List<BasketItem>,
    val products: List<Product>,
    val avail: Map<String, ScopedProductAvailability>,
    val availScope: ScopedWarehouseAvailabilityKey?,
    val activeScope: ScopedWarehouseAvailabilityKey?,
    val scopeInvalidated: Boolean,
    val sessionId: String,
    val isDemo: Boolean,
    val activeRecoveryDraftId: String?,
    val isRecoveryStockCheckActive: Boolean,
    val summary: BasketStockSummary
)


package com.example.viewmodel

import android.os.SystemClock
import com.example.data.PurchaseHistoryStatus
import com.example.ui.navigation.TraderNavigationPolicy
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.ui.navigation.canVerifyPayment
import com.example.ui.navigation.canOpen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.CurrentAuthScope
import com.example.viewmodel.CountFeedback.Outcome
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.data.HeldSaleRetry
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.PartyPage
import com.example.data.TraderRepository
import com.example.data.cashCountNotes
import com.example.data.CatalogCreation
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.ProductionTraderRepository
import com.example.model.CatalogDraft
import com.example.model.ProductEditSnapshot
import com.example.data.mobile.contract.ContractConstants
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.data.mobile.merchantread.LiveHomeMetrics
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductLookupBatchResult
import com.example.data.mobile.readclient.ProductPackagingUnit
import com.example.data.mobile.readclient.http.HttpTransportException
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
import com.example.model.withStableLineIds
import com.example.model.PaymentAllocationInput
import com.example.model.SettlementTarget
import com.example.model.SettlementTargetsResponse
import com.example.model.StockMovement
import com.example.model.Supplier
import com.example.model.SupplierBalance
import com.example.model.SupplierPayment
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBidiUtils
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import kotlin.math.floor
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

class TraderViewModelFactory(
    private val repository: TraderRepository,
    private val initialLanguage: AppLanguage = AppLanguage.AR,
    private val onLanguageChanged: (AppLanguage) -> Unit = {}
) : androidx.lifecycle.ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        return TraderViewModel(repository, initialLanguage, onLanguageChanged) as T
    }
}

class TraderViewModel(
    private val repository: TraderRepository = OfflineDemoTraderRepository(),
    initialLanguage: AppLanguage = AppLanguage.AR,
    private val onLanguageChanged: (AppLanguage) -> Unit = {}
) : ViewModel() {

    private val productionRepository = repository as? ProductionTraderRepository
    private val reportsDenied get() = productionRepository?.reportAccess?.value?.denied == true
    private val customersDenied get() = productionRepository?.customerDirectoryAccess?.value?.denied == true
    private val suppliersDenied get() = productionRepository?.supplierDirectoryAccess?.value?.denied == true
    internal val billReader: (suspend (PurchaseBill) -> PurchaseBill)? = productionRepository?.let { it::readBillDetail }
    internal val receiptSession = productionRepository?.let { ReceiptSession(viewModelScope, it::receiptProduct, it::receiptHistory) }
    private val recoverSales = productionRepository?.takeIf { it.supportsSaleRecovery }
    private val initialSession = repository.getCurrentSession()
    private val initialProducts = repository.getProducts()

    private val _uiState = MutableStateFlow(
        TraderUiState(
            language = initialLanguage,
            products = initialProducts,
            stockMovements = repository.getStockMovements(),
            invoices = repository.getInvoices(),
            customers = if (initialSession.canReadCustomers()) repository.getCustomers() else emptyList(),
            customerTransactions = if (initialSession.canReadCustomers()) repository.getCustomerTransactions() else emptyList(),
            suppliers = if (productionRepository == null || initialSession.canManageSuppliers()) repository.getSuppliers() else emptyList(),
            purchaseHistoryStatus = productionRepository?.purchaseHistoryStatus?.value ?: PurchaseHistoryStatus.COMPLETE,
            purchaseBills = repository.getPurchaseBills(),
            supplierPayments = repository.getSupplierPayments(),
            expenses = repository.getExpenses(),
            currentSession = initialSession,
            availableUsers = if (initialSession.isDemoSession) SampleCatalog.demoStaff else listOf(initialSession),
            businessInfo = repository.getBusinessInfo(),
            savedDrafts = if (initialSession.isDemoSession) SampleCatalog.initialSaleDrafts(initialProducts) else emptyList(),
            saleTaxOptions = productionRepository?.bootstrapTaxes.orEmpty(),
            draftExpenseOperationId = repository.getDraftOperationId("expense"),
            expenseDenialRevision = productionRepository?.expenseDenialRevision?.value ?: 0,
            expenseRecovery = if (initialSession.canRecordExpense() && repository.isDraftRecovering("expense")) {
                ExpenseRecovery.Check
            } else null,
            draftStockAdjustOperationId = repository.getDraftOperationId("inventory.adjustment"),
            draftPurchaseOperationId = repository.getDraftOperationId("purchase"),
            restrictedPurchasePending = initialSession.canManageSuppliers() &&
                !initialSession.canRecordPurchase() && repository.needsPurchaseRecovery(),
            draftSupplierPaymentOperationId = repository.getDraftOperationId("supplier_payment"),
            draftCustomerPaymentOperationId = repository.getDraftOperationId("customer_payment"),
            activeCustomerPaymentDraft = repository.getActiveDraftPayload("customer_payment"),
            isCustomerPaymentRecovering = repository.isDraftRecovering("customer_payment"),
            activeSupplierPaymentDraft = repository.getActiveDraftPayload("supplier_payment"),
            isSupplierPaymentRecovering = repository.isDraftRecovering("supplier_payment"),
            draftCustomerCreateOperationId = repository.getDraftOperationId("customer_create"),
            customerCreationDenied = productionRepository?.customerCreationDenied == true,
            draftSupplierCreateOperationId = repository.getDraftOperationId("supplier_create"),
            draftGrnOperationId = if (productionRepository == null) repository.getDraftOperationId("goods_receipt_note")
                else java.util.UUID.randomUUID().toString(),
            reportAccessDenied = reportsDenied,
            liveShiftSummary = repository.shiftSummaryFlow.value
                ?.takeIf { !reportsDenied && initialSession.canViewReports() }
                ?.let(com.example.data.mobile.merchantread.MerchantReadAdapter::toLiveShiftSummary),
            draftShiftCloseOperationId = repository.getDraftOperationId("shift_close"),
            activeShiftCloseDraft = repository.getActiveDraftPayload("shift_close"),
            isShiftCloseRecovering = repository.isDraftRecovering("shift_close"),
            shiftCloseCountedCashInput = repository.getActiveDraftPayload("shift_close")?.properties?.get("counted_cash")?.asString() ?: "",
            shiftCloseNotesInput = repository.getActiveDraftPayload("shift_close")?.properties?.get("notes")?.asString() ?: "",
            shiftCloseSuccessSnapshot = repository.getLatestCompletedShiftClose(),
            shiftClosedTimestamp = repository.getLatestCompletedShiftClose()?.takeIf { it.isShiftClosed }?.effectiveTimestamp,
            isPaymentUnverifiedHold = recoverSales != null,
            isSubmittingSale = recoverSales != null,
            productsHasMore = repository.productsHasMoreFlow.value,
            customersHasMore = initialSession.canReadCustomers() && repository.customersHasMoreFlow.value,
            suppliersHasMore = repository.suppliersHasMoreFlow.value
        )
    )
    val uiState: StateFlow<TraderUiState> = _uiState.asStateFlow()

    init {
        _uiState.update { state ->
            state.copy(activeWarehouseScope = buildWarehouseScopeKey(state.currentSession))
        }
        if (recoverSales != null) {
            viewModelScope.launch { restoreSaleHold(recoverSales) }
        } else {
            repository.getInvoices().firstOrNull {
                it.clientEventId != null && !isInvoiceCanonicallyConfirmed(it, it.clientEventId)
            }?.let { showHeldSale(it) }
        }
        viewModelScope.launch {
            repository.productsFlow.collect { list ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        products = list,
                        selectedProductForDetail = current.selectedProductForDetail?.let { sel ->
                            list.firstOrNull { it.id == sel.id } ?: sel
                        }
                    )
                }
            }
        }
        observeDirectoryAccess()
        observePartyBalances()
        viewModelScope.launch {
            repository.customersFlow.collect { emitted ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    if (!current.currentSession.canReadCustomers() || customersDenied) return@update current
                    val list = productionRepository?.getCustomers() ?: emitted
                    current.copy(
                        customers = list,
                        customerSearchResults = current.customerSearchResults?.map { hit ->
                            val fresh = list.firstOrNull { it.id == hit.id }
                            if (productionRepository == null || fresh == null) hit
                            else hit.copy(balanceExact = fresh.balanceExact)
                        },
                        selectedCustomerForDetail = current.selectedCustomerForDetail?.afterDirectoryRead(list)
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.suppliersFlow.collect { emitted ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    if (suppliersDenied || (productionRepository != null && !current.currentSession.canManageSuppliers())) return@update current
                    val list = productionRepository?.getSuppliers() ?: emitted
                    current.copy(
                        suppliers = list,
                        supplierSearchResults = current.supplierSearchResults?.map { hit ->
                            val fresh = list.firstOrNull { it.id == hit.id }
                            if (productionRepository == null || fresh == null) hit
                            else hit.copy(balanceOwedExact = fresh.balanceOwedExact, advancesExact = fresh.advancesExact)
                        },
                        selectedSupplierForDetail = current.selectedSupplierForDetail?.let { sel ->
                            list.firstOrNull { it.id == sel.id } ?: sel
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.suppliersHasMoreFlow.collect { hasMore ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(suppliersHasMore = hasMore) }
            }
        }
        viewModelScope.launch {
            repository.productsHasMoreFlow.collect { hasMore ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(productsHasMore = hasMore) }
            }
        }
        viewModelScope.launch {
            repository.customersHasMoreFlow.collect { hasMore ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(customersHasMore = current.currentSession.canReadCustomers() && hasMore) }
            }
        }
        viewModelScope.launch {
            repository.purchasesFlow.collect { syncPurchaseHistory() }
        }
        productionRepository?.let { live ->
            viewModelScope.launch {
                live.purchaseHistoryStatus.collect { syncPurchaseHistory() }
            }
            observeExpenseAccess(live)
        }
        viewModelScope.launch {
            repository.expensesFlow.collect { list ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(expenses = list) }
            }
        }
        viewModelScope.launch {
            repository.invoicesFlow.collect { list ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        invoices = current.visibleInvoices(list),
                        activeReceipt = current.activeReceipt?.let { ar ->
                            val updated = list.firstOrNull {
                                it.id == ar.id || (!ar.clientEventId.isNullOrBlank() && it.clientEventId == ar.clientEventId)
                            } ?: ar
                            updated.takeIf { !current.invoiceAccessDenied || !it.isServerInvoice ||
                                current.isNewlyCompletedSale || current.isPaymentUnverifiedHold }
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.stockMovementsFlow.collect { list ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(stockMovements = list) }
            }
        }
        viewModelScope.launch {
            repository.customerTransactionsFlow.collect { list ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> if (current.currentSession.canReadCustomers()) current.copy(customerTransactions = list) else current }
            }
        }
        viewModelScope.launch {
            repository.supplierPaymentsFlow.collect { list ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(supplierPayments = list) }
            }
        }

    }

    private var printJob: Job? = null
    private var bannerJob: Job? = null
    private var supplierDetailJob: Job? = null
    private var customerDetailJob: Job? = null
    private var customerDetailGeneration = 0L
    private var customerStatementJob: Job? = null
    private var customerStatementGeneration = 0L
    private var productHistoryJob: Job? = null
    private var productHistoryGeneration = 0L
    private var receiptExportJob: Job? = null
    private var invoiceDetailGeneration = 0L
    private var invoiceAccessGeneration = 0L
    private var resumeDraftJob: Job? = null
    private var resumeDraftGeneration = 0L
    private var customItemCounter = 1

    private fun TraderUiState.visibleInvoices(rows: List<InvoiceRecord>): List<InvoiceRecord> =
        if (invoiceAccessDenied) rows.filterNot { it.isServerInvoice } else rows

    private fun LiveHomeMetrics.withoutInvoices() =
        copy(recentInvoices = emptyList(), salesTodayCount = null, salesTodayTotal = null)

    // Invalidate the whole read grant, even if the user has backed out of the receipt.
    // Only a first page started after this denial may restore history.
    private fun denyInvoiceAccess(deniedDetail: String? = null) {
        invoiceAccessGeneration++
        invoiceDetailGeneration++
        _uiState.update { current ->
            val keepReceipt = current.isPaymentUnverifiedHold || current.activeReceipt?.isServerInvoice == false ||
                (current.isNewlyCompletedSale && current.activeReceipt?.serverInvoiceUlid != deniedDetail)
            current.copy(
                invoiceAccessDenied = true,
                readStatus = current.readStatus + (TraderScreen.INVOICES_HISTORY to ReadStatus.FAILED),
                invoices = current.invoices.filterNot { it.isServerInvoice },
                liveHomeMetrics = current.liveHomeMetrics?.withoutInvoices(),
                invoicePageFailed = false,
                liveInvoicesHasMore = false,
                isLiveInvoicesLoading = false,
                activeReceipt = current.activeReceipt.takeIf { keepReceipt },
                selectedInvoiceDetail = null,
                isLoadingInvoiceDetail = false,
                lastSharedReceiptText = null,
                receiptShareCount = 0,
                receiptCopyCount = 0
            )
        }
    }

    private fun ensureActiveScope(): Boolean {
        if (repository.isScopeActive()) return true
        invalidateForInactiveScope()
        return false
    }

    // Read both current values on either emission so a queued event cannot restore stale bills.
    private fun syncPurchaseHistory() {
        if (!ensureActiveScope()) return
        _uiState.update { state ->
            if (!state.canViewPurchaseHistory) state else state.copy(
                purchaseHistoryStatus = productionRepository?.purchaseHistoryStatus?.value ?: PurchaseHistoryStatus.COMPLETE,
                purchaseBills = repository.purchasesFlow.value
            )
        }
    }

    private var purchaseRefreshJob: Job? = null

    fun retryPurchaseHistory() = loadPurchaseHistory(retry = true)

    private fun loadPurchaseHistory(retry: Boolean) {
        val live = productionRepository ?: return
        if (!ensureActiveScope() || purchaseRefreshJob?.isActive == true) return
        val state = _uiState.value
        if (!state.canViewPurchaseHistory) return
        if (retry && !state.canRetryPurchaseHistory) return
        if (!retry && live.purchaseHistoryStatus.value != PurchaseHistoryStatus.LOADING) return
        purchaseRefreshJob = viewModelScope.launch {
            try {
                live.refreshPurchases()
                syncPurchaseHistory()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (ensureActiveScope()) _uiState.update { it.copy(purchaseHistoryStatus = PurchaseHistoryStatus.FAILED) }
            }
        }
    }

    private fun invalidateForInactiveScope() {
        catalogForm = CatalogForm()
        purchaseRefreshJob?.cancel()
        productSearchJob?.cancel()
        productSearchGeneration++
        customerSearchJob?.cancel()
        customerSearchGeneration++
        supplierSearchJob?.cancel()
        supplierSearchGeneration++
        customerStatementJob?.cancel()
        customerStatementGeneration++
        supplierDetailJob?.cancel()
        customerDetailJob?.cancel()
        customerDetailGeneration++
        productHistoryJob?.cancel()
        productHistoryGeneration++
        invoiceDetailGeneration++
        customerSettlementJob?.cancel()
        customerSettlementGeneration++
        supplierSettlementJob?.cancel()
        supplierSettlementGeneration++
        resumeDraftJob?.cancel()
        resumeDraftJob = null
        resumeDraftGeneration++
        _uiState.update { state ->
            state.copy(
                isScopeInvalidated = true,
                heldSaleRetry = null,
                isSaleQueueLocked = false,
                isSaleRetryDenied = false,
                isCustomItemDialogOpen = false,
                activeWarehouseScope = null,
                warehouseAvailabilityScope = null,
                warehouseAvailabilityByProduct = emptyMap(),
                liveHomeMetrics = null,
                liveTreasurySummary = null,
                liveShiftSummary = null,
                shiftCloseReview = null,
                shiftCloseSuccessSnapshot = null,
                shiftClosedTimestamp = null,
                shiftObservedTimestamp = null,
                isShiftClosedPreview = false,
                isShiftCloseDialogOpen = false,
                isShiftCloseSubmitting = false,
                activeShiftCloseDraft = null,
                countFeedback = null,
                shiftCloseError = null,
                shiftCloseCountedCashInput = "",
                shiftCloseNotesInput = "",
                countedPhysicalCashText = "",
                products = emptyList(),
                stockMovements = emptyList(),
                customers = emptyList(),
                customerTransactions = emptyList(),
                suppliers = emptyList(),
                purchaseBills = emptyList(),
                supplierPayments = emptyList(),
                expenses = emptyList(),
                expenseShopToday = null,
                lastExpenseActionMessageAr = null,
                lastExpenseActionMessageEn = null,
                isExpenseActionError = false,
                serverExpenseCategories = emptyList(),
                expenseCategoryStatus = null,
                invoices = emptyList(),
                basket = emptyList(),
                savedDrafts = emptyList(),
                isResumingDraft = false,
                resumingDraftId = null,
                resumingGeneration = null,
                activeRecoveryDraftId = null,
                isRecoveryStockCheckActive = false,
                saleSessionId = state.saleSessionId + 1,
                discountPreset = DiscountPreset.NONE,
                customDiscountText = "",
                customerNote = "",
                cashInputText = "",
                isSubmittingSale = false,
                isActionBusy = false,
                isPaymentUnverifiedHold = false,
                checkoutErrorAr = null,
                checkoutErrorEn = null,
                saleTaxOptions = emptyList(),
                activeOfflineSaleLease = null,
                offlineTender = null,
                checkingOfflineTender = false,
                offlineQueue = null,
                offlineQueueUnavailable = false,
                isOfflineSyncing = false,
                offlineSyncFailed = false,
                offlineConfirmedCount = 0,
                selectedCustomerId = null,
                selectedProductForDetail = null,
                selectedProductHistory = null,
                isLoadingProductHistory = false,
                productHistoryError = null,
                selectedCustomerForDetail = null,
                selectedCustomerStatement = null,
                isLoadingCustomerStatement = false,
                customerStatementError = null,
                selectedSupplierForDetail = null,
                activeReceipt = null,
                selectedInvoiceDetail = null,
                isLoadingInvoiceDetail = false,
                lastSharedReceiptText = null,
                receiptShareCount = 0,
                receiptCopyCount = 0,
                pendingAction = null,
                isQuickActionOpen = false,
                isPaymentCollectionDialogOpen = false,
                isCustomerPaymentSubmitting = false,
                customerPaymentCheck = null,
                customerBalanceMessageId = null,
                lastCustomerPaymentMessageAr = null,
                lastCustomerPaymentMessageEn = null,
                customerPaymentError = null,
                isSupplierPaymentSubmitting = false,
                supplierPaymentCheck = null,
                supplierPaymentError = null,
                supplierFeedback = null,
                isAddCustomerDialogOpen = false,
                customerCreateFormId = UUID.randomUUID().toString(),
                activeCustomerCreateDraft = null,
                isCustomerCreateRecovering = false,
                isAddExpenseDialogOpen = false,
                purchaseFormId = UUID.randomUUID().toString(),
                purchaseFormSupplierId = null,
                submittingPurchaseFormId = null,
                restrictedPurchasePending = false,
                purchaseRecoveryRequired = false,
                recoveredPurchase = null,
                purchaseReview = null,
                isReceivePurchaseDialogOpen = false,
                productSearchQuery = "",
                productSearchResults = null,
                isSearchingProducts = false,
                productSearchError = null,
                customerSearchQuery = "",
                customerSearchNextCursor = null,
                customerSearchHasMore = false,
                isLoadingMoreCustomers = false,
                customerSearchResults = null,
                isSearchingCustomers = false,
                customerSearchError = null,
                supplierSearchQuery = "",
                supplierSearchHasMore = false,
                supplierSearchResults = null,
                isSearchingSuppliers = false,
                supplierSearchError = null,
                customerSettlementTargets = emptyList(),
                isLoadingCustomerSettlementTargets = false,
                customerSettlementTargetsError = null,
                customerSettlementTargetsHasMore = false,
                customerSettlementTargetsNextCursor = null,
                supplierSettlementTargets = emptyList(),
                isLoadingSupplierSettlementTargets = false,
                supplierSettlementTargetsError = null,
                supplierSettlementTargetsHasMore = false,
                supplierSettlementTargetsNextCursor = null
            )
        }
    }

    private fun mapSafeDetailReadError(ex: Throwable?, subjectAr: String, subjectEn: String): String {
        val raw = ex?.message.orEmpty()
        return when {
            ex is NoSuchElementException ->
                "تعذر العثور على $subjectAr على الخادم | Not found: $subjectEn is unavailable"
            ex is SecurityException && (raw.startsWith("Forbidden:", ignoreCase = true) || raw.contains("403")) ->
                "غير مصرح: لا تملك صلاحية عرض $subjectAr | Permission denied: insufficient access to view $subjectEn"
            ex is SecurityException ->
                "انتهت صلاحية الجلسة أو يلزم إعادة الدخول لعرض $subjectAr | Authentication expired or revoked while loading $subjectEn"
            ex is java.io.IOException ->
                "تعذر الاتصال بالخادم أثناء تحميل $subjectAr | Network error while loading $subjectEn"
            else ->
                "تعذر تحميل $subjectAr. يرجى المحاولة مرة أخرى. | Failed to load $subjectEn. Please try again."
        }
    }

    private fun syncProductsAndInventory() {
        val updatedProducts = repository.getProducts()
        _uiState.update { current ->
            current.copy(
                products = updatedProducts,
                stockMovements = repository.getStockMovements(),
                selectedProductForDetail = current.selectedProductForDetail?.let { sel ->
                    updatedProducts.firstOrNull { it.id == sel.id } ?: sel
                }
            )
        }
    }

    // A selected account or earlier hit can outlive the corresponding directory page.
    // Accepted changes replace amounts only, including explicit nulls. No party is added here.
    private fun observePartyBalances() {
        val live = productionRepository ?: return
        viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            live.collectCustomerBalances { revision, changes ->
                if (!live.isScopeActive()) return@collectCustomerBalances
                fun refresh(row: Customer) = if (row.id in changes) row.copy(balanceExact = changes[row.id]) else row
                _uiState.update { state ->
                    if (state.customerDirectoryRevision != revision || !state.currentSession.canReadCustomers()) return@update state
                    val retire = state.customerBalanceMessageId?.let { it in changes && changes[it] == null } == true
                    state.copy(
                        customers = state.customers.map(::refresh),
                        selectedCustomerForDetail = state.selectedCustomerForDetail?.let(::refresh),
                        customerSearchResults = state.customerSearchResults?.map(::refresh),
                        customerBalanceMessageId = state.customerBalanceMessageId.takeUnless { retire },
                        lastCustomerPaymentMessageAr = state.lastCustomerPaymentMessageAr.takeUnless { retire },
                        lastCustomerPaymentMessageEn = state.lastCustomerPaymentMessageEn.takeUnless { retire }
                    )
                }
            }
        }
        viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            live.collectSupplierBalances { revision, changes ->
                if (!live.isScopeActive()) return@collectSupplierBalances
                fun refresh(row: Supplier) = if (row.id in changes) row.withBalance(changes[row.id]) else row
                _uiState.update { state ->
                    if (state.supplierDirectoryRevision != revision || !state.currentSession.canManageSuppliers()) return@update state
                    state.copy(
                        suppliers = state.suppliers.map(::refresh),
                        selectedSupplierForDetail = state.selectedSupplierForDetail?.let(::refresh),
                        supplierSearchResults = state.supplierSearchResults?.map(::refresh),
                        supplierFeedback = state.supplierFeedback?.takeUnless { notice ->
                            notice.includesBalance && notice.supplierId?.let { it in changes && changes[it]?.net == null } == true
                        }
                    )
                }
            }
        }
    }

    private fun observeDirectoryAccess() {
        val live = productionRepository ?: return
        viewModelScope.launch {
            live.customerDirectoryAccess.collect {
                val access = live.customerDirectoryAccess.value
                if (access.revision == 0L || !ensureActiveScope()) return@collect
                if (access.revision == _uiState.value.customerDirectoryRevision) {
                    // A successful read may publish rows before lifting the denial at this revision.
                    if (!access.denied) syncCustomers()
                    return@collect
                }
                customerDetailGeneration++
                customerDetailJob?.cancel()
                customerStatementJob?.cancel()
                customerStatementGeneration++
                resetCustomerSettlementTargets()
                _uiState.update { state ->
                    // Preserve a draft's customer ID. A missing row requires an explicit decision,
                    // never a silent fallback to a walk-in sale.
                    state.copy(
                        customerDirectoryRevision = access.revision,
                        customerSearchError = state.customerSearchError ?: "Search unavailable".takeIf { state.customerSearchQuery.isNotBlank() },
                        customers = if (access.denied || !state.currentSession.canReadCustomers()) emptyList() else live.getCustomers(),
                        customerPaymentCheck = null,
                        customerBalanceMessageId = null,
                        lastCustomerPaymentMessageAr = null, lastCustomerPaymentMessageEn = null,
                        customerSearchResults = null, customerSearchNextCursor = null,
                        customerSearchHasMore = false, isLoadingMoreCustomers = false,
                        isSearchingCustomers = false, selectedCustomerForDetail = null,
                        selectedCustomerStatement = null, isLoadingCustomerStatement = false,
                        isPaymentCollectionDialogOpen = false,
                        screenHistory = state.screenHistory.filterNot { it == TraderScreen.CUSTOMER_DETAIL },
                        currentScreen = if (state.currentScreen == TraderScreen.CUSTOMER_DETAIL)
                            TraderScreen.CUSTOMERS else state.currentScreen,
                        readStatus = state.readStatus + (TraderScreen.CUSTOMERS to ReadStatus.FAILED)
                    )
                }
            }
        }
        viewModelScope.launch {
            live.supplierDirectoryAccess.collect {
                val access = live.supplierDirectoryAccess.value
                if (access.revision == 0L || !ensureActiveScope()) return@collect
                if (access.revision == _uiState.value.supplierDirectoryRevision) {
                    if (!access.denied) _uiState.update { state ->
                        if (!state.currentSession.canManageSuppliers() || suppliersDenied) state
                        else state.copy(suppliers = live.getSuppliers())
                    }
                    return@collect
                }
                supplierDetailJob?.cancel()
                resetSupplierSettlementTargets()
                _uiState.update { state ->
                    state.copy(
                        supplierDirectoryRevision = access.revision,
                        supplierSearchError = state.supplierSearchError ?: "Search unavailable".takeIf { state.supplierSearchQuery.isNotBlank() },
                        supplierPaymentCheck = null, supplierFeedback = null,
                        suppliers = if (access.denied || !state.currentSession.canManageSuppliers()) emptyList() else live.getSuppliers(),
                        supplierSearchResults = null, supplierSearchHasMore = false,
                        isSearchingSuppliers = false, selectedSupplierForDetail = null,
                        purchaseFormSupplierId = null,
                        screenHistory = state.screenHistory.filterNot { it == TraderScreen.SUPPLIER_DETAIL },
                        currentScreen = if (state.currentScreen == TraderScreen.SUPPLIER_DETAIL)
                            TraderScreen.SUPPLIERS else state.currentScreen,
                        readStatus = state.readStatus + (TraderScreen.SUPPLIERS to ReadStatus.FAILED)
                    )
                }
            }
        }
    }

    // List responses have no balance. They cannot invalidate a fresher detail or payment confirmation.
    private fun Customer.afterDirectoryRead(rows: List<Customer>): Customer {
        val match = rows.firstOrNull { it.id == id } ?: return this
        return if (match.isDetailLoaded || (!isDetailLoaded && balanceExact == null)) match else copy(
            nameAr = match.nameAr, nameEn = match.nameEn, phone = match.phone, code = match.code,
            isWalkIn = match.isWalkIn
        )
    }

    private fun syncCustomers() {
        if (customersDenied || !_uiState.value.currentSession.canReadCustomers()) return
        val updatedCustomers = repository.getCustomers()
        _uiState.update { current ->
            current.copy(
                customers = updatedCustomers,
                customerTransactions = repository.getCustomerTransactions(),
                selectedCustomerForDetail = current.selectedCustomerForDetail?.afterDirectoryRead(updatedCustomers)
            )
        }
    }

    private fun syncSuppliersAndPurchases() {
        val updatedSuppliers = if (suppliersDenied || (productionRepository != null &&
                !_uiState.value.currentSession.canManageSuppliers())) emptyList() else repository.getSuppliers()
        _uiState.update { current ->
            current.copy(
                suppliers = updatedSuppliers,
                purchaseBills = repository.getPurchaseBills(),
                supplierPayments = repository.getSupplierPayments(),
                selectedSupplierForDetail = current.selectedSupplierForDetail?.let { sel ->
                    updatedSuppliers.firstOrNull { it.id == sel.id } ?: sel
                }
            )
        }
    }

    private fun observeExpenseAccess(live: ProductionTraderRepository) {
        viewModelScope.launch {
            live.expenseShopToday.collect { day ->
                if (ensureActiveScope()) _uiState.update { it.copy(expenseShopToday = day) }
            }
        }
        val initialRevision = live.expenseDenialRevision.value
        viewModelScope.launch {
            live.expenseDenialRevision.collect { revision ->
                if (revision == initialRevision || !ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        expenseDenialRevision = revision,
                        expenseRecovery = current.expenseRecovery?.let { ExpenseRecovery.Check },
                        expenses = live.getExpenses(),
                        expenseShopToday = live.expenseShopToday.value,
                        serverExpenseCategories = live.getServerExpenseCategories(),
                        expenseCategoryStatus = ReadStatus.FAILED,
                        readStatus = current.readStatus + (TraderScreen.EXPENSES to ReadStatus.FAILED),
                        lastExpenseActionMessageAr = null,
                        lastExpenseActionMessageEn = null,
                        isExpenseActionError = false
                    )
                }
            }
        }
    }

    private fun syncExpenses() {
        _uiState.update { current ->
            current.copy(expenses = repository.getExpenses())
        }
    }

    fun syncFromRepository() {
        val updatedProducts = repository.getProducts()
        val canReadCustomers = !customersDenied && _uiState.value.currentSession.canReadCustomers()
        val updatedCustomers = if (canReadCustomers) repository.getCustomers() else emptyList()
        val updatedSuppliers = if (suppliersDenied || (productionRepository != null &&
                !_uiState.value.currentSession.canManageSuppliers())) emptyList() else repository.getSuppliers()
        _uiState.update { current ->
            current.copy(
                products = updatedProducts,
                stockMovements = repository.getStockMovements(),
                invoices = current.visibleInvoices(repository.getInvoices()),
                customers = updatedCustomers,
                customerTransactions = if (canReadCustomers) repository.getCustomerTransactions() else emptyList(),
                suppliers = updatedSuppliers,
                purchaseBills = repository.getPurchaseBills(),
                supplierPayments = repository.getSupplierPayments(),
                expenses = repository.getExpenses(),
                businessInfo = repository.getBusinessInfo(),
                selectedProductForDetail = current.selectedProductForDetail?.let { sel ->
                    updatedProducts.firstOrNull { it.id == sel.id } ?: sel
                },
                selectedCustomerForDetail = current.selectedCustomerForDetail?.afterDirectoryRead(updatedCustomers),
                selectedSupplierForDetail = current.selectedSupplierForDetail?.let { sel ->
                    updatedSuppliers.firstOrNull { it.id == sel.id } ?: sel
                }
            )
        }
    }

    fun toggleLanguage() {
        setLanguage(if (_uiState.value.language == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR)
    }

    fun toggleTheme() {
        _uiState.update { it.copy(isDarkTheme = !it.isDarkTheme) }
    }

    fun setDarkTheme(enabled: Boolean) {
        _uiState.update { it.copy(isDarkTheme = enabled) }
    }

    fun setLanguage(language: AppLanguage) {
        _uiState.update { it.copy(language = language) }
        onLanguageChanged(language)
    }

    fun switchUserSession(user: UserSession) {
        if (!ensureActiveScope()) return
        val currentState = _uiState.value
        if (currentState.isPaymentUnverifiedHold || currentState.isSubmittingSale) return
        if (user != currentState.currentSession) invoiceAccessGeneration++
        catalogForm = CatalogForm()
        productSearchJob?.cancel()
        productSearchGeneration++
        customerSearchJob?.cancel()
        customerSearchGeneration++
        supplierSearchJob?.cancel()
        supplierSearchGeneration++
        customerStatementJob?.cancel()
        customerStatementGeneration++
        supplierDetailJob?.cancel()
        customerDetailJob?.cancel()
        customerDetailGeneration++
        productHistoryJob?.cancel()
        productHistoryGeneration++
        invoiceDetailGeneration++
        customerSettlementJob?.cancel()
        customerSettlementGeneration++
        supplierSettlementJob?.cancel()
        supplierSettlementGeneration++
        resumeDraftJob?.cancel()
        resumeDraftJob = null
        resumeDraftGeneration++

        _uiState.update { state ->
            if (state.isPaymentUnverifiedHold || state.isSubmittingSale) return@update state
            val safe = TraderNavigationPolicy.allows(user, state.currentScreen)
            val baseNextScreen = if (safe) state.currentScreen else TraderScreen.HOME
            val allowCustomerDetail = user.canReadCustomers()
            val allowProductDetail = TraderNavigationPolicy.allows(user, TraderScreen.PRODUCT_DETAIL)
            val clearDemoDraftsForProd = state.currentSession.isDemoSession && !user.isDemoSession
            val nextBaseScope = buildWarehouseScopeKey(user)
            val preserveAvailability = matchesWarehouseScope(state.warehouseAvailabilityScope, nextBaseScope)
            val nextScope = if (preserveAvailability && nextBaseScope.companyId == null) {
                nextBaseScope.copy(companyId = state.warehouseAvailabilityScope?.companyId)
            } else {
                nextBaseScope
            }
            val clearRecovery = clearDemoDraftsForProd ||
                !preserveAvailability ||
                user != state.currentSession ||
                state.hasRecoveryScopeMismatch
            val resetRecoveryBasket = clearRecovery && state.isDraftRecoveryActive
            val nextScreen = if (resetRecoveryBasket && baseNextScreen == TraderScreen.CASH_PAYMENT) {
                TraderScreen.NEW_SALE
            } else {
                baseNextScreen
            }
            val baseState = if (resetRecoveryBasket) resetSaleBasketState(state) else state
            val filteredHistory = baseState.screenHistory.filter { TraderNavigationPolicy.allows(user, it) }
            val nextHistory = if (resetRecoveryBasket && baseNextScreen == TraderScreen.CASH_PAYMENT) {
                filteredHistory.filterNot { it == TraderScreen.CASH_PAYMENT || it == TraderScreen.INVOICE_REVIEW }
            } else {
                filteredHistory
            }
            baseState.copy(
                currentSession = user,
                customerCreateFormId = if (state.currentSession == user) state.customerCreateFormId else UUID.randomUUID().toString(),
                isAddCustomerDialogOpen = false,
                activeCustomerCreateDraft = null,
                isCustomerCreateRecovering = false,
                isCustomItemDialogOpen = false,
                liveHomeMetrics = state.liveHomeMetrics.takeIf { state.currentSession == user },
                isShiftCloseDialogOpen = state.isShiftCloseDialogOpen && state.currentSession == user,
                isShiftCloseSubmitting = state.isShiftCloseSubmitting && state.currentSession == user,
                countFeedback = state.countFeedback.takeIf { state.currentSession == user },
                activeShiftCloseDraft = state.activeShiftCloseDraft.takeIf { state.currentSession == user },
                isShiftCloseRecovering = state.isShiftCloseRecovering && state.currentSession == user,
                shiftCloseCountedCashInput = if (state.currentSession == user) state.shiftCloseCountedCashInput else "",
                shiftCloseNotesInput = if (state.currentSession == user) state.shiftCloseNotesInput else "",
                shiftCloseError = state.shiftCloseError.takeIf { state.currentSession == user },
                shiftCloseReview = state.shiftCloseReview.takeIf { state.currentSession == user },
                liveShiftSummary = state.liveShiftSummary.takeIf { state.currentSession == user },
                liveTreasurySummary = state.liveTreasurySummary.takeIf { state.currentSession == user },
                shiftCloseSuccessSnapshot = state.shiftCloseSuccessSnapshot.takeIf { state.currentSession == user },
                readStatus = if (state.currentSession != user) emptyMap() else state.readStatus,
                invoiceAccessDenied = state.invoiceAccessDenied && !user.isDemoSession,
                activeReceipt = state.activeReceipt.takeIf { state.currentSession == user },
                selectedInvoiceDetail = state.selectedInvoiceDetail.takeIf { state.currentSession == user },
                lastSharedReceiptText = state.lastSharedReceiptText.takeIf { state.currentSession == user },
                invoicePageFailed = false,
                isLoadingInvoiceDetail = false,
                isPrinterSheetOpen = false,
                isActionBusy = state.isActionBusy && state.submittingPurchaseFormId == null,
                activeWarehouseScope = nextScope,
                warehouseAvailabilityScope = if (preserveAvailability) baseState.warehouseAvailabilityScope else null,
                warehouseAvailabilityByProduct = if (preserveAvailability) baseState.warehouseAvailabilityByProduct else emptyMap(),
                savedDrafts = if (clearDemoDraftsForProd) emptyList() else baseState.savedDrafts,
                isResumingDraft = false,
                resumingDraftId = null,
                resumingGeneration = null,
                activeRecoveryDraftId = if (clearRecovery) null else baseState.activeRecoveryDraftId,
                isRecoveryStockCheckActive = if (clearRecovery) false else baseState.isRecoveryStockCheckActive,
                currentScreen = nextScreen,
                selectedRoot = if (safe) baseState.selectedRoot else TraderScreen.HOME,
                screenHistory = nextHistory,
                searchQuery = when (nextScreen) {
                    TraderScreen.PRODUCTS_CATALOG -> baseState.inventorySearchQuery
                    TraderScreen.NEW_SALE -> baseState.saleSearchQuery
                    else -> baseState.searchQuery
                },
                selectedCategory = when (nextScreen) {
                    TraderScreen.PRODUCTS_CATALOG -> baseState.inventoryCategory
                    TraderScreen.NEW_SALE -> baseState.saleCategory
                    else -> baseState.selectedCategory
                },
                pendingAction = null,
                isQuickActionOpen = false,
                isPaymentCollectionDialogOpen = false,
                purchaseFormId = UUID.randomUUID().toString(),
                purchaseFormSupplierId = null,
                submittingPurchaseFormId = null,
                restrictedPurchasePending = false,
                purchaseRecoveryRequired = false,
                recoveredPurchase = null,
                purchaseReview = null,
                isReceivePurchaseDialogOpen = false,
                isAddExpenseDialogOpen = false,
                selectedSupplierForDetail = null,
                customers = when {
                    !allowCustomerDetail || customersDenied -> emptyList()
                    !state.currentSession.canReadCustomers() -> repository.getCustomers()
                    else -> baseState.customers
                },
                suppliers = when {
                    productionRepository == null -> baseState.suppliers
                    !user.canManageSuppliers() || suppliersDenied -> emptyList()
                    !state.currentSession.canManageSuppliers() -> repository.getSuppliers()
                    else -> baseState.suppliers
                },
                customerTransactions = if (allowCustomerDetail) baseState.customerTransactions else emptyList(),
                customersHasMore = allowCustomerDetail && repository.customersHasMoreFlow.value,
                suppliersHasMore = (productionRepository == null || user.canManageSuppliers()) && repository.suppliersHasMoreFlow.value,
                selectedCustomerForDetail = if (allowCustomerDetail) baseState.selectedCustomerForDetail else null,
                customerBalanceMessageId = null,
                lastCustomerPaymentMessageAr = null,
                lastCustomerPaymentMessageEn = null,
                customerPaymentCheck = null,
                supplierPaymentCheck = null,
                supplierFeedback = null,
                selectedCustomerStatement = null,
                isLoadingCustomerStatement = false,
                customerStatementError = null,
                selectedProductForDetail = if (allowProductDetail) baseState.selectedProductForDetail else null,
                selectedProductHistory = null,
                isLoadingProductHistory = false,
                productHistoryError = null,
                productSearchQuery = "",
                productSearchResults = null,
                isSearchingProducts = false,
                productSearchError = null,
                customerSearchQuery = "",
                customerSearchNextCursor = null,
                customerSearchHasMore = false,
                isLoadingMoreCustomers = false,
                customerSearchResults = null,
                isSearchingCustomers = false,
                customerSearchError = null,
                supplierSearchQuery = "",
                supplierSearchHasMore = false,
                supplierSearchResults = null,
                isSearchingSuppliers = false,
                supplierSearchError = null,
                customerSettlementTargets = emptyList(),
                isLoadingCustomerSettlementTargets = false,
                customerSettlementTargetsError = null,
                customerSettlementTargetsHasMore = false,
                customerSettlementTargetsNextCursor = null,
                supplierSettlementTargets = emptyList(),
                isLoadingSupplierSettlementTargets = false,
                supplierSettlementTargetsError = null,
                supplierSettlementTargetsHasMore = false,
                supplierSettlementTargetsNextCursor = null
            )
        }
        val after = _uiState.value
        if (after.isPaymentUnverifiedHold || after.isSubmittingSale) return
        syncProductSearchForScreen(after.currentScreen)
        if (repository !is OfflineDemoTraderRepository && !after.currentSession.isDemoSession) {
            if (after.currentScreen == TraderScreen.CUSTOMER_DETAIL) {
                after.selectedCustomerForDetail?.let { loadCustomerStatement(it.id) }
            } else if (after.currentScreen == TraderScreen.PRODUCT_DETAIL) {
                after.selectedProductForDetail?.let { loadProductStockHistory(it.id) }
            }
        }
    }

    fun setQuickActionOpen(open: Boolean) {
        if (open && !ensureActiveScope()) return
        _uiState.update { it.copy(isQuickActionOpen = open) }
    }

    fun consumeAction() {
        val currentAction = _uiState.value.pendingAction
        if (currentAction == MerchantAction.COLLECT) {
            customerSearchJob?.cancel()
            customerSearchGeneration++
            _uiState.update {
                it.copy(
                    pendingAction = null,
                    customerSearchQuery = "",
                    customerSearchNextCursor = null,
                    customerSearchHasMore = false,
                    isLoadingMoreCustomers = false,
                    customerSearchResults = null,
                    isSearchingCustomers = false,
                    customerSearchError = null
                )
            }
        } else if (currentAction == MerchantAction.PAY) {
            supplierSearchJob?.cancel()
            supplierSearchGeneration++
            _uiState.update {
                it.copy(
                    pendingAction = null,
                    supplierSearchQuery = "",
                    supplierSearchHasMore = false,
                    supplierSearchResults = null,
                    isSearchingSuppliers = false,
                    supplierSearchError = null
                )
            }
        } else {
            _uiState.update { it.copy(pendingAction = null) }
        }
    }

    fun openMerchantAction(action: MerchantAction) {
        if (!ensureActiveScope()) return
        if (!action.canOpen(_uiState.value.currentSession)) return
        if (action == MerchantAction.CUSTOMER && _uiState.value.customerCreationDenied) return
        _uiState.update { it.copy(pendingAction = null, isQuickActionOpen = false) }
        when (action) {
            MerchantAction.SALE -> navigateTo(TraderScreen.NEW_SALE)
            MerchantAction.PURCHASE -> { navigateTo(TraderScreen.PURCHASES); openReceivePurchaseDialog(true) }
            MerchantAction.CUSTOMER -> {
                if (_uiState.value.currentSession.canReadCustomers() && !customersDenied) {
                    navigateTo(TraderScreen.CUSTOMERS)
                }
                openAddCustomerDialog(true)
            }
            MerchantAction.EXPENSE -> { navigateTo(TraderScreen.EXPENSES); openAddExpenseDialog(true) }
            MerchantAction.COLLECT -> {
                customerSearchJob?.cancel()
                customerSearchGeneration++
                _uiState.update {
                    it.copy(
                        pendingAction = MerchantAction.COLLECT,
                        customerSearchQuery = "",
                        customerSearchNextCursor = null,
                        customerSearchHasMore = false,
                        isLoadingMoreCustomers = false,
                        customerSearchResults = null,
                        isSearchingCustomers = false,
                        customerSearchError = null
                    )
                }
                val snap = _uiState.value
                if (!snap.currentSession.isDemoSession &&
                    (snap.customers.isEmpty() || snap.readStatus[TraderScreen.CUSTOMERS] == ReadStatus.FAILED)) {
                    loadScreen(TraderScreen.CUSTOMERS, retry = true)
                }
            }
            MerchantAction.PAY -> {
                supplierSearchJob?.cancel()
                supplierSearchGeneration++
                _uiState.update {
                    it.copy(
                        pendingAction = MerchantAction.PAY,
                        supplierSearchQuery = "",
                        supplierSearchHasMore = false,
                        supplierSearchResults = null,
                        isSearchingSuppliers = false,
                        supplierSearchError = null
                    )
                }
                val snap = _uiState.value
                if (!snap.currentSession.isDemoSession &&
                    (snap.suppliers.isEmpty() || snap.readStatus[TraderScreen.SUPPLIERS] == ReadStatus.FAILED)) {
                    loadScreen(TraderScreen.SUPPLIERS, retry = true)
                }
            }
            else -> {
                navigateTo(when (action) {
                    MerchantAction.PRODUCT -> TraderScreen.PRODUCTS_CATALOG
                    else -> TraderScreen.SUPPLIERS
                })
                _uiState.update { it.copy(pendingAction = action) }
            }
        }
    }

    fun navigateTo(target: TraderScreen) {
        if (!ensureActiveScope()) return
        if (!TraderNavigationPolicy.allows(_uiState.value.currentSession, target)) return
        val currentNavState = _uiState.value
        if (currentNavState.isResumingDraft && target == TraderScreen.CASH_PAYMENT) return
        if (target == TraderScreen.CASH_PAYMENT && !ensureRecoveryReadyForCheckout(currentNavState)) return
        if (currentNavState.isPaymentUnverifiedHold && (target == TraderScreen.INVOICE_REVIEW || target == TraderScreen.NEW_SALE)) {
            _uiState.update { it.copy(currentScreen = TraderScreen.CASH_PAYMENT) }
            syncProductSearchForScreen(TraderScreen.CASH_PAYMENT)
            return
        }
        if (target == TraderScreen.CASH_PAYMENT && !currentNavState.isPaymentUnverifiedHold &&
            currentNavState.isNetworkOffline && currentNavState.isOfflineSalesCapabilityEnabled &&
            currentNavState.selectedCustomerId != null &&
            currentNavState.selectedCustomerId != currentNavState.activeOfflineSaleLease?.walkInCustomerId?.value) {
            showBanner("البيع دون اتصال متاح للزبون النقدي فقط؛ اختيارك محفوظ", "Offline capture supports walk-in sales only; your customer selection is retained", isError = true)
            return
        }
        if (target == TraderScreen.CASH_PAYMENT && currentNavState.hasUnresolvedSaleTax) {
            showBanner("اختر ضريبة كل صنف", "Select a tax treatment for each item", isError = true)
            return
        }
        if (target == TraderScreen.CASH_PAYMENT && currentNavState.hasUnsupportedProductionDiscount) {
            val ar = "لا يمكن المتابعة للدفع مع وجود خصم في الإصدار السحابي الحالي — يرجى إزالة الخصم مع الاحتفاظ بالمسودة"
            val en = "Cannot proceed to payment with a discount in current cloud version — please remove the discount to proceed"
            _uiState.update {
                it.copy(
                    checkoutErrorAr = ar,
                    checkoutErrorEn = en
                )
            }
            showBanner(ar = ar, en = en, isError = true)
            return
        }
        if (target == TraderScreen.CASH_PAYMENT) {
            currentNavState.checkoutBlock?.let {
                failCheckoutValidation(it.ar, it.en)
                return
            }
        }
        val movedScreen = currentNavState.currentScreen != target
        _uiState.update { state ->
            if (state.currentScreen == target) {
                state
            } else {
                val updatedHistory = when {
                    target == TraderScreen.HOME -> emptyList()
                    target in TraderUiState.ROOT_DESTINATIONS -> {
                        listOf(TraderScreen.HOME)
                    }
                    target in state.screenHistory -> {
                        state.screenHistory.takeWhile { it != target }
                    }
                    else -> {
                        (state.screenHistory + state.currentScreen).takeLast(8)
                    }
                }
                val defaultCashText = if (target == TraderScreen.CASH_PAYMENT && state.cashInputText.isBlank()) {
                    exactCashEntry(state).orEmpty()
                } else {
                    state.cashInputText
                }
                state.copy(
                    currentScreen = target,
                    countFeedback = null,
                    // A fresh visit needs a fresh first page. Back from a receipt
                    // keeps the pages, filter and position already under review.
                    readStatus = if (target == TraderScreen.INVOICES_HISTORY &&
                        state.readStatus[target] != ReadStatus.LOADING) state.readStatus - target else state.readStatus,
                    selectedRoot = if (target in TraderUiState.ROOT_DESTINATIONS) target else state.selectedRoot,
                    isQuickActionOpen = false,
                    pendingAction = null,
                    searchQuery = if (target == TraderScreen.PRODUCTS_CATALOG) state.inventorySearchQuery else if (target == TraderScreen.NEW_SALE) state.saleSearchQuery else state.searchQuery,
                    selectedCategory = if (target == TraderScreen.PRODUCTS_CATALOG) state.inventoryCategory else if (target == TraderScreen.NEW_SALE) state.saleCategory else state.selectedCategory,
                    screenHistory = updatedHistory,
                    cashInputText = defaultCashText,
                    checkoutErrorAr = null,
                    checkoutErrorEn = null
                )
            }
        }
        if (movedScreen) {
            syncProductSearchForScreen(target)
        }
    }

    fun navigateBack(): Boolean {
        val activeScope = ensureActiveScope()
        val current = _uiState.value
        if (current.isQuickActionOpen) { setQuickActionOpen(false); return true }
        if (current.pendingAction != null) { consumeAction(); return true }
        if (current.isScannerSheetOpen) {
            setScannerSheetOpen(false)
            return true
        }
        if (current.isPrinterSheetOpen) {
            _uiState.update { it.copy(isPrinterSheetOpen = false) }
            return true
        }
        if (current.isCustomItemDialogOpen) {
            if (!current.isActionBusy) openCustomItemDialog(false)
            return true
        }
        if (current.isPaymentCollectionDialogOpen) {
            openPaymentCollectionDialog(false)
            return true
        }
        if (current.isAddCustomerDialogOpen) {
            _uiState.update { it.copy(isAddCustomerDialogOpen = false) }
            return true
        }
        if (current.isAddExpenseDialogOpen) {
            _uiState.update { it.copy(isAddExpenseDialogOpen = false) }
            return true
        }
        if (current.isReceivePurchaseDialogOpen) {
            if (current.submittingPurchaseFormId != null) return true
            _uiState.update { it.copy(isReceivePurchaseDialogOpen = false) }
            return true
        }
        if (current.isShiftCloseDialogOpen) {
            _uiState.update { it.copy(isShiftCloseDialogOpen = false) }
            return true
        }
        if (current.currentScreen == TraderScreen.HOME) return false
        val previous = current.screenHistory.lastOrNull() ?: TraderScreen.HOME
        if (previous == TraderScreen.CASH_PAYMENT && !ensureRecoveryReadyForCheckout(current)) {
            return true
        }
        if (current.currentScreen == TraderScreen.SUPPLIER_DETAIL && previous != TraderScreen.SUPPLIER_DETAIL) {
            supplierDetailJob?.cancel()
        }
        if (current.currentScreen == TraderScreen.CUSTOMER_DETAIL && previous != TraderScreen.CUSTOMER_DETAIL) {
            customerDetailJob?.cancel()
            customerDetailGeneration++
            customerStatementJob?.cancel()
            customerStatementGeneration++
        }
        if (current.currentScreen == TraderScreen.PRODUCT_DETAIL && previous != TraderScreen.PRODUCT_DETAIL) {
            productHistoryJob?.cancel()
            productHistoryGeneration++
        }
        _uiState.update { state ->
            state.copy(
                currentScreen = previous,
                countFeedback = null,
                searchQuery = when (previous) {
                    TraderScreen.NEW_SALE -> state.saleSearchQuery
                    TraderScreen.PRODUCTS_CATALOG -> state.inventorySearchQuery
                    else -> state.searchQuery
                },
                selectedCategory = when (previous) {
                    TraderScreen.NEW_SALE -> state.saleCategory
                    TraderScreen.PRODUCTS_CATALOG -> state.inventoryCategory
                    else -> state.selectedCategory
                },
                selectedRoot = if (previous in TraderUiState.ROOT_DESTINATIONS) previous else state.selectedRoot,
                screenHistory = state.screenHistory.dropLast(1),
                isLoadingCustomerStatement = if (previous == TraderScreen.CUSTOMER_DETAIL) state.isLoadingCustomerStatement else false,
                isLoadingProductHistory = if (previous == TraderScreen.PRODUCT_DETAIL) state.isLoadingProductHistory else false
            )
        }
        if (activeScope) {
            syncProductSearchForScreen(previous)
            val updated = _uiState.value
            if (repository !is OfflineDemoTraderRepository && !updated.currentSession.isDemoSession) {
                if (previous == TraderScreen.RECEIPT && !updated.isNewlyCompletedSale &&
                    updated.selectedInvoiceDetail == null) {
                    updated.activeReceipt?.serverInvoiceUlid?.let { loadInvoiceDetail(it) }
                } else if (previous == TraderScreen.CUSTOMER_DETAIL && updated.selectedCustomerForDetail != null &&
                    updated.selectedCustomerStatement == null && !updated.isLoadingCustomerStatement) {
                    loadCustomerStatement(updated.selectedCustomerForDetail.id)
                } else if (previous == TraderScreen.PRODUCT_DETAIL && updated.selectedProductForDetail != null &&
                    updated.selectedProductHistory == null && !updated.isLoadingProductHistory) {
                    loadProductStockHistory(updated.selectedProductForDetail.id)
                }
            }
        }
        return true
    }

    // Product Catalog & Inventory
    fun updateSearchQuery(query: String) {
        if (!ensureActiveScope()) return
        _uiState.update { it.copy(searchQuery = query,
            saleSearchQuery = if (it.currentScreen == TraderScreen.NEW_SALE) query else it.saleSearchQuery,
            inventorySearchQuery = if (it.currentScreen == TraderScreen.PRODUCTS_CATALOG) query else it.inventorySearchQuery) }
        searchProductsOnServer(query)
    }

    fun clearSearchQuery() {
        updateSearchQuery("")
    }

    private fun syncProductSearchForScreen(target: TraderScreen) {
        if (!ensureActiveScope()) return
        val state = _uiState.value
        if (target != TraderScreen.NEW_SALE && target != TraderScreen.PRODUCTS_CATALOG) {
            productSearchJob?.cancel()
            productSearchGeneration++
            _uiState.update {
                it.copy(
                    isSearchingProducts = false,
                    productSearchError = null
                )
            }
            return
        }
        val restored = state.searchQuery
        if (restored.isBlank()) {
            productSearchJob?.cancel()
            productSearchGeneration++
            _uiState.update {
                it.copy(
                    productSearchQuery = "",
                    productSearchResults = null,
                    isSearchingProducts = false,
                    productSearchError = null
                )
            }
            return
        }
        if (state.currentSession.isDemoSession) {
            productSearchJob?.cancel()
            productSearchGeneration++
            _uiState.update {
                it.copy(
                    productSearchQuery = restored,
                    productSearchResults = null,
                    isSearchingProducts = false,
                    productSearchError = null
                )
            }
            return
        }
        val alreadyMatchesCommitted =
            state.productSearchQuery.trim().equals(restored.trim(), ignoreCase = true) &&
                state.productSearchResults != null &&
                state.productSearchError == null &&
                !state.isSearchingProducts
        if (!alreadyMatchesCommitted) {
            productSearchJob?.cancel()
            productSearchGeneration++
            _uiState.update {
                it.copy(
                    productSearchQuery = "",
                    productSearchResults = null,
                    isSearchingProducts = false,
                    productSearchError = null
                )
            }
            searchProductsOnServer(restored)
        }
    }

    fun openLowStockInventory() {
        if (!ensureActiveScope()) return
        navigateTo(TraderScreen.PRODUCTS_CATALOG)
        _uiState.update { it.copy(inventoryLowStockRequested = true,
            inventorySearchQuery = "", searchQuery = "",
            inventoryCategory = ProductCategory.ALL, selectedCategory = ProductCategory.ALL) }
        syncProductSearchForScreen(TraderScreen.PRODUCTS_CATALOG)
    }

    fun consumeLowStockRequest() {
        _uiState.update { it.copy(inventoryLowStockRequested = false) }
    }

    fun selectCategory(category: ProductCategory) {
        if (!ensureActiveScope()) return
        _uiState.update { state -> state.copy(selectedCategory = category,
            saleCategory = if (state.currentScreen == TraderScreen.NEW_SALE) category else state.saleCategory,
            inventoryCategory = if (state.currentScreen == TraderScreen.PRODUCTS_CATALOG) category else state.inventoryCategory) }
    }

    fun selectProductForDetail(product: Product) {
        if (!ensureActiveScope()) return
        val freshProduct = _uiState.value.products.firstOrNull { it.id == product.id } ?: product
        val isLive = repository !is OfflineDemoTraderRepository
        productHistoryJob?.cancel()
        productHistoryGeneration++
        productSearchJob?.cancel()
        productSearchGeneration++
        _uiState.update { state ->
            state.copy(
                selectedProductForDetail = freshProduct,
                missingProductEditStatus = null,
                selectedProductHistory = null,
                isLoadingProductHistory = isLive,
                productHistoryError = null,
                isSearchingProducts = false,
                lastInventoryActionMessageAr = null,
                lastInventoryActionMessageEn = null,
                isInventoryActionError = false,
                currentScreen = TraderScreen.PRODUCT_DETAIL,
                screenHistory = (state.screenHistory + state.currentScreen).takeLast(8)
            )
        }
        if (isLive) loadProductStockHistory(freshProduct.id)
    }

    fun dismissInventoryFeedback() {
        _uiState.update {
            it.copy(
                lastInventoryActionMessageAr = null,
                lastInventoryActionMessageEn = null,
                isInventoryActionError = false
            )
        }
    }

    init {
        viewModelScope.launch {
            repository.homeMetricsFlow.collect { home ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        liveHomeMetrics = home?.let {
                            val metrics = com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveHomeMetrics(it)
                            if (current.invoiceAccessDenied) metrics.withoutInvoices() else metrics
                        }
                    )
                }
            }
        }
        viewModelScope.launch {
            val live = productionRepository ?: return@launch
            var revision = live.reportAccess.value.revision
            live.reportAccess.collect { access ->
                if (!ensureActiveScope()) return@collect
                // StateFlow can conflate a denial with a subsequent successful read.
                val changed = access.revision != revision
                revision = access.revision
                val restore = !access.denied && _uiState.value.reportAccessDenied &&
                    _uiState.value.isShiftCloseRecovering
                val draft = if (restore) live.getActiveDraftPayload("shift_close") else null
                _uiState.update { current ->
                    if (!access.denied) current.copy(
                        reportAccessDenied = false,
                        countFeedback = current.countFeedback.takeUnless { changed },
                        isShiftCloseDialogOpen = current.isShiftCloseDialogOpen && !changed,
                        activeShiftCloseDraft = if (restore && current.currentSession == initialSession) draft
                            else current.activeShiftCloseDraft
                    ) else current.copy(
                        reportAccessDenied = true,
                        countFeedback = null,
                        liveShiftSummary = null,
                        shiftCloseReview = null,
                        liveTreasurySummary = null,
                        shiftCloseSuccessSnapshot = null,
                        shiftClosedTimestamp = null,
                        shiftObservedTimestamp = null,
                        isShiftCloseDialogOpen = false,
                        activeShiftCloseDraft = null,
                        shiftCloseCountedCashInput = "",
                        shiftCloseNotesInput = "",
                        shiftCloseError = null
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.shiftSummaryFlow.collect { shift ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        liveShiftSummary = shift?.let { com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveShiftSummary(it) }
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.shiftCloseSuccessFlow.collect { closeSnap ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        shiftCloseSuccessSnapshot = closeSnap,
                        shiftClosedTimestamp = closeSnap?.takeIf { it.isShiftClosed }?.effectiveTimestamp,
                        shiftObservedTimestamp = closeSnap?.effectiveTimestamp
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.treasuryReportFlow.collect { treasury ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        liveTreasurySummary = treasury?.let { com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveTreasurySummary(it) }
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.invoicesHasMoreFlow.collect { hasMore ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current ->
                    current.copy(
                        liveInvoicesHasMore = hasMore && !current.invoiceAccessDenied
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.isInvoicesLoadingFlow.collect { loading ->
                if (!ensureActiveScope()) return@collect
                _uiState.update { current -> current.copy(isLiveInvoicesLoading = loading && !current.invoiceAccessDenied) }
            }
        }
    }

    fun loadMoreInvoices(onComplete: ((Boolean) -> Unit)? = null) {
        val state = _uiState.value
        val user = state.currentSession
        if (!ensureActiveScope() || !user.canReadInvoices() || state.invoiceAccessDenied ||
            state.readStatusFor(TraderScreen.INVOICES_HISTORY) != ReadStatus.READY ||
            state.isLiveInvoicesLoading || !state.liveInvoicesHasMore) {
            onComplete?.invoke(false)
            return
        }
        val access = invoiceAccessGeneration
        _uiState.update { it.copy(invoicePageFailed = false, isLiveInvoicesLoading = true) }
        viewModelScope.launch {
            val result = repository.loadMoreInvoices()
            if (!ensureActiveScope() || _uiState.value.currentSession != user) return@launch
            if (access != invoiceAccessGeneration) {
                onComplete?.invoke(false)
                return@launch
            }
            if (result.exceptionOrNull() is SecurityException) denyInvoiceAccess()
            else _uiState.update { it.copy(invoicePageFailed = result.isFailure, isLiveInvoicesLoading = false) }
            onComplete?.invoke(result.isSuccess)
        }
    }

    private fun canReadStatement(session: UserSession): Boolean {
        if (customersDenied || !session.canReadCustomerStatement()) return false
        if (session.isDemoSession) return repository is OfflineDemoTraderRepository
        val live = productionRepository ?: return repository !is OfflineDemoTraderRepository
        return live.actorId.value == session.id && live.getCurrentSession().canReadCustomerStatement()
    }

    private suspend fun readStatement(customerId: String, fromDate: String?, toDate: String?): Result<LiveCustomerStatement> =
        try {
            val response = repository.getCustomerStatement(customerId, fromDate, toDate).getOrThrow()
            check(response.customerId.value == customerId)
            Result.success(LiveCustomerStatement(customerId, response.customerName, response.fromDate,
                response.toDate, response.currencies))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }

    private fun statementError(error: Throwable?) =
        mapSafeDetailReadError(error, "كشف حساب الزبون", "customer statement")

    fun loadCustomerStatement(customerId: String, fromDate: String? = null, toDate: String? = null, onComplete: ((Boolean) -> Unit)? = null) {
        val session = _uiState.value.currentSession
        if (!ensureActiveScope() || !canReadStatement(session) || session.isDemoSession ||
            _uiState.value.selectedCustomerForDetail?.id != customerId) {
            onComplete?.invoke(false)
            return
        }
        customerStatementJob?.cancel()
        val generation = ++customerStatementGeneration
        _uiState.update {
            it.copy(selectedCustomerStatement = null, customerStatementRevision = generation,
                isLoadingCustomerStatement = true, customerStatementError = null)
        }
        customerStatementJob = viewModelScope.launch {
            val result = readStatement(customerId, fromDate, toDate)
            if (!ensureActiveScope() || generation != customerStatementGeneration || customersDenied ||
                _uiState.value.currentSession != session || _uiState.value.selectedCustomerForDetail?.id != customerId) {
                onComplete?.invoke(false)
                return@launch
            }
            val statement = result.getOrNull()?.takeIf { canReadStatement(session) }
            _uiState.update {
                it.copy(selectedCustomerStatement = statement, isLoadingCustomerStatement = false,
                    customerStatementError = if (statement == null) statementError(result.exceptionOrNull()) else null)
            }
            onComplete?.invoke(statement != null)
        }
    }

    fun loadProductStockHistory(productId: String, limit: Int = 50, onComplete: ((Boolean) -> Unit)? = null) {
        if (!ensureActiveScope()) {
            onComplete?.invoke(false)
            return
        }
        productHistoryJob?.cancel()
        val generation = ++productHistoryGeneration
        _uiState.update { current ->
            current.copy(
                isLoadingProductHistory = true,
                productHistoryError = null
            )
        }
        productHistoryJob = viewModelScope.launch {
            try {
                val result = repository.getProductStockHistory(productId, limit)
                if (!ensureActiveScope()) {
                    onComplete?.invoke(false)
                    return@launch
                }
                if (generation != productHistoryGeneration) {
                    onComplete?.invoke(false)
                    return@launch
                }
                result.onSuccess { history ->
                    _uiState.update { current ->
                        if (current.selectedProductForDetail?.id != productId) {
                            current.copy(isLoadingProductHistory = false)
                        } else {
                            current.copy(
                                selectedProductHistory = com.example.data.mobile.merchantread.LiveStockMovementHistory(
                                    productId = history.productId.value,
                                    movements = history.movements
                                ),
                                isLoadingProductHistory = false,
                                productHistoryError = null
                            )
                        }
                    }
                    onComplete?.invoke(true)
                }.onFailure { err ->
                    if (!ensureActiveScope()) {
                        onComplete?.invoke(false)
                        return@onFailure
                    }
                    val safeMsg = mapSafeDetailReadError(err, "حركات المخزون", "stock movement history")
                    _uiState.update { current ->
                        if (current.selectedProductForDetail?.id != productId) {
                            current.copy(isLoadingProductHistory = false)
                        } else {
                            current.copy(
                                selectedProductHistory = null,
                                isLoadingProductHistory = false,
                                productHistoryError = safeMsg
                            )
                        }
                    }
                    onComplete?.invoke(false)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!ensureActiveScope()) {
                    onComplete?.invoke(false)
                    return@launch
                }
                if (generation == productHistoryGeneration) {
                    val safeMsg = mapSafeDetailReadError(e, "حركات المخزون", "stock movement history")
                    _uiState.update { current ->
                        if (current.selectedProductForDetail?.id != productId) {
                            current.copy(isLoadingProductHistory = false)
                        } else {
                            current.copy(
                                selectedProductHistory = null,
                                isLoadingProductHistory = false,
                                productHistoryError = safeMsg
                            )
                        }
                    }
                    onComplete?.invoke(false)
                }
            }
        }
    }

    internal fun retryReceiptDetail(reviewed: TraderUiState) {
        if (reviewed !== _uiState.value || reviewed.currentScreen != TraderScreen.RECEIPT ||
            reviewed.currentSession.isDemoSession || reviewed.isLoadingInvoiceDetail || reviewed.isScopeInvalidated) return
        reviewed.activeReceipt?.serverInvoiceUlid?.let { loadInvoiceDetail(it) }
    }

    fun loadInvoiceDetail(invoicePublicId: String, onComplete: ((Boolean) -> Unit)? = null) {
        if (!ensureActiveScope() || _uiState.value.invoiceHistoryRestricted) {
            onComplete?.invoke(false)
            return
        }
        val reviewed = _uiState.value
        val live = productionRepository
        val scope = live?.currentAuthScopeSnapshot()
        if (reviewed.activeReceipt?.needsPostedLines == true && live != null &&
            (!reviewed.currentSession.canReadInvoices() || !live.canExportDocument() ||
                live.isNetworkOffline || reviewed.isNetworkOffline || scope == null)) {
            onComplete?.invoke(false)
            return
        }
        // A receipt can be reopened with the same ID while an older refresh is in flight.
        val access = invoiceAccessGeneration
        val generation = ++invoiceDetailGeneration
        _uiState.update { it.copy(isLoadingInvoiceDetail = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = repository.getSalesInvoiceDetail(invoicePublicId)
            withContext(Dispatchers.Main) {
                if (!ensureActiveScope() || access != invoiceAccessGeneration) {
                    onComplete?.invoke(false)
                    return@withContext
                }
                // A denial applies to the grant. Successful detail belongs only to this selection.
                if (result.exceptionOrNull() is SecurityException) {
                    // Losing history access cannot erase the cashier's local checkout evidence.
                    val keepCheckout = reviewed.isNewlyCompletedSale && reviewed.activeReceipt?.isCapturedCheckout == true
                    denyInvoiceAccess(invoicePublicId.takeUnless { keepCheckout })
                }
                if (generation != invoiceDetailGeneration) {
                    onComplete?.invoke(false)
                    return@withContext
                }
                val detail = result.getOrNull()
                var accepted = false
                _uiState.update { current ->
                    val active = current.activeReceipt
                    if (generation != invoiceDetailGeneration) return@update current
                    if (current.currentScreen != TraderScreen.RECEIPT ||
                        (active?.serverInvoiceUlid ?: active?.id) != invoicePublicId ||
                        detail?.id?.value != invoicePublicId) {
                        return@update current.copy(isLoadingInvoiceDetail = false)
                    }
                    val localMatch = current.invoices.firstOrNull { (it.serverInvoiceUlid ?: it.id) == invoicePublicId }
                    val posted = com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveInvoiceRecord(detail, localMatch)
                    if (active?.needsPostedLines == true && live != null &&
                        (scope == null || scope != live.currentAuthScopeSnapshot() || detail.companyId != scope.companyId ||
                            !live.canExportDocument() || live.isNetworkOffline || current.isNetworkOffline ||
                            active.isCapturedCheckout && !active.matchesInvoiceForExport(posted, live.walkInCustomerId.value))) {
                        return@update current.copy(isLoadingInvoiceDetail = false)
                    }
                    accepted = true
                    current.copy(isLoadingInvoiceDetail = false, selectedInvoiceDetail = posted)
                }
                onComplete?.invoke(accepted)
            }
        }
    }

    fun loadScreen(screen: TraderScreen, retry: Boolean = false) {
        if (!ensureActiveScope()) return
        val state = _uiState.value
        if (state.currentSession.isDemoSession) return
        if (screen == TraderScreen.PURCHASES || screen == TraderScreen.SUPPLIER_DETAIL) {
            loadPurchaseHistory(retry)
            return
        }
        if (screen == TraderScreen.CUSTOMERS && !state.currentSession.canReadCustomers()) return
        if (screen == TraderScreen.INVOICES_HISTORY && !state.currentSession.canReadInvoices()) return
        if (screen == TraderScreen.FINANCIAL_REPORTS && !state.currentSession.canViewReports()) return
        val previous = state.readStatus[screen]
        // A new visit may follow a post or reversal from another client. Keep cached rows visible.
        if (previous == ReadStatus.LOADING) return
        val refreshOnEntry = when (screen) {
            TraderScreen.HOME, TraderScreen.FINANCIAL_REPORTS, TraderScreen.EXPENSES -> true
            else -> false
        }
        if (!refreshOnEntry && previous != null && !(retry && previous == ReadStatus.FAILED)) return
        val expenseRevision = productionRepository?.expenseDenialRevision?.value
        val access = invoiceAccessGeneration
        _uiState.update { it.copy(readStatus = it.readStatus + (screen to ReadStatus.LOADING)) }
        viewModelScope.launch {
            val result = when (screen) {
                TraderScreen.INVOICES_HISTORY -> repository.refreshInvoices()
                TraderScreen.EXPENSES -> repository.refreshExpenses()
                TraderScreen.HOME -> repository.refreshHomeMetrics()
                TraderScreen.FINANCIAL_REPORTS -> {
                    fun authorized(): Boolean = ensureActiveScope() &&
                        _uiState.value.currentSession == state.currentSession &&
                        _uiState.value.currentSession.canViewReports()
                    val home = repository.refreshHomeMetrics()
                    if (!authorized()) return@launch
                    if (home.exceptionOrNull() is SecurityException) home else {
                        val shift = repository.refreshShiftSummary()
                        if (!authorized()) return@launch
                        if (shift.exceptionOrNull() is SecurityException) shift else {
                            val accounts = repository.refreshTreasuryReport()
                            when {
                                home.isFailure -> home
                                shift.isFailure -> shift
                                else -> accounts
                            }
                        }
                    }
                }
                TraderScreen.PRODUCTS_CATALOG -> repository.refreshProducts()
                TraderScreen.CUSTOMERS -> repository.refreshCustomers()
                TraderScreen.SUPPLIERS -> {
                    if (state.currentSession.canManageSuppliers()) {
                        repository.refreshSuppliers()
                    } else {
                        Result.success(Unit)
                    }
                }
                else -> error("Unsupported read screen")
            }
            if (!ensureActiveScope() || _uiState.value.currentSession != state.currentSession) return@launch
            if (screen == TraderScreen.EXPENSES && expenseRevision != productionRepository?.expenseDenialRevision?.value) return@launch
            val status = if (result.isSuccess) ReadStatus.READY else ReadStatus.FAILED
            if (screen == TraderScreen.INVOICES_HISTORY) {
                if (access != invoiceAccessGeneration) return@launch
                if (result.exceptionOrNull() is SecurityException) {
                    denyInvoiceAccess()
                    return@launch
                }
            }
            _uiState.update { current ->
                val updated = current.copy(readStatus = current.readStatus + (screen to status))
                if (screen != TraderScreen.INVOICES_HISTORY) return@update updated
                // An identical first page need not emit again after access is restored.
                if (current.invoiceAccessDenied && result.isSuccess) updated.copy(
                    invoiceAccessDenied = false,
                    invoices = repository.getInvoices(),
                    liveInvoicesHasMore = repository.invoicesHasMoreFlow.value
                ) else updated.copy(invoicePageFailed = false)
            }
        }
    }

    private fun acquireActionLock(purchaseFormId: String? = null): Boolean {
        var acquired = false
        _uiState.update { current ->
            if (current.isActionBusy || current.submittingPurchaseFormId != null ||
                (purchaseFormId != null && current.purchaseFormId != purchaseFormId)) {
                acquired = false
                current
            } else {
                acquired = true
                current.copy(isActionBusy = true, submittingPurchaseFormId = purchaseFormId)
            }
        }
        return acquired
    }

    private fun releaseActionLock() {
        _uiState.update { it.copy(isActionBusy = false) }
    }

    fun updateProductPrice(
        expected: Product,
        newPriceIls: BigDecimal,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        if (!acquireActionLock()) {
            onComplete(false)
            return false
        }

        if (repository is OfflineDemoTraderRepository) {
            try {
                val session = _uiState.value.currentSession
                val result = kotlinx.coroutines.runBlocking { repository.updateProductPrice(expected, newPriceIls, session) }
                val success = if (result.isSuccess) {
                    syncFromRepository()
                    val formattedPrice = WesternFormatters.formatCurrency(newPriceIls, _uiState.value.businessInfo.defaultCurrency)
                    _uiState.update {
                        it.copy(
                            lastInventoryActionMessageAr = "تم تحديث سعر البيع إلى $formattedPrice",
                            lastInventoryActionMessageEn = "Selling price updated to $formattedPrice",
                            isInventoryActionError = false
                        )
                    }
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Price update rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            lastInventoryActionMessageAr = errAr,
                            lastInventoryActionMessageEn = errEn,
                            isInventoryActionError = true
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
                return success
            } finally {
                releaseActionLock()
            }
        }

        viewModelScope.launch {
            try {
                val session = _uiState.value.currentSession
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.updateProductPrice(expected, newPriceIls, session)
                }
                syncEditedProduct(expected.id, result.isSuccess)
                val success = if (result.isSuccess) {
                    _uiState.update {
                        it.copy(
                            lastInventoryActionMessageAr = "تم تأكيد تعديل سعر البيع",
                            lastInventoryActionMessageEn = "Selling price change confirmed",
                            isInventoryActionError = false
                        )
                    }
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Price update rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            lastInventoryActionMessageAr = errAr,
                            lastInventoryActionMessageEn = errEn,
                            isInventoryActionError = true
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
            } catch (e: Exception) {
                val err = e.message ?: "Price update failed"
                showBanner(err, err, isError = true)
                onComplete(false)
            } finally {
                releaseActionLock()
            }
        }
        return false
    }

    fun adjustProductStock(
        productId: String,
        adjustment: Int,
        reason: String,
        operationId: String = "",
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        if (!acquireActionLock()) {
            onComplete(false)
            return false
        }

        val opId = if (operationId.isNotBlank()) operationId else _uiState.value.draftStockAdjustOperationId
        val session = _uiState.value.currentSession

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking { repository.adjustProductStock(productId, adjustment, reason, session, opId) }
                val success = if (result.isSuccess) {
                    val movement = result.getOrNull()
                    syncFromRepository()
                    val signedDelta = if (adjustment > 0) "+${WesternFormatters.formatInt(adjustment)}" else WesternFormatters.formatInt(adjustment)
                    val newStock = movement?.resultingStockExact ?: (_uiState.value.products.firstOrNull { it.id == productId }?.stockCountExact ?: BigDecimal.ZERO)
                    _uiState.update {
                        it.copy(
                            draftStockAdjustOperationId = repository.rotateDraftOperationId("inventory.adjustment"),
                            lastInventoryActionMessageAr = "تم تسجيل حركة المخزون ($signedDelta) — الرصيد الحالي: ${WesternFormatters.formatQuantity(newStock)}",
                            lastInventoryActionMessageEn = "Stock movement recorded ($signedDelta) — Current stock: ${WesternFormatters.formatQuantity(newStock)}",
                            isInventoryActionError = false
                        )
                    }
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Stock adjustment rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            lastInventoryActionMessageAr = errAr,
                            lastInventoryActionMessageEn = errEn,
                            isInventoryActionError = true
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
                return success
            } finally {
                releaseActionLock()
            }
        }

        viewModelScope.launch {
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.adjustProductStock(productId, adjustment, reason, session, opId)
                }
                val success = if (result.isSuccess) {
                    val movement = result.getOrNull()
                    syncFromRepository()
                    val signedDelta = if (adjustment > 0) "+${WesternFormatters.formatInt(adjustment)}" else WesternFormatters.formatInt(adjustment)
                    val newStock = movement?.resultingStockExact ?: (_uiState.value.products.firstOrNull { it.id == productId }?.stockCountExact ?: BigDecimal.ZERO)
                    _uiState.update {
                        it.copy(
                            draftStockAdjustOperationId = repository.rotateDraftOperationId("inventory.adjustment"),
                            lastInventoryActionMessageAr = "تم تسجيل حركة المخزون ($signedDelta) — الرصيد الحالي: ${WesternFormatters.formatQuantity(newStock)}",
                            lastInventoryActionMessageEn = "Stock movement recorded ($signedDelta) — Current stock: ${WesternFormatters.formatQuantity(newStock)}",
                            isInventoryActionError = false
                        )
                    }
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Stock adjustment rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            lastInventoryActionMessageAr = errAr,
                            lastInventoryActionMessageEn = errEn,
                            isInventoryActionError = true
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
            } catch (e: Exception) {
                val err = e.message ?: "Stock adjustment failed"
                showBanner(err, err, isError = true)
                onComplete(false)
            } finally {
                releaseActionLock()
            }
        }
        return false
    }

    fun restockProduct(productId: String, amount: Int = 10) {
        adjustProductStock(productId, amount, "إعادة تزويد سريع للرفوف (+${amount})")
    }

    private fun matchesCatalogLineEconomics(line: BasketItem, catalogProduct: Product): Boolean {
        val catalogPrice = catalogProduct.priceExact ?: BigDecimal.ZERO
        val taxMatches = (line.taxRateExact == null && catalogProduct.taxRateExact == null) ||
            (line.taxRateExact != null && catalogProduct.taxRateExact != null &&
                line.taxRateExact.compareTo(catalogProduct.taxRateExact) == 0)
        return line.product.id == catalogProduct.id &&
            line.product.productUnitId == catalogProduct.productUnitId &&
            line.product.conversionToBaseExact.compareTo(catalogProduct.conversionToBaseExact) == 0 &&
            line.unitPriceExact.compareTo(catalogPrice) == 0 &&
            line.taxRateId == catalogProduct.taxRateId &&
            taxMatches &&
            line.isTaxInclusive == catalogProduct.isTaxInclusive &&
            line.precomputedLineTotalExact == null
    }

    // POS Basket with Overselling Prevention Safeguard
    fun addProductToBasket(product: Product, count: Int = 1) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        addProductToBasket(product, BigDecimal(count))
    }

    private fun buildWarehouseScopeKey(session: UserSession = _uiState.value.currentSession): ScopedWarehouseAvailabilityKey {
        val auth = repository.currentAuthScopeSnapshot()
        return ScopedWarehouseAvailabilityKey(
            companyId = auth?.companyId?.value,
            actorId = auth?.actorId?.value,
            deviceId = auth?.deviceId?.value,
            generation = auth?.generation,
            sessionId = session.id,
            isDemoSession = session.isDemoSession,
            warehouseId = repository.activeWarehouseId()
        )
    }

    private fun resolveScopedAvailability(state: TraderUiState, product: Product): ScopedProductAvailability {
        if (state.currentSession.isDemoSession) {
            val liveProd = state.products.firstOrNull { it.id == product.id } ?: product
            return ScopedProductAvailability(
                isStockTracked = liveProd.isStockTracked,
                availableQuantityExact = liveProd.stockCountExact
            )
        }
        val liveScope = buildWarehouseScopeKey(state.currentSession)
        val retained = if (
            !state.isScopeInvalidated &&
            matchesWarehouseScope(state.warehouseAvailabilityScope, liveScope) &&
            (state.activeWarehouseScope == null || state.warehouseAvailabilityScope == state.activeWarehouseScope)
        ) {
            state.warehouseAvailabilityByProduct[product.id]
        } else {
            null
        }
        return retained ?: ScopedProductAvailability(
            isStockTracked = product.isStockTracked,
            availableQuantityExact = product.stockCountExact
        )
    }

    private fun TraderUiState.clearingScannedErrorBanner(): TraderUiState =
        if (!isBannerError) this else copy(
            lastScannedBannerAr = null,
            lastScannedBannerEn = null,
            isBannerError = false
        )

    private fun TraderUiState.clearingCheckoutError(): TraderUiState =
        copy(checkoutErrorAr = null, checkoutErrorEn = null)

    private fun TraderUiState.withCashInput(text: String): TraderUiState =
        clearingCheckoutError().copy(cashInputText = text)

    private fun applyBasketLineAddition(
        state: TraderUiState,
        targetProduct: Product,
        targetIndex: Int,
        requestedDelta: BigDecimal,
        allowNewLine: Boolean
    ): TraderUiState {
        val availability = resolveScopedAvailability(state, targetProduct)
        val allowedDelta = if (availability.isStockTracked) {
            if (availability.availableQuantityExact <= BigDecimal.ZERO) {
                return state.copy(
                    lastScannedBannerAr = "غير متوفر (نفد المخزون): ${targetProduct.nameAr}",
                    lastScannedBannerEn = "Out of stock: ${targetProduct.nameEn}",
                    isBannerError = true
                )
            }
            val unitConv = targetProduct.normalizedConversionToBase()
            val isPackaged = targetProduct.isPackagedUnit()
            val remainingBase = availability.availableQuantityExact.subtract(state.basketBaseDemandExact(targetProduct.id))
            if (remainingBase <= BigDecimal.ZERO || (isPackaged && remainingBase < unitConv)) {
                return state.copy(
                    lastScannedBannerAr = "تم الوصول للحد الأقصى لمخزون: ${targetProduct.nameAr} (${WesternFormatters.formatQuantity(availability.availableQuantityExact)})",
                    lastScannedBannerEn = "Maximum available stock reached for ${targetProduct.nameEn} (${WesternFormatters.formatQuantity(availability.availableQuantityExact)})",
                    isBannerError = true
                )
            }
            val maxAddable = if (!isPackaged) {
                remainingBase
            } else {
                remainingBase.divideToIntegralValue(unitConv)
            }
            maxAddable.coerceAtMost(requestedDelta).also {
                if (it <= BigDecimal.ZERO) return state
            }
        } else {
            requestedDelta
        }
        val updatedBasket = if (targetIndex >= 0) {
            state.basket.mapIndexed { idx, item ->
                if (idx == targetIndex) {
                    item.copy(
                        product = item.product.withScopedAvailability(availability),
                        quantity = item.quantity + allowedDelta,
                        precomputedLineTotalExact = null
                    )
                } else {
                    item
                }
            }
        } else if (allowNewLine) {
            state.basket + BasketItem(
                product = targetProduct.withScopedAvailability(availability),
                quantity = allowedDelta
            )
        } else {
            return state
        }
        return state.clearingScannedErrorBanner().copy(basket = updatedBasket)
    }

    fun addProductToBasket(product: Product, count: BigDecimal) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        if (count <= BigDecimal.ZERO) return
        _uiState.update { state ->
            val productInCatalog = state.products.firstOrNull { it.id == product.id }
                ?: state.productSearchResults?.firstOrNull { it.id == product.id }
                ?: product
            if (!state.currentSession.isDemoSession && productInCatalog.priceExact == null) {
                return@update state.copy(
                    lastScannedBannerAr = "حدد سعر البيع للصنف قبل إضافته: ${productInCatalog.nameAr}",
                    lastScannedBannerEn = "Configure a sale price before adding: ${productInCatalog.nameEn}",
                    isBannerError = true
                )
            }
            val existingIndex = state.basket.indexOfFirst { matchesCatalogLineEconomics(it, productInCatalog) }
            applyBasketLineAddition(
                state = state,
                targetProduct = productInCatalog,
                targetIndex = existingIndex,
                requestedDelta = count,
                allowNewLine = true
            )
        }
    }

    fun incrementBasketLine(lineId: String) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { state ->
            val targetIndex = state.basket.indexOfFirst { it.lineId == lineId }
            if (targetIndex < 0) return@update state
            applyBasketLineAddition(
                state = state,
                targetProduct = state.basket[targetIndex].product,
                targetIndex = targetIndex,
                requestedDelta = BigDecimal.ONE,
                allowNewLine = false
            )
        }
    }

    private fun withBasketUpdate(state: TraderUiState, updatedBasket: List<BasketItem>): TraderUiState =
        if (updatedBasket.isEmpty()) {
            state.copy(
                basket = emptyList(),
                activeRecoveryDraftId = null,
                isRecoveryStockCheckActive = false
            )
        } else {
            state.copy(basket = updatedBasket)
        }

    fun updateBasketLineQuantity(lineId: String, newQuantity: BigDecimal): Boolean {
        if (!ensureActiveScope()) return false
        val normalizedQty = newQuantity.stripTrailingZeros()
        if (!isValidPositiveQuantityScaleAndMagnitude(normalizedQty)) {
            showBanner(
                ar = "يرجى إدخال كمية صالحة أكبر من صفر (حتى 6 منازل عشرية)",
                en = "Enter a valid quantity greater than zero (up to 6 decimal places)",
                isError = true
            )
            return false
        }
        val current = _uiState.value
        if (current.isPaymentUnverifiedHold || current.isSubmittingSale || current.isResumingDraft) return false
        var succeeded = false
        _uiState.update { state ->
            succeeded = false
            if (state.isPaymentUnverifiedHold || state.isSubmittingSale || state.isResumingDraft) return@update state
            val targetIndex = state.basket.indexOfFirst { it.lineId == lineId }
            if (targetIndex < 0) return@update state
            val targetItem = state.basket[targetIndex]
            val unitConv = targetItem.product.normalizedConversionToBase()
            if (targetItem.product.isPackagedUnit() && normalizedQty.scale() > 0) {
                return@update state.copy(
                    lastScannedBannerAr = "الكميات الكسرية غير مسموحة لوحدات العبوة — أدخل عدداً صحيحاً",
                    lastScannedBannerEn = "Fractional quantities are not allowed for packaged units — enter a whole number",
                    isBannerError = true
                )
            }
            if (normalizedQty.compareTo(targetItem.quantity) == 0) {
                succeeded = true
                return@update state
            }
            val avail = resolveScopedAvailability(state, targetItem.product)
            val isReducing = normalizedQty < targetItem.quantity
            if (avail.isStockTracked && !isReducing) {
                val remainingBase = state.remainingBaseForLine(targetItem, avail.availableQuantityExact)
                if (normalizedQty.multiply(unitConv) > remainingBase) {
                    val maxLineQty = maxUnitQuantityForBaseStock(remainingBase, unitConv)
                    val maxText = formatQuantityWithUnit(maxLineQty, targetItem.product, state.language)
                    return@update state.copy(
                        lastScannedBannerAr = "الكمية المطلوبة تتجاوز المتاح (${targetItem.product.nameAr}: $maxText)",
                        lastScannedBannerEn = "Requested quantity exceeds available (${targetItem.product.nameEn}: $maxText)",
                        isBannerError = true
                    )
                }
            }
            val updated = state.basket.mapIndexed { idx, item ->
                if (idx == targetIndex) {
                    item.copy(
                        product = if (avail.isStockTracked) item.product.withScopedAvailability(avail) else item.product,
                        quantity = normalizedQty,
                        precomputedLineTotalExact = null
                    )
                } else {
                    item
                }
            }
            succeeded = true
            state.clearingScannedErrorBanner().clearingCheckoutError().copy(basket = updated)
        }
        return succeeded
    }

    private fun decrementBasketLineAt(state: TraderUiState, targetIndex: Int): TraderUiState {
        if (targetIndex < 0) return state
        val updatedBasket = state.basket.mapIndexedNotNull { idx, item ->
            if (idx != targetIndex) {
                item
            } else if (item.quantity > BigDecimal.ONE) {
                item.copy(quantity = item.quantity - BigDecimal.ONE, precomputedLineTotalExact = null)
            } else {
                null
            }
        }
        return withBasketUpdate(state, updatedBasket)
    }

    fun decrementBasketLine(lineId: String) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { state ->
            decrementBasketLineAt(state, state.basket.indexOfFirst { it.lineId == lineId })
        }
    }

    fun removeBasketLine(lineId: String) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { state ->
            withBasketUpdate(state, state.basket.filterNot { it.lineId == lineId })
        }
    }

    fun decrementProductInBasket(productId: String) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { state ->
            val target = state.catalogDecrementTarget(productId) ?: return@update state
            decrementBasketLineAt(state, state.basket.indexOf(target))
        }
    }

    fun removeProductFromBasket(productId: String) {
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { state ->
            withBasketUpdate(state, state.basket.filterNot { it.product.id == productId })
        }
    }

    private fun resetSaleBasketState(state: TraderUiState): TraderUiState =
        state.copy(
            basket = emptyList(),
            activeRecoveryDraftId = null,
            isRecoveryStockCheckActive = false,
            currentSaleClientEventId = java.util.UUID.randomUUID().toString(),
            saleSessionId = state.saleSessionId + 1,
            discountPreset = DiscountPreset.NONE,
            customDiscountText = "",
            customerNote = "",
            selectedCustomerId = null,
            cashInputText = "",
            isSubmittingSale = false,
            checkoutErrorAr = null,
            checkoutErrorEn = null
        )

    fun clearBasket() {
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale || _uiState.value.isResumingDraft) return
        _uiState.update(::resetSaleBasketState)
    }

    fun openCustomItemDialog(open: Boolean) {
        val state = _uiState.value
        if (!state.currentSession.isDemoSession) {
            if (open && (!ensureActiveScope() || !state.currentSession.canEditProducts() ||
                    state.isPaymentUnverifiedHold || state.isSubmittingSale || state.isActionBusy)) return
            if (open && state.isNetworkOffline) {
                showBanner("إضافة صنف تحتاج إلى اتصال", "Connect to add a product", isError = true)
                return
            }
        }
        if (!open || !state.isCustomItemDialogOpen) catalogForm = CatalogForm()
        _uiState.update { it.copy(isCustomItemDialogOpen = open) }
    }

    internal var catalogForm = CatalogForm()
        private set

    internal fun updateCatalogEntry(session: UserSession, entry: CatalogEntry) {
        val state = _uiState.value
        if (ensureActiveScope() && state.isCustomItemDialogOpen && session == state.currentSession &&
            session.canEditProducts() && !session.isDemoSession && !state.isActionBusy) {
            catalogForm.entry = if (session.canViewCost()) entry else entry.copy(cost = "")
        }
    }

    internal val catalogUnits get() = productionRepository?.bootstrapUnits.orEmpty()

    internal suspend fun pendingCatalogCreation(): CatalogCreation? {
        val state = _uiState.value
        check(ensureActiveScope() && state.isCustomItemDialogOpen && state.currentSession.canEditProducts())
        val draft = checkNotNull(productionRepository).pendingCatalogCreation()
        check(ensureActiveScope() && _uiState.value.currentSession == state.currentSession)
        return draft
    }

    internal fun createCatalogProduct(input: CatalogCreation) {
        val form = catalogForm
        val state = _uiState.value
        val live = productionRepository
        if (live == null || !ensureActiveScope() || state.isNetworkOffline ||
            !state.isCustomItemDialogOpen || !state.currentSession.canEditProducts() ||
            (input.cost != null && !state.currentSession.canViewCost()) || !acquireActionLock()) {
            form.failed(input, rejected = false)
            return
        }
        viewModelScope.launch {
            try {
                val result = live.createCatalogProduct(input)
                if (!ensureActiveScope() || catalogForm !== form || _uiState.value.currentSession != state.currentSession) return@launch
                openCustomItemDialog(false)
                if (result.inCatalog) {
                    showBanner("تم حفظ الصنف بلا مخزون", "Product saved without opening stock")
                } else {
                    _uiState.update { it.copy(readStatus = it.readStatus - TraderScreen.PRODUCTS_CATALOG) }
                    showBanner("تم حفظ الصنف. حدّث دليل الأصناف لعرضه.", "Product saved. Refresh the catalog to see it.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!ensureActiveScope() || catalogForm !== form || _uiState.value.currentSession != state.currentSession) return@launch
                form.failed(input, rejected = error is MobileMerchantApiClient.ProductCreationRejected)
            } finally {
                releaseActionLock()
            }
        }
    }

    fun addCustomQuickItem(nameInput: String, priceInput: String) {
        if (!_uiState.value.currentSession.isDemoSession) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        val sanitized = WesternFormatters.sanitizeWesternDigits(priceInput)
        val priceExact = try { BigDecimal(sanitized) } catch (_: Exception) { null } ?: return
        if (priceExact <= BigDecimal.ZERO) return
        val cleanName = nameInput.trim()
        val index = customItemCounter++
        val nameAr = cleanName.ifEmpty { "مادة سريعة #$index" }
        val nameEn = cleanName.ifEmpty { "Quick Line #$index" }
        // Truthful modeling: permissible non-stock line with 0 invented cost and 0 invented stock
        val customProduct = Product(
            id = "custom_${System.currentTimeMillis()}_$index",
            nameAr = nameAr,
            nameEn = nameEn,
            category = ProductCategory.PANTRY,
            barcode = String.format(java.util.Locale.US, "625999000%04d", index),
            priceExact = priceExact,
            costExact = BigDecimal.ZERO,
            unitAr = "مادة سريعة",
            unitEn = "Quick Line",
            stockCountExact = BigDecimal.ZERO,
            accentHex = 0xFF1D4E89,
            isStockTracked = false // Permissible non-stock line
        )
        val save: suspend () -> Unit = {
            val result = repository.addCustomProduct(customProduct)
            result.onSuccess { saved ->
                syncFromRepository()
                addProductToBasket(saved, 1)
                _uiState.update { it.copy(isCustomItemDialogOpen = false) }
            }.onFailure {
                showBanner("تعذر حفظ الصنف", "Could not save item", isError = true)
            }
        }
        if (repository is OfflineDemoTraderRepository) kotlinx.coroutines.runBlocking { save() }
        else viewModelScope.launch { save() }
    }

    // Barcode Scanner & Flashlight Hardware Control
    private var scanJob: Job? = null

    fun setScannerSheetOpen(open: Boolean) {
        if (!open) scanJob?.cancel()
        _uiState.update { it.copy(isScannerSheetOpen = open) }
    }

    fun toggleFlashlight() {
        _uiState.update { it.copy(isFlashlightOn = !it.isFlashlightOn) }
    }

    fun updateManualBarcodeInput(input: String) {
        if (input != _uiState.value.manualBarcodeInput) scanJob?.cancel()
        _uiState.update { it.copy(manualBarcodeInput = if (it.currentSession.isDemoSession) WesternFormatters.sanitizeWesternDigits(input) else input) }
    }

    fun simulateBarcodeScan(product: Product) {
        if (!ensureActiveScope()) return
        val currentState = _uiState.value
        if (currentState.isPaymentUnverifiedHold || currentState.isSubmittingSale) return
        if (!currentState.currentSession.isDemoSession) {
            requestSaleScan(product.barcode.ifEmpty { product.catalogBarcodeHint.orEmpty() }, product)
            return
        }
        applyScan(product)
    }

    private fun requestSaleScan(code: String, selected: Product? = null): Boolean {
        val production = productionRepository ?: return false
        val start = _uiState.value
        if (scanJob?.isActive == true || start.isActionBusy || start.isSubmittingSale ||
            start.isPaymentUnverifiedHold || !MerchantAction.SALE.allowed(start.currentSession)) return false
        scanJob = viewModelScope.launch {
            val verified = try {
                production.resolveSaleBarcode(code)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val now = _uiState.value
            if (!ensureActiveScope() || now.currentSession != start.currentSession ||
                now.saleSessionId != start.saleSessionId || now.currentScreen != start.currentScreen ||
                now.isActionBusy || now.isSubmittingSale ||
                now.isPaymentUnverifiedHold || now.manualBarcodeInput != start.manualBarcodeInput) return@launch
            val local = now.products + now.productSearchResults.orEmpty() + listOfNotNull(selected)
            if (verified == null || verified.productUnitId == null || local.any {
                    if (it.id != verified.id) it.barcode == code || it.catalogBarcodeHint == code
                    else it.productUnitId != verified.productUnitId ||
                        it.conversionToBaseExact.compareTo(verified.conversionToBaseExact) != 0 ||
                        (it.barcode.isNotEmpty() && it.barcode != code)
                } || (selected != null && selected.id != verified.id)) {
                showBanner("تعذر تأكيد الباركود والوحدة. اختر الصنف يدوياً",
                    "Could not verify barcode and unit. Select the product manually.", isError = true)
                return@launch
            }
            applyScan(verified)
            if (selected == null) _uiState.update { it.copy(manualBarcodeInput = "") }
        }
        return true
    }

    private fun applyScan(product: Product) {
        val currentState = _uiState.value
        val productInCatalog = currentState.products.firstOrNull { it.id == product.id }
            ?: currentState.productSearchResults?.firstOrNull { it.id == product.id }
            ?: product
        val demandBefore = currentState.basketBaseDemandExact(productInCatalog.id)
        addProductToBasket(productInCatalog, 1)
        val afterState = _uiState.value
        if (afterState.isBannerError || afterState.basketBaseDemandExact(productInCatalog.id) <= demandBefore) {
            return
        }
        val matchingLine = afterState.basket.singleCatalogLine(productInCatalog)
            ?.takeIf { matchesCatalogLineEconomics(it, productInCatalog) }
        val currencyCode = afterState.businessInfo.defaultCurrency
        val priceFormatted = if (productInCatalog.priceExact != null) {
            StitchBidiUtils.formatHumanMoney2dp(productInCatalog.priceExact, currencyCode, afterState.language)
        } else {
            afterState.language.tr("بدون سعر", "Unpriced")
        }
        if (matchingLine != null && matchingLine.quantity > BigDecimal.ONE) {
            val newQtyText = WesternFormatters.formatQuantity(matchingLine.quantity)
            showBanner(
                ar = "تم مسح (×$newQtyText في السلة): ${productInCatalog.nameAr} ($priceFormatted)",
                en = "Scanned (×$newQtyText in basket): ${productInCatalog.nameEn} ($priceFormatted)",
                isError = false
            )
        } else {
            showBanner(
                ar = "تم مسح: ${productInCatalog.nameAr} ($priceFormatted)",
                en = "Scanned: ${productInCatalog.nameEn} ($priceFormatted)",
                isError = false
            )
        }
        _uiState.update { it.copy(scanCountSession = it.scanCountSession + 1) }
    }

    fun simulateRandomBarcodeScan() {
        if (!_uiState.value.currentSession.isDemoSession) return
        if (!ensureActiveScope()) return
        val state = _uiState.value
        if (state.isPaymentUnverifiedHold || state.isSubmittingSale) return
        val catalog = state.products
        if (catalog.isEmpty()) return
        val available = catalog.filter { product ->
            val avail = resolveScopedAvailability(state, product)
            val conv = product.normalizedConversionToBase()
            !avail.isStockTracked || state.basketBaseDemandExact(product.id).add(conv) <= avail.availableQuantityExact
        }
        val chosen = (available.ifEmpty { catalog }).random()
        simulateBarcodeScan(chosen)
    }

    fun submitManualBarcode(): Boolean {
        if (!ensureActiveScope()) return false
        val state = _uiState.value
        val demo = state.currentSession.isDemoSession
        val code = if (demo) WesternFormatters.sanitizeWesternDigits(state.manualBarcodeInput.trim()) else state.manualBarcodeInput
        if (code.isBlank()) return false
        if (!demo) return requestSaleScan(code)
        val candidates = state.products + state.productSearchResults.orEmpty()
        val matched = (candidates + state.basket.map { it.product }).distinctBy { it.id }.firstOrNull {
            it.barcode.isNotBlank() && it.barcode.endsWith(code)
        }
        return if (matched != null) {
            simulateBarcodeScan(matched)
            _uiState.update { it.copy(manualBarcodeInput = "") }
            true
        } else {
            showBanner(
                ar = "لم يتم العثور على باركود: $code",
                en = "Barcode not found: $code",
                isError = true
            )
            false
        }
    }

    private fun applyLineTax(taxId: String?, matches: (BasketItem) -> Boolean) {
        if (!ensureActiveScope()) return
        val production = productionRepository ?: return
        val tax = taxId?.let { id -> production.bootstrapTaxes.singleOrNull { it.id.value == id } ?: return }
        _uiState.update { state ->
            if (state.isPaymentUnverifiedHold || state.isSubmittingSale) return@update state
            state.copy(
                basket = state.basket.map { item ->
                    if (!matches(item)) item else item.copy(
                        taxRateId = tax?.id?.value,
                        taxRateExact = tax?.rate?.value ?: BigDecimal.ZERO,
                        isTaxInclusive = tax?.calculation == "inclusive",
                        precomputedLineTotalExact = null
                    )
                },
                cashInputText = ""
            )
        }
    }

    fun selectBasketLineTax(lineId: String, taxId: String?) =
        applyLineTax(taxId) { it.lineId == lineId }

    fun selectSaleLineTax(productId: String, taxId: String?) =
        applyLineTax(taxId) { it.product.id == productId }

    // Discounts & Customer Notes
    fun selectDiscountPreset(preset: DiscountPreset) {
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { state ->
            state.withCashInput("").copy(
                discountPreset = preset,
                customDiscountText = if (preset != DiscountPreset.CUSTOM_ILS) "" else state.customDiscountText
            )
        }
    }

    fun updateCustomDiscountText(text: String) {
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        val sanitized = WesternFormatters.sanitizeWesternDigits(text)
        _uiState.update {
            it.withCashInput("").copy(
                discountPreset = DiscountPreset.CUSTOM_ILS,
                customDiscountText = sanitized
            )
        }
    }

    fun updateCustomerNote(note: String) {
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        _uiState.update { it.copy(customerNote = note) }
    }

    // A tap can carry an object captured before a read or even before a denial.
    // Resolve by identity, never by the presence of a non-null amount.
    private fun currentCustomer(row: Customer): Customer? {
        val live = productionRepository ?: return row
        val state = _uiState.value
        val access = live.customerDirectoryAccess.value
        if (access.denied || state.customerDirectoryRevision != access.revision) return null
        return live.getCustomers().firstOrNull { it.id == row.id }
            ?: state.customerSearchResults?.firstOrNull { it.id == row.id }
            ?: state.selectedCustomerForDetail?.takeIf { it.id == row.id }
            ?: state.customers.firstOrNull { it.id == row.id }
            ?: row.takeIf { access.revision == 0L }
    }

    private fun currentSupplier(row: Supplier): Supplier? {
        val live = productionRepository ?: return row
        val state = _uiState.value
        val access = live.supplierDirectoryAccess.value
        if (access.denied || state.supplierDirectoryRevision != access.revision) return null
        return live.getSuppliers().firstOrNull { it.id == row.id }
            ?: state.supplierSearchResults?.firstOrNull { it.id == row.id }
            ?: state.selectedSupplierForDetail?.takeIf { it.id == row.id }
            ?: row.takeIf { access.revision == 0L }
    }

    fun assignCustomerToSale(customer: Customer?) {
        if (customer != null && (customersDenied || !_uiState.value.currentSession.canReadCustomers())) return
        if (!ensureActiveScope()) return
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        val chosen = customer?.let { currentCustomer(it) ?: return }
        _uiState.update { state ->
            val currentNote = state.customerNote.trim()
            val wasPreviousCustomerName = state.customers.any {
                it.nameAr == currentNote || it.nameEn == currentNote
            }
            val updatedNote = if (wasPreviousCustomerName) "" else state.customerNote
            val updatedCustomers = when {
                chosen == null -> state.customers
                state.customers.none { it.id == chosen.id } -> state.customers + chosen
                else -> state.customers.map {
                    if (it.id != chosen.id) it
                    else if (productionRepository != null) chosen.copy(isWalkIn = chosen.isWalkIn || it.isWalkIn)
                    else it.copy(
                        nameAr = chosen.nameAr, nameEn = chosen.nameEn, phone = chosen.phone, code = chosen.code,
                        isWalkIn = chosen.isWalkIn || it.isWalkIn
                    )
                }
            }
            state.clearingCheckoutError().copy(
                customers = updatedCustomers,
                selectedCustomerId = chosen?.id,
                customerNote = updatedNote
            )
        }
        if (chosen != null && _uiState.value.selectedCustomer?.isDetailLoaded != true && repository !is OfflineDemoTraderRepository) {
            val revision = _uiState.value.customerDirectoryRevision
            viewModelScope.launch {
                if (productionRepository != null && productionRepository.customerDirectoryAccess.value.revision != revision) return@launch
                try {
                    repository.loadCustomerDetail(chosen.id)
                } catch (_: Exception) {}
            }
        }
    }

    fun dismissCheckoutError() {
        _uiState.update { it.clearingCheckoutError() }
    }

    // Cash Payment & Native / Quick Tender Entry
    private fun exactCashEntry(state: TraderUiState): String? =
        if (state.isPaymentUnverifiedHold || state.cashTotalExceedsLimit || state.saleBlock(paid = true) != null) null
        else PaymentDecimalConsistency.cashEntryText(
            state.basketNetTotalExact, state.businessInfo.defaultCurrencyMinorUnits
        )

    private fun canEditTender(): Boolean {
        val state = _uiState.value
        if (state.isPaymentUnverifiedHold || state.isSubmittingSale) return false
        state.saleBlock(paid = true)?.let { return failCheckoutValidation(it.ar, it.en) }
        return true
    }

    fun setCashExactAmount() {
        if (!canEditTender()) return
        _uiState.update { state ->
            val entry = exactCashEntry(state)
            if (entry == null && state.cashTotalExceedsLimit) {
                state.copy(
                    checkoutErrorAr = state.cashTotalLimitMessage(AppLanguage.AR),
                    checkoutErrorEn = state.cashTotalLimitMessage(AppLanguage.EN)
                )
            } else if (entry == null) {
                val totalFormatted = StitchBidiUtils.formatHumanMoney2dp(
                    state.basketNetTotalExact, state.businessInfo.defaultCurrency, state.language
                )
                val ar = "المبلغ ($totalFormatted) يحتوي على كسور تتجاوز دقة النقد بهذه العملة. ${state.cashFractionAdvice(AppLanguage.AR)}"
                val en = "Amount ($totalFormatted) exceeds the cash decimal limit for this currency. ${state.cashFractionAdvice(AppLanguage.EN)}"
                state.copy(
                    checkoutErrorAr = ar,
                    checkoutErrorEn = en
                )
            } else {
                state.withCashInput(entry)
            }
        }
    }

    fun setCashQuickDenomination(amountIls: Int) {
        if (!canEditTender()) return
        _uiState.update { it.withCashInput(amountIls.toString()) }
    }

    fun addCashIncrement(deltaIls: Int) {
        if (!canEditTender()) return
        _uiState.update { state ->
            val next = state.cashTenderedExact + BigDecimal.valueOf(deltaIls.toLong())
            state.withCashInput(next.stripTrailingZeros().toPlainString())
        }
    }

    fun updateCashInputText(rawInput: String) {
        if (!canEditTender()) return
        val edit = WesternFormatters.decimalEdit(rawInput)
        _uiState.update { it.withCashInput(edit) }
    }

    fun onCashKeypadPress(key: String) {
        if (!canEditTender()) return
        _uiState.update { state ->
            val current = state.cashInputText
            val updated = when (key) {
                "C" -> ""
                "BACK" -> if (current.isNotEmpty()) current.dropLast(1) else ""
                "." -> {
                    if (current.contains(".")) current
                    else if (current.isEmpty()) "0."
                    else "$current."
                }
                else -> {
                    val base = if (current == "0" || current == exactCashEntry(state)) {
                        ""
                    } else {
                        current
                    }
                    val candidate = base + key
                    val parts = candidate.split(".")
                    if (parts.size == 2 && parts[1].length > 2) current
                    else if (candidate.length > 8) current
                    else candidate
                }
            }
            state.withCashInput(updated)
        }
    }

    private fun isInvoiceCanonicallyConfirmed(
        invoice: InvoiceRecord,
        expectedClientEventId: String?
    ): Boolean {
        if (expectedClientEventId.isNullOrBlank() || invoice.clientEventId != expectedClientEventId) {
            return false
        }
        if (repository is OfflineDemoTraderRepository) {
            return invoice.outboxStatus != "PENDING_SYNC"
        }
        val status = invoice.outboxStatus ?: return false
        if (!status.equals("CONFIRMED", ignoreCase = true) &&
            !status.equals(com.example.data.mobile.outbox.OutboxStatus.CONFIRMED.wireValue, ignoreCase = true)
        ) {
            return false
        }
        if (invoice.serverInvoiceUlid.isNullOrBlank()) {
            return false
        }
        val isPureCredit = !invoice.isPaidInFull && invoice.cashReceivedExact.compareTo(BigDecimal.ZERO) == 0
        if (!isPureCredit && invoice.serverPaymentUlid.isNullOrBlank()) {
            return false
        }
        return true
    }

    private fun failCheckoutValidation(ar: String, en: String): Boolean {
        _uiState.update { it.copy(checkoutErrorAr = ar, checkoutErrorEn = en) }
        showBanner(ar = ar, en = en, isError = true)
        return false
    }

    private fun ensureRecoveryReadyForCheckout(state: TraderUiState): Boolean {
        if (state.isSaleQueueLocked && !state.isPaymentUnverifiedHold) {
            return failCheckoutValidation(state.saleLockMessage(AppLanguage.AR), state.saleLockMessage(AppLanguage.EN))
        }
        if (state.needsCustomerDecision && !state.isPaymentUnverifiedHold) {
            return failCheckoutValidation(
                ar = "الزبون المحدّد غير متاح. راجع الزبون في الفاتورة قبل الدفع.",
                en = "The selected customer is unavailable. Review the customer on the invoice before payment."
            )
        }
        if (!state.isDraftRecoveryActive) return true
        val liveScope = buildWarehouseScopeKey(state.currentSession)
        if (state.hasRecoveryScopeMismatch || !matchesWarehouseScope(state.warehouseAvailabilityScope, liveScope)) {
            return failCheckoutValidation(
                ar = "تغيّر نطاق الجلسة أو المستودع منذ فتح المسودة — ألغِ التعديل ثم أعد فتح المسودة للتحقق",
                en = "Session or warehouse changed since opening draft — cancel adjustment and reopen draft to verify"
            )
        }
        val firstInsufficientProductId = state.insufficientStockProductIds.firstOrNull()
        if (firstInsufficientProductId != null) {
            val badItem = state.basket.first { it.product.id == firstInsufficientProductId }
            val availQty = state.scopedAvailabilityFor(badItem.product).availableQuantityExact
            val availInUnit = maxUnitQuantityForBaseStock(availQty, badItem.product.normalizedConversionToBase())
            val availableText = formatQuantityWithUnit(availInUnit, badItem.product, state.language)
            return failCheckoutValidation(
                ar = "المخزون غير كافٍ للصنف «${badItem.product.nameAr}» (المتاح: $availableText) — أنقص الكمية أو احذف الصنف",
                en = "Insufficient stock for \"${badItem.product.nameEn}\" (available: $availableText) — reduce quantity or remove item"
            )
        }
        return true
    }

    // Final Sale Posting via Repository
    fun completeCashSale(asCreditDebt: Boolean = false) = submitSale(asCreditDebt, null)

    fun completePartialSale(review: PartialSaleReview) = submitSale(false, review)

    private fun submitSale(asCreditDebt: Boolean, partial: PartialSaleReview?) {
        if (!ensureActiveScope()) return
        val state = _uiState.value
        if (state.basket.isEmpty() || state.isSubmittingSale || state.isActionBusy || state.isResumingDraft) return
        val currency = state.businessInfo.defaultCurrency
        if (state.isPaymentUnverifiedHold) {
            showBanner(
                ar = "العملية قيد التحقق — يرجى الانتظار لتأكيد الدفع",
                en = "Payment pending verification — awaiting confirmation",
                isError = true
            )
            return
        }

        if (!ensureRecoveryReadyForCheckout(state)) return

        if (state.hasUnresolvedSaleTax) {
            showBanner("اختر ضريبة كل صنف", "Select a tax treatment for each item", isError = true)
            return
        }

        // Safeguard 0: Rejection of unsupported nonzero discounts in authenticated production V2
        if (state.hasUnsupportedProductionDiscount) {
            failCheckoutValidation(
                ar = "الخصومات غير مدعومة في إصدار نقطة البيع الحالي — يرجى إزالة الخصم للمتابعة",
                en = "Discounts are not supported in the current POS version — please remove the discount to proceed"
            )
            return
        }

        state.saleBlock(paid = !asCreditDebt)?.let {
            failCheckoutValidation(it.ar, it.en)
            return
        }

        if (!asCreditDebt && state.hasInvalidTender) {
            failCheckoutValidation(
                ar = "راجع المبلغ المقبوض. اكتب المبلغ دون فواصل الآلاف.",
                en = "Check the cash received. Enter the amount without thousands separators."
            )
            return
        }

        // Safeguard 0b: Block unrepresentable collection before tender with clear message
        if (!asCreditDebt && partial == null && state.cashTotalExceedsLimit) {
            failCheckoutValidation(
                ar = state.cashTotalLimitMessage(AppLanguage.AR),
                en = state.cashTotalLimitMessage(AppLanguage.EN)
            )
            return
        }
        if (!asCreditDebt && !state.cashTotalFitsPrecision) {
            val totalFormatted = StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, state.language)
            failCheckoutValidation(
                ar = "المبلغ ($totalFormatted) يحتوي على كسور تتجاوز دقة النقد بهذه العملة. ${state.cashFractionAdvice(AppLanguage.AR)}",
                en = "Amount ($totalFormatted) exceeds the cash decimal limit for this currency. ${state.cashFractionAdvice(AppLanguage.EN)}"
            )
            return
        }

        if (partial != null && state.partialSaleReview() != partial) {
            failCheckoutValidation(
                ar = "تغيّرت بيانات البيع أو تعذّر السداد الجزئي. تحقق من الاتصال والزبون والمبلغ ثم راجع البيع.",
                en = "Partial payment unavailable. Check your connection, customer and amount, then review again."
            )
            return
        }

        // A short cash tender never implicitly creates customer debt.
        if (partial == null && !asCreditDebt && !state.isCashSufficient) {
            val shortfall = StitchBidiUtils.formatHumanMoney2dp(state.remainingUnpaidExact, currency, state.language)
            val totalFormatted = StitchBidiUtils.formatHumanMoney2dp(state.basketNetTotalExact, currency, state.language)
            failCheckoutValidation(
                ar = "النقد المستلم ناقص بمقدار $shortfall — استلم كامل المبلغ ($totalFormatted) أو اختر الترحيل الآجل لزبون مسجل",
                en = "Cash received is short by $shortfall — collect full $totalFormatted or post on a customer account"
            )
            return
        }

        // Safeguard 2: Credit sale requires a registered customer account
        if (asCreditDebt && state.selectedCustomer?.isWalkIn != false) {
            failCheckoutValidation(
                ar = "البيع على الحساب يتطلب تحديد حساب زبون مسجل أولاً",
                en = "Credit sale requires selecting a registered customer account first"
            )
            return
        }

        // Safeguard 3: Credit sale blocked if customer has a configured credit limit but balance is unknown
        if (asCreditDebt && state.selectedCustomer?.creditLimitExact != null && !state.isCustomerBalanceKnown) {
            failCheckoutValidation(
                ar = "البيع الآجل غير متاح لأن رصيد الزبون الحالي غير معروف للتحقق من سقف الائتمان",
                en = "Credit sale blocked because customer balance is unknown to verify credit limit"
            )
            return
        }

        // Safeguard 4: Credit sale blocked if credit would exceed limit
        if (asCreditDebt && state.wouldCreditExceedCustomerLimit) {
            val excess = StitchBidiUtils.formatHumanMoney2dp(state.creditCeilingExcessExact, currency, state.language)
            failCheckoutValidation(
                ar = "متوقف لتجاوز سقف الدين بمقدار $excess",
                en = "Credit blocked: Over limit by $excess"
            )
            return
        }

        val tenderedExact: BigDecimal
        val changeExact: BigDecimal
        val remainingDebtExact: BigDecimal
        val isPaidInFull: Boolean

        if (partial != null) {
            tenderedExact = partial.cash
            changeExact = BigDecimal.ZERO
            remainingDebtExact = partial.due
            isPaidInFull = false
        } else if (asCreditDebt) {
            // Truthful full-credit sale: 0.00 cash into drawer, 100% of netTotal recorded as customer debt
            tenderedExact = BigDecimal.ZERO
            changeExact = BigDecimal.ZERO
            remainingDebtExact = state.basketNetTotalExact
            isPaidInFull = (remainingDebtExact.compareTo(BigDecimal.ZERO) == 0)
        } else {
            tenderedExact = state.cashTenderedExact
            changeExact = state.changeDueExact
            remainingDebtExact = BigDecimal.ZERO
            isPaidInFull = true
        }

        val nextNumber = (state.invoices.maxOfOrNull { it.invoiceNumber } ?: 1040) + 1
        val timestamp = WesternFormatters.currentTimestamp()
        val linkedCustomer = state.selectedCustomer
        val noteTrimmed = state.customerNote.trim()
        val customerName = when {
            linkedCustomer != null && noteTrimmed.isNotEmpty() &&
                noteTrimmed != linkedCustomer.nameAr && noteTrimmed != linkedCustomer.nameEn ->
                "${linkedCustomer.name(state.language)} • $noteTrimmed"
            linkedCustomer != null ->
                linkedCustomer.name(state.language)
            noteTrimmed.isNotEmpty() ->
                noteTrimmed
            else ->
                state.language.tr("زبون نقدي", "Walk-in Customer")
        }

        val currencyMinorUnits = state.businessInfo.defaultCurrencyMinorUnits.coerceIn(0, 6)
        val taxExact = state.basket.fold(java.math.BigDecimal.ZERO) { acc, item ->
            acc.add(
                if (item.hasResolvedTax) {
                    item.calculateLine(currencyMinorUnits).taxAmount.value
                } else {
                    java.math.BigDecimal.ZERO
                }
            )
        }

        val newInvoice = InvoiceRecord(
            id = "inv_$nextNumber",
            invoiceNumber = nextNumber,
            timestamp = timestamp,
            items = state.basket,
            subtotalExact = state.basketSubtotalExact,
            discountExact = state.calculatedDiscountExact,
            netTotalExact = state.basketNetTotalExact,
            cashReceivedExact = tenderedExact,
            changeReturnedExact = changeExact,
            customerId = state.selectedCustomerId,
            customerNote = customerName,
            cashierNameAr = state.currentSession.name,
            cashierNameEn = state.currentSession.name,
            isPaidInFull = isPaidInFull,
            remainingDebitExact = remainingDebtExact,
            printCount = 0,
            clientEventId = state.currentSaleClientEventId,
            currency = state.businessInfo.defaultCurrency,
            currencyMinorUnits = state.businessInfo.defaultCurrencyMinorUnits,
            taxExact = taxExact
        )

        if (!_uiState.compareAndSet(state, state.copy(isSubmittingSale = true, isActionBusy = true))) return
        val complete: suspend () -> Unit = complete@{
            try {
                // Authoritative posting through the repository contract
                val result = repository.recordSale(newInvoice)
                if (result.isSuccess) {
                    val recorded = result.getOrNull()
                    if (recorded != null && isInvoiceCanonicallyConfirmed(recorded, state.currentSaleClientEventId)) {
                        showConfirmedSale(recorded)
                    } else if (recorded != null && recorded.localReceiptNumber != null) {
                        showOfflineCompletedSale(recorded)
                    } else {
                        showHeldSale(recorded ?: newInvoice.copy(outboxStatus = "PENDING_SYNC"))
                        showBanner(
                            ar = "العملية قيد التحقق — يرجى الانتظار لتأكيد الدفع",
                            en = "Payment pending verification — awaiting confirmation",
                            isError = false
                        )
                    }
                } else {
                    if (state.isOfflineSalesCapabilityEnabled) refreshOfflineLeaseState()
                    if (recoverSales != null && restoreSaleHold(recoverSales, keepDraftWhenEmpty = true)) return@complete
                    val rawErr = result.exceptionOrNull()?.message ?: "Sale rejected by domain engine"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            isSubmittingSale = false,
                            isActionBusy = false,
                            checkoutErrorAr = errAr,
                            checkoutErrorEn = errEn
                        )
                    }
                    showBanner(ar = errAr, en = errEn, isError = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (state.isOfflineSalesCapabilityEnabled) refreshOfflineLeaseState()
                if (recoverSales != null && restoreSaleHold(recoverSales, keepDraftWhenEmpty = true)) return@complete
                val msg = e.message ?: "Sale failed"
                _uiState.update {
                    it.copy(
                        isSubmittingSale = false,
                        isActionBusy = false,
                        checkoutErrorAr = msg,
                        checkoutErrorEn = msg
                    )
                }
                showBanner(ar = msg, en = msg, isError = true)
            }
        }
        if (repository is OfflineDemoTraderRepository) kotlinx.coroutines.runBlocking { complete() }
        else viewModelScope.launch { complete() }
    }

    private fun showHeldSale(invoice: InvoiceRecord?, retry: HeldSaleRetry? = null, queueLocked: Boolean = false) {
        _uiState.update { current ->
            val locked = queueLocked || current.isSaleQueueLocked || invoice?.outboxStatus == "auth_blocked"
            val denied = !locked && invoice?.clientEventId != null &&
                invoice.outboxStatus in setOf("pending", "unknown_ack", "in_flight") &&
                invoice.clientEventId == recoverSales?.deniedSaleRetryEventId
            current.copy(
                activeReceipt = invoice,
                isSaleQueueLocked = locked,
                isSaleRetryDenied = denied,
                heldSaleRetry = retry?.takeUnless { locked || denied || current.isNetworkOffline || current.isScopeInvalidated },
                isPaymentUnverifiedHold = true,
                isNewlyCompletedSale = false,
                basket = invoice?.items ?: current.basket,
                currentSaleClientEventId = invoice?.clientEventId ?: current.currentSaleClientEventId,
                selectedCustomerId = invoice?.customerId,
                currentScreen = TraderScreen.CASH_PAYMENT,
                isSubmittingSale = false,
                isActionBusy = false,
                checkoutErrorAr = when {
                    locked -> current.saleLockMessage(AppLanguage.AR)
                    denied -> current.saleRetryDeniedMessage(AppLanguage.AR)
                    invoice?.outboxStatus == "rejected" -> "رُفض البيع. يلزم تأكيد معالجة النقد."
                    else -> "تعذر تأكيد حالة البيع. تحقق من حالة الدفع."
                },
                checkoutErrorEn = when {
                    locked -> current.saleLockMessage(AppLanguage.EN)
                    denied -> current.saleRetryDeniedMessage(AppLanguage.EN)
                    invoice?.outboxStatus == "rejected" -> "Sale rejected. Cash handling needs acknowledgement."
                    else -> "Sale confirmation is unavailable. Check payment status."
                }
            )
        }
    }

    private suspend fun restoreSaleHold(
        production: ProductionTraderRepository,
        keepDraftWhenEmpty: Boolean = false
    ): Boolean {
        val captured = _uiState.value
        val authScope = repository.currentAuthScopeSnapshot()
        val restored = production.restoreSaleCheckout()
        if (!ensureActiveScope()) return true
        val current = _uiState.value
        if (current.isScopeInvalidated || repository.currentAuthScopeSnapshot() != authScope ||
            current.currentSession != captured.currentSession || current.saleSessionId != captured.saleSessionId ||
            current.currentSaleClientEventId != captured.currentSaleClientEventId || current.activeReceipt != captured.activeReceipt
        ) return true
        val checkout = restored.getOrNull()
        val locked = checkout?.queueLocked == true
        if (checkout == null || checkout.held != null) {
            showHeldSale(checkout?.held, queueLocked = locked)
            return true
        }
        // An empty locked queue is a checkout restriction, not an unanswered payment.
        _uiState.update {
            it.copy(
                isSaleQueueLocked = locked,
                isPaymentUnverifiedHold = false,
                isSubmittingSale = if (keepDraftWhenEmpty && !locked) it.isSubmittingSale else false,
                isActionBusy = if (keepDraftWhenEmpty && !locked) it.isActionBusy else false,
                checkoutErrorAr = if (locked) it.saleLockMessage(AppLanguage.AR) else null,
                checkoutErrorEn = if (locked) it.saleLockMessage(AppLanguage.EN) else null
            )
        }
        return locked
    }

    fun acknowledgeRejectedSale() {
        if (!ensureActiveScope()) return
        val state = _uiState.value
        if (state.isSaleQueueLocked || !state.isPaymentUnverifiedHold || state.isSubmittingSale || state.activeReceipt?.outboxStatus != "rejected") return
        val eventId = state.activeReceipt.clientEventId ?: return
        val production = recoverSales ?: return
        val authScope = repository.currentAuthScopeSnapshot()
        if (!_uiState.compareAndSet(state, state.copy(isSubmittingSale = true))) return
        viewModelScope.launch {
            val acknowledged = production.acknowledgeRejectedSale(eventId).isSuccess
            if (!ensureActiveScope()) return@launch
            _uiState.update { current ->
                if (current.isScopeInvalidated || repository.currentAuthScopeSnapshot() != authScope ||
                    current.currentSession != state.currentSession || current.saleSessionId != state.saleSessionId ||
                    current.currentSaleClientEventId != state.currentSaleClientEventId ||
                    current.activeReceipt != state.activeReceipt || !current.isPaymentUnverifiedHold || !current.isSubmittingSale
                ) current
                else if (acknowledged) current.copy(activeReceipt = null, isPaymentUnverifiedHold = false,
                    isSubmittingSale = false, isActionBusy = false, currentScreen = TraderScreen.NEW_SALE, cashInputText = "",
                    currentSaleClientEventId = java.util.UUID.randomUUID().toString(),
                    saleSessionId = current.saleSessionId + 1, checkoutErrorAr = null, checkoutErrorEn = null)
                else current.copy(isSubmittingSale = false, isActionBusy = false)
            }
        }
    }

    fun checkHeldSaleStatus() = resolveHeldSale(null)

    fun retryHeldSale(choice: HeldSaleRetry) = resolveHeldSale(choice)

    private fun resolveHeldSale(choice: HeldSaleRetry?) {
        if (!ensureActiveScope()) return
        val authScope = repository.currentAuthScopeSnapshot()
        val state = _uiState.value
        if (state.isSaleQueueLocked || !state.isPaymentUnverifiedHold || state.isSubmittingSale) return
        val receipt = state.activeReceipt
        if (choice != null && (choice !== state.heldSaleRetry || recoverSales == null ||
                state.isScopeInvalidated || state.currentSession.isDemoSession || state.isNetworkOffline ||
                state.isOfflineSyncing || state.currentScreen != TraderScreen.CASH_PAYMENT ||
                !MerchantAction.SALE.allowed(state.currentSession) || choice.eventId != state.currentSaleClientEventId ||
                receipt == null || choice.eventId != receipt.clientEventId || choice.digest != receipt.salePayloadDigest ||
                receipt.outboxStatus !in setOf("pending", "in_flight", "unknown_ack"))
        ) return
        if (!_uiState.compareAndSet(state, state.copy(isSubmittingSale = true, heldSaleRetry = null))) return
        viewModelScope.launch {
            if (receipt == null) {
                if (recoverSales != null) restoreSaleHold(recoverSales)
                else _uiState.update { it.copy(isSubmittingSale = false) }
                return@launch
            }
            val eventId = receipt.clientEventId
            val lookup = if (choice == null && eventId != null)
                recoverSales?.checkHeldSaleForRecovery(eventId)?.getOrNull() else null
            val checked = when {
                choice != null -> recoverSales?.retryHeldSale(choice)?.getOrNull()
                recoverSales != null -> lookup?.invoice
                else -> repository.getInvoices().firstOrNull { isInvoiceCanonicallyConfirmed(it, eventId) }
            }
            if (!ensureActiveScope()) return@launch
            val current = _uiState.value
            if (current.isScopeInvalidated || repository.currentAuthScopeSnapshot() != authScope ||
                current.currentSession != state.currentSession || current.saleSessionId != state.saleSessionId ||
                current.currentSaleClientEventId != state.currentSaleClientEventId ||
                current.activeReceipt?.clientEventId != receipt.clientEventId ||
                current.activeReceipt?.salePayloadDigest != receipt.salePayloadDigest ||
                !current.isPaymentUnverifiedHold || !current.isSubmittingSale
            ) return@launch
            if (checked == null || checked.clientEventId != eventId ||
                (recoverSales != null && checked.salePayloadDigest != receipt.salePayloadDigest)
            ) {
                showHeldSale(receipt)
                return@launch
            }
            if (!isInvoiceCanonicallyConfirmed(checked, eventId)) {
                showHeldSale(checked, lookup?.retry)
                return@launch
            }

            showConfirmedSale(checked)
        }
    }

    private fun TraderUiState.withResetPrinterPreview(): TraderUiState {
        val printer = connectedPrinter
        val ready = printer != null && printer.isPaired
        return copy(
            printerStatus = if (ready) PrinterStatus.READY else PrinterStatus.DISCONNECTED,
            printProgressFraction = 0f,
            printProgressStepAr = if (ready) {
                "وضع المحاكاة: جاهز لمعاينة الطباعة عبر ${printer!!.name} (${receiptPaperWidthMm}mm)"
            } else {
                "وضع المحاكاة: لا توجد طابعة متصلة — اختر طابعة أو شارك النص"
            },
            printProgressStepEn = if (ready) {
                "Simulation mode: Ready for print preview via ${printer!!.name} (${receiptPaperWidthMm}mm)"
            } else {
                "Simulation mode: No printer connected — select a printer or share text"
            }
        )
    }

    private fun commitCompletedSaleReceipt(receipt: InvoiceRecord) {
        invoiceDetailGeneration++
        syncFromRepository()
        _uiState.update { current ->
            resetSaleBasketState(current).withResetPrinterPreview().copy(
                activeReceipt = receipt,
                selectedInvoiceDetail = null,
                isLoadingInvoiceDetail = false,
                isNewlyCompletedSale = true,
                isPaymentUnverifiedHold = false,
                receiptShareCount = 0,
                receiptCopyCount = 0,
                lastSharedReceiptText = null,
                warehouseAvailabilityByProduct = deductConfirmedSaleFromRetainedAvailability(current, receipt.items),
                savedDrafts = current.activeRecoveryDraftId?.let { id -> current.savedDrafts.filterNot { it.id == id } } ?: current.savedDrafts,
                isActionBusy = false,
                currentScreen = TraderScreen.RECEIPT,
                screenHistory = listOf(TraderScreen.HOME)
            )
        }
    }

    private fun showConfirmedSale(receipt: InvoiceRecord) =
        commitCompletedSaleReceipt(receipt)

    fun openInvoiceReceipt(invoice: InvoiceRecord) {
        if (_uiState.value.isPaymentUnverifiedHold || _uiState.value.isSubmittingSale) return
        if (!ensureActiveScope() || (_uiState.value.invoiceHistoryRestricted && invoice.isServerInvoice)) return
        val readDetail = repository !is OfflineDemoTraderRepository && invoice.serverInvoiceUlid != null
        invoiceDetailGeneration++
        _uiState.update { state ->
            state.withResetPrinterPreview().copy(
                activeReceipt = invoice,
                selectedInvoiceDetail = null,
                isLoadingInvoiceDetail = readDetail,
                isNewlyCompletedSale = false,
                receiptShareCount = 0,
                receiptCopyCount = 0,
                lastSharedReceiptText = null,
                currentScreen = TraderScreen.RECEIPT,
                screenHistory = (state.screenHistory + state.currentScreen).takeLast(8)
            )
        }
        if (readDetail) invoice.serverInvoiceUlid?.let { loadInvoiceDetail(it) }
    }

    private fun deductConfirmedSaleFromRetainedAvailability(
        state: TraderUiState,
        soldItems: List<BasketItem>
    ): Map<String, ScopedProductAvailability> {
        if (state.warehouseAvailabilityByProduct.isEmpty() || soldItems.isEmpty()) {
            return state.warehouseAvailabilityByProduct
        }
        val soldDemandByProduct = mutableMapOf<String, BigDecimal>()
        for (item in soldItems) {
            val demand = item.quantity.multiply(item.product.normalizedConversionToBase())
            soldDemandByProduct[item.product.id] =
                (soldDemandByProduct[item.product.id] ?: BigDecimal.ZERO).add(demand)
        }
        return state.warehouseAvailabilityByProduct.mapValues { (productId, avail) ->
            val soldDemand = soldDemandByProduct[productId]
            if (soldDemand == null || !avail.isStockTracked) {
                avail
            } else {
                avail.copy(
                    availableQuantityExact = avail.availableQuantityExact.subtract(soldDemand)
                        .coerceAtLeast(BigDecimal.ZERO)
                )
            }
        }
    }

    internal fun clearOfflineSyncMessage() {
        _uiState.update { it.copy(offlineConfirmedCount = 0, offlineSyncFailed = false) }
    }

    private fun showOfflineCompletedSale(receipt: InvoiceRecord) {
        clearOfflineSyncMessage()
        // Retire the spent limit before allowing a new basket, even if the read is slow.
        refreshOfflineLeaseState()
        commitCompletedSaleReceipt(receipt)
    }

    fun setOfflineSalesCapabilityEnabled(enabled: Boolean) {
        if (repository is ProductionTraderRepository) {
            repository.isOfflineSalesCapabilityEnabled = enabled
        }
        _uiState.update { it.copy(isOfflineSalesCapabilityEnabled = enabled) }
        refreshOfflineLeaseState()
    }

    fun setNetworkOffline(isOffline: Boolean) {
        if (repository is ProductionTraderRepository) {
            repository.isNetworkOffline = isOffline
        }
        _uiState.update {
            it.copy(isNetworkOffline = isOffline, heldSaleRetry = if (isOffline) null else it.heldSaleRetry)
        }
    }

    // A deep sleep can advance elapsedRealtime before the delayed coroutine resumes.
    internal fun expireOfflineTenderIfNeeded() {
        _uiState.update { current ->
            if (current.offlineTender != null &&
                SystemClock.elapsedRealtime() >= current.offlineTender.deadlineElapsed
            ) current.copy(activeOfflineSaleLease = null, offlineTender = null) else current
        }
    }

    private var offlineSummaryJob: Job? = null
    private var preparingOfflineLease = false

    internal fun setPreparingOfflineLease(preparing: Boolean) {
        preparingOfflineLease = preparing
        refreshOfflineLeaseState()
    }

    fun refreshOfflineLeaseState() {
        if (repository !is ProductionTraderRepository || !ensureActiveScope()) return
        val scope = repository.currentAuthScopeSnapshot()
        offlineSummaryJob?.cancel()
        _uiState.update {
            // A fast resume can replace the reviewed snapshot and finish before the next frame.
            it.copy(
                activeOfflineSaleLease = null, offlineTender = null, checkingOfflineTender = true,
                offlineRefreshRevision = it.offlineRefreshRevision + 1
            )
        }
        // A resume or status tap must not republish the old lease during replacement.
        if (preparingOfflineLease) return
        offlineSummaryJob = viewModelScope.launch {
            try {
                val summary = repository.offlineQueueSummary()
                val tender = repository.tenderLease()
                ensureActive()
                if (!ensureActiveScope() || repository.currentAuthScopeSnapshot() != scope) return@launch
                _uiState.update { current ->
                    if (current.isScopeInvalidated) current else current.copy(
                        isOfflineSalesCapabilityEnabled = repository.isOfflineSalesCapabilityEnabled,
                        isNetworkOffline = repository.isNetworkOffline,
                        activeOfflineSaleLease = tender?.lease,
                        offlineTender = tender,
                        checkingOfflineTender = false,
                        offlineQueue = summary,
                        offlineQueueUnavailable = false
                    )
                }
                // Recompose open tender even if the cashier makes no further edits.
                if (tender != null) {
                    delay(tender.deadlineElapsed - SystemClock.elapsedRealtime())
                    expireOfflineTenderIfNeeded()
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ensureActive()
                if (ensureActiveScope() && repository.currentAuthScopeSnapshot() == scope) {
                    _uiState.update {
                        it.copy(offlineQueue = null, activeOfflineSaleLease = null,
                            offlineTender = null, checkingOfflineTender = false, offlineQueueUnavailable = true)
                    }
                }
            }
        }
    }

    fun syncOfflineSales() {
        if (repository !is ProductionTraderRepository || !ensureActiveScope()) return
        val state = _uiState.value
        if (state.isScopeInvalidated || state.isOfflineSyncing || state.isNetworkOffline ||
            state.isSubmittingSale || state.isPaymentUnverifiedHold || state.offlineQueue?.canSync != true) return
        val scope = repository.currentAuthScopeSnapshot()
        if (!_uiState.compareAndSet(state, state.copy(isOfflineSyncing = true, offlineSyncFailed = false, offlineConfirmedCount = 0))) return
        viewModelScope.launch {
            val batch = try {
                repository.syncOfflineSales().getOrThrow()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!ensureActiveScope() || repository.currentAuthScopeSnapshot() != scope) return@launch
            _uiState.update { current ->
                if (current.isScopeInvalidated) current else current.copy(
                    isOfflineSyncing = false,
                    offlineSyncFailed = batch == null || batch.authBlocked || batch.membershipDenied ||
                        batch.stoppedEarly || batch.timeoutCount > 0,
                    offlineConfirmedCount = batch?.confirmedCount ?: 0,
                    offlineQueue = null
                )
            }
            refreshOfflineLeaseState()
        }
    }

    fun startFreshSale() {
        val state = _uiState.value
        if ((state.isSubmittingSale && !state.isPaymentUnverifiedHold) || state.isResumingDraft) return
        if (state.isPaymentUnverifiedHold) {
            navigateTo(TraderScreen.NEW_SALE)
            return
        }
        clearBasket()
        _uiState.update { state ->
            state.copy(
                currentScreen = TraderScreen.NEW_SALE,
                screenHistory = listOf(TraderScreen.HOME)
            )
        }
    }

    private suspend fun <T : Any> partyDetail(
        delivery: ProductionTraderRepository.PartyDelivery<T, *>?,
        fetch: suspend () -> Result<T>,
        show: (T) -> Unit
    ) {
        delivery.use { live ->
            val result = fetch()
            if (!ensureActiveScope()) return
            val detail = result.getOrNull() ?: return
            if (live == null) show(detail) else live.detail(detail, show)
        }
    }

    // Customer Ledger & Debt Collections
    fun selectCustomerForDetail(customer: Customer) {
        if (customersDenied) return
        if (!_uiState.value.currentSession.canReadCustomers()) return
        if (!ensureActiveScope()) return
        val chosen = currentCustomer(customer) ?: return
        val isLive = repository !is OfflineDemoTraderRepository
        customerDetailJob?.cancel()
        customerStatementJob?.cancel()
        customerStatementGeneration++
        val detailGen = ++customerDetailGeneration
        _uiState.update { state ->
            state.copy(
                selectedCustomerForDetail = chosen,
                selectedCustomerStatement = null,
                isLoadingCustomerStatement = isLive && canReadStatement(state.currentSession),
                customerStatementError = null,
                customerBalanceMessageId = null,
                lastCustomerPaymentMessageAr = null,
                lastCustomerPaymentMessageEn = null,
                currentScreen = TraderScreen.CUSTOMER_DETAIL,
                screenHistory = (state.screenHistory + state.currentScreen).takeLast(8)
            )
        }
        if (isLive) {
            loadCustomerStatement(chosen.id)
            val revision = _uiState.value.customerDirectoryRevision
            customerDetailJob = viewModelScope.launch {
                if (productionRepository != null && productionRepository.customerDirectoryAccess.value.revision != revision) return@launch
                try {
                    partyDetail(productionRepository?.customerPartyDelivery(), {
                        repository.getCustomerDetail(chosen.id)
                    }) { detail ->
                        _uiState.update { current ->
                            if (detailGen != customerDetailGeneration || !current.currentSession.canReadCustomers() ||
                                current.selectedCustomerForDetail?.id != detail.id) current
                            else current.copy(
                                selectedCustomerForDetail = detail,
                                customerSearchResults = current.customerSearchResults?.map {
                                    if (it.id == detail.id) detail else it
                                }
                            )
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    if (!repository.isScopeActive()) ensureActiveScope()
                }
            }
        }
    }

    fun openPaymentCollectionDialog(open: Boolean) {
        if (!open) {
            resetCustomerSettlementTargets()
            _uiState.update {
                it.copy(
                    isPaymentCollectionDialogOpen = false,
                    customerPaymentError = null
                )
            }
            return
        }
        if (!ensureActiveScope()) return
        showCustomerCollection(_uiState.value.selectedCustomerForDetail)
    }

    fun openPaymentCollectionForCustomer(customer: Customer) {
        if (!_uiState.value.currentSession.canReadCustomers() || !ensureActiveScope()) return
        showCustomerCollection(customer)
    }

    private fun showCustomerCollection(customer: Customer?) {
        val session = _uiState.value.currentSession
        if (customersDenied || !session.canReadCustomers() || !MerchantAction.COLLECT.allowed(session)) return
        val chosen = customer?.let { currentCustomer(it) ?: return }
        if (chosen != null) loadCustomerSettlementTargets(chosen.id, resetPagination = true)
        prepareCustomerPaymentDraft()
        val changed = chosen?.id != _uiState.value.selectedCustomerForDetail?.id
        if (changed) {
            customerStatementGeneration++
            customerStatementJob?.cancel()
        }
        _uiState.update { state ->
            state.copy(
                selectedCustomerForDetail = chosen,
                selectedCustomerStatement = state.selectedCustomerStatement.takeUnless { changed },
                isLoadingCustomerStatement = !changed && state.isLoadingCustomerStatement,
                customerStatementError = state.customerStatementError.takeUnless { changed },
                isPaymentCollectionDialogOpen = true,
                customerBalanceMessageId = null,
                lastCustomerPaymentMessageAr = null,
                lastCustomerPaymentMessageEn = null
            )
        }
    }

    fun dismissCustomerFeedback() {
        _uiState.update {
            it.copy(
                customerPaymentCheck = null,
                customerBalanceMessageId = null,
                lastCustomerPaymentMessageAr = null,
                lastCustomerPaymentMessageEn = null
            )
        }
    }

    fun confirmCustomerCollection(
        customerId: String,
        amount: BigDecimal,
        note: String,
        paymentId: String,
        allocations: List<PaymentAllocationInput> = emptyList(),
        onComplete: (Boolean) -> Unit = {}
    ): Boolean = confirmCustomerCollectionResult(
        customerId = customerId,
        amount = amount,
        note = note,
        paymentId = paymentId,
        allocations = allocations
    ) { res ->
        onComplete(res.isSuccess)
    }

    fun confirmCustomerCollectionResult(
        customerId: String,
        amount: BigDecimal,
        note: String,
        paymentId: String,
        allocations: List<PaymentAllocationInput> = emptyList(),
        onComplete: (Result<CustomerTransaction>) -> Unit = {}
    ): Boolean {
        if (!ensureActiveScope() || !MerchantAction.COLLECT.allowed(_uiState.value.currentSession)) {
            onComplete(Result.failure(SecurityException("Unauthorized or inactive session")))
            return false
        }
        val access = productionRepository?.customerDirectoryAccess?.value
        return recordCustomerPayment(
            customerId = customerId,
            amount = amount,
            note = note,
            paymentId = paymentId,
            cashAccountId = null,
            paymentDate = null,
            allocations = allocations
        ) { res ->
            if (res.isSuccess && !customersDenied && productionRepository?.customerDirectoryAccess?.value == access) {
                navigateTo(TraderScreen.CUSTOMER_DETAIL)
                if (repository !is OfflineDemoTraderRepository && !_uiState.value.currentSession.isDemoSession) {
                    loadCustomerStatement(customerId)
                }
            }
            onComplete(res)
        }
    }

    fun confirmCustomerCollection(
        customerId: String,
        paymentAmountIls: Double,
        note: String,
        paymentId: String,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean = confirmCustomerCollection(
        customerId = customerId,
        amount = BigDecimal(paymentAmountIls.toString()),
        note = note,
        paymentId = paymentId,
        allocations = emptyList(),
        onComplete = onComplete
    )

    fun recordCustomerPayment(
        customerId: String,
        paymentAmountIls: Double,
        note: String,
        paymentId: String = "",
        onComplete: (Boolean) -> Unit = {}
    ): Boolean = recordCustomerPayment(
        customerId = customerId,
        amount = BigDecimal(paymentAmountIls.toString()),
        note = note,
        paymentId = paymentId,
        cashAccountId = null,
        paymentDate = null,
        allocations = emptyList()
    ) { res ->
        onComplete(res.isSuccess)
    }

    fun recordCustomerPayment(
        customerId: String,
        amount: BigDecimal,
        note: String,
        paymentId: String = "",
        cashAccountId: String? = null,
        paymentDate: String? = null,
        allocations: List<PaymentAllocationInput> = emptyList(),
        onComplete: (Result<CustomerTransaction>) -> Unit = {}
    ): Boolean {
        if (repository is ProductionTraderRepository &&
            (!ensureActiveScope() || customersDenied || !MerchantAction.COLLECT.allowed(_uiState.value.currentSession))) {
            val err = Result.failure<CustomerTransaction>(SecurityException("Payment permission is unavailable"))
            onComplete(err)
            return false
        }
        if (_uiState.value.isCustomerPaymentSubmitting || !acquireActionLock()) {
            val err = Result.failure<CustomerTransaction>(IllegalStateException("Action in progress"))
            onComplete(err)
            return false
        }
        val pid = if (repository is ProductionTraderRepository) {
            val persistedDraftId = repository.getDraftOperationId("customer_payment")
            if (paymentId.isNotBlank() && paymentId != persistedDraftId) {
                releaseActionLock()
                val currentLang = _uiState.value.language
                val errEn = "Payment operation ID mismatch with persisted draft"
                val errAr = "تعارض معرّف العملية مع المسودة المحفوظة"
                val localized = currentLang.tr(errAr, errEn)
                _uiState.update {
                    it.copy(
                        draftCustomerPaymentOperationId = persistedDraftId,
                        activeCustomerPaymentDraft = repository.getActiveDraftPayload("customer_payment"),
                        isCustomerPaymentRecovering = repository.isDraftRecovering("customer_payment"),
                        customerPaymentError = PaymentFormError(customerId, localized)
                    )
                }
                showBanner(errAr, errEn, isError = true)
                onComplete(Result.failure(IllegalStateException(errEn)))
                return false
            }
            persistedDraftId
        } else {
            if (paymentId.isNotBlank()) paymentId else _uiState.value.draftCustomerPaymentOperationId
        }
        val currencyMinorUnits = _uiState.value.businessInfo.defaultCurrencyMinorUnits
        val amountExact = try {
            amount.setScale(currencyMinorUnits, RoundingMode.UNNECESSARY)
        } catch (e: ArithmeticException) {
            releaseActionLock()
            val errAr = "دقة المبلغ تتجاوز الحد المسموح ($currencyMinorUnits خانات)"
            val errEn = "Amount precision exceeds allowed limit ($currencyMinorUnits decimals)"
            val localized = _uiState.value.language.tr(errAr, errEn)
            _uiState.update { it.copy(customerPaymentError = PaymentFormError(customerId, localized)) }
            showBanner(errAr, errEn, isError = true)
            val err = Result.failure<CustomerTransaction>(IllegalArgumentException(errEn))
            onComplete(err)
            return false
        }

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking {
                    repository.recordCustomerPayment(
                        customerId = customerId,
                        amount = amountExact,
                        note = note,
                        paymentId = pid,
                        cashAccountId = cashAccountId,
                        paymentDate = paymentDate,
                        allocations = allocations
                    )
                }
                if (result.isSuccess) {
                    val tx = result.getOrThrow()
                    syncCustomers()
                    _uiState.update { state ->
                        val update = state.afterCustomerCollection(tx, tx.runningBalanceExact)
                        state.copy(
                            draftCustomerPaymentOperationId = repository.rotateDraftOperationId("customer_payment"),
                            isPaymentCollectionDialogOpen = false,
                            isCustomerPaymentSubmitting = false,
                            customerPaymentError = null,
                            selectedCustomerForDetail = update.selected,
                            customerSearchResults = update.results,
                            lastCustomerPaymentMessageAr = update.message?.ar,
                            lastCustomerPaymentMessageEn = update.message?.en
                        )
                    }
                } else {
                    val err = result.exceptionOrNull()?.message.orEmpty()
                    _uiState.update { it.copy(isCustomerPaymentSubmitting = false, customerPaymentError = PaymentFormError(customerId, paymentProblem(err, it.language))) }
                    showBanner(paymentProblem(err, AppLanguage.AR), paymentProblem(err, AppLanguage.EN), isError = true)
                }
                onComplete(result)
                return result.isSuccess
            } finally {
                releaseActionLock()
            }
        }

        _uiState.update {
            it.copy(
                isCustomerPaymentSubmitting = true,
                customerPaymentError = null,
                draftCustomerPaymentOperationId = pid
            )
        }

        val session = _uiState.value.currentSession
        val feedback = productionRepository?.customerPaymentFeedback(customerId)
        viewModelScope.launch {
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.recordCustomerPayment(
                        customerId = customerId,
                        amount = amountExact,
                        note = note,
                        paymentId = pid,
                        cashAccountId = cashAccountId,
                        paymentDate = paymentDate,
                        allocations = allocations
                    )
                }
                if (result.isSuccess) {
                    val tx = result.getOrThrow()
                    val nextDraftId = if (repository is ProductionTraderRepository) {
                        repository.getDraftOperationId("customer_payment")
                    } else {
                        repository.rotateDraftOperationId("customer_payment")
                    }
                    val nextActiveDraft = repository.getActiveDraftPayload("customer_payment")
                    val nextRecovering = repository.isDraftRecovering("customer_payment")
                    _uiState.update { state ->
                        state.copy(
                            draftCustomerPaymentOperationId = nextDraftId,
                            activeCustomerPaymentDraft = nextActiveDraft,
                            isCustomerPaymentRecovering = nextRecovering,
                            isCustomerPaymentSubmitting = false,
                            customerPaymentError = null,
                            isPaymentCollectionDialogOpen = false
                        )
                    }
                    fun show(balance: BigDecimal?) {
                        val directory = repository.getCustomers()
                        _uiState.update { state ->
                            if (state.currentSession != session || !session.canReadCustomers()) return@update state
                            val latest = state.copy(
                                customers = directory, customerTransactions = repository.getCustomerTransactions()
                            )
                            val update = latest.afterCustomerCollection(tx, balance)
                            latest.copy(
                                selectedCustomerForDetail = update.selected,
                                customerSearchResults = update.results,
                                customerBalanceMessageId = customerId.takeIf { update.message != null && balance != null },
                                lastCustomerPaymentMessageAr = update.message?.ar,
                                lastCustomerPaymentMessageEn = update.message?.en
                            )
                        }
                    }
                    if (feedback == null) show(tx.runningBalanceExact)
                    else if (repository.isScopeActive()) feedback.publish(::show)
                } else {
                    val err = result.exceptionOrNull()?.message.orEmpty()
                    val isScopeActive = repository.isScopeActive()
                    val currentDraftId = if (isScopeActive) repository.getDraftOperationId("customer_payment") else _uiState.value.draftCustomerPaymentOperationId
                    val activeDraft = if (isScopeActive) repository.getActiveDraftPayload("customer_payment") else null
                    val stillRecovering = if (isScopeActive) repository.isDraftRecovering("customer_payment") else false
                    _uiState.update {
                        it.copy(
                            draftCustomerPaymentOperationId = currentDraftId,
                            activeCustomerPaymentDraft = activeDraft,
                            isCustomerPaymentRecovering = stillRecovering,
                            isCustomerPaymentSubmitting = false,
                            customerPaymentError = PaymentFormError(customerId, paymentProblem(err, it.language),
                                (result.exceptionOrNull() as? ProductionTraderRepository.PaymentRejected)?.operationId)
                        )
                    }
                    showBanner(paymentProblem(err, AppLanguage.AR), paymentProblem(err, AppLanguage.EN), isError = true)
                }
                onComplete(result)
            } catch (e: Exception) {
                val err = e.message.orEmpty()
                val isScopeActive = repository.isScopeActive()
                val currentDraftId = if (isScopeActive) repository.getDraftOperationId("customer_payment") else _uiState.value.draftCustomerPaymentOperationId
                val activeDraft = if (isScopeActive) repository.getActiveDraftPayload("customer_payment") else null
                val stillRecovering = if (isScopeActive) repository.isDraftRecovering("customer_payment") else false
                _uiState.update {
                    it.copy(
                        draftCustomerPaymentOperationId = currentDraftId,
                        activeCustomerPaymentDraft = activeDraft,
                        isCustomerPaymentRecovering = stillRecovering,
                        isCustomerPaymentSubmitting = false,
                        customerPaymentError = PaymentFormError(customerId, paymentProblem(err, it.language))
                    )
                }
                showBanner(paymentProblem(err, AppLanguage.AR), paymentProblem(err, AppLanguage.EN), isError = true)
                onComplete(Result.failure(e))
            } finally {
                releaseActionLock()
            }
        }.invokeOnCompletion { feedback?.close() }
        return true
    }

    private fun canManageCustomers(): Boolean {
        val state = _uiState.value
        return !state.isScopeInvalidated && ensureActiveScope() && MerchantAction.CUSTOMER.canOpen(state.currentSession)
    }

    private fun canCreateCustomer() = !_uiState.value.customerCreationDenied && canManageCustomers()

    fun createCustomer(name: String, phone: String, address: String, onComplete: (Boolean) -> Unit = {}) {
        if (!canCreateCustomer() || !acquireActionLock()) {
            onComplete(false)
            return
        }

        val opId = _uiState.value.draftCustomerCreateOperationId

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking { repository.createCustomer(name, phone, address, opId) }
                val success = if (result.isSuccess) {
                    val created = result.getOrNull()
                    syncCustomers()
                    val nextOpId = repository.rotateDraftOperationId("customer_create")
                    _uiState.update {
                        it.copy(
                            draftCustomerCreateOperationId = nextOpId,
                            customerCreateFormId = UUID.randomUUID().toString(),
                            isAddCustomerDialogOpen = false,
                            activeCustomerCreateDraft = null,
                            isCustomerCreateRecovering = false,
                            customerBalanceMessageId = null,
                            lastCustomerPaymentMessageAr = if (created != null) "تمت إضافة الزبون «${created.nameAr}» إلى دفتر الحسابات" else null,
                            lastCustomerPaymentMessageEn = if (created != null) "Added customer \"${created.nameEn}\" to ledger" else null
                        )
                    }
                    _uiState.value.customerSearchQuery.takeIf { it.isNotBlank() }?.let(::searchCustomers)
                    true
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Customer creation failed"
                    showBanner(err, err, isError = true)
                    false
                }
                onComplete(success)
            } finally {
                releaseActionLock()
            }
            return
        }

        val editingSession = _uiState.value.currentSession
        viewModelScope.launch {
            fun stillEditing() = canCreateCustomer() && _uiState.value.currentSession == editingSession
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.createCustomer(name, phone, address, opId)
                }
                if (!stillEditing()) return@launch
                val success = if (result.isSuccess) {
                    val created = result.getOrNull()
                    syncCustomers()
                    val nextOpId = if (productionRepository != null) repository.getDraftOperationId("customer_create")
                        else repository.rotateDraftOperationId("customer_create")
                    _uiState.update {
                        it.copy(
                            draftCustomerCreateOperationId = nextOpId,
                            customerCreateFormId = UUID.randomUUID().toString(),
                            isAddCustomerDialogOpen = false,
                            activeCustomerCreateDraft = null,
                            isCustomerCreateRecovering = false,
                            customerBalanceMessageId = null,
                            lastCustomerPaymentMessageAr = if (created != null) "تمت إضافة الزبون «${created.nameAr}» إلى دفتر الحسابات" else null,
                            lastCustomerPaymentMessageEn = if (created != null) "Added customer \"${created.nameEn}\" to ledger" else null
                        )
                    }
                    _uiState.value.customerSearchQuery.takeIf { it.isNotBlank() }?.let(::searchCustomers)
                    true
                } else {
                    val rejection = result.exceptionOrNull() as? ProductionTraderRepository.CustomerCreationRejected
                    refreshCustomerForm(rejected = rejection?.operationId == opId)
                    if (!_uiState.value.customerCreationDenied) {
                        val err = result.exceptionOrNull()?.message ?: "Customer creation failed"
                        showBanner(err, err, isError = true)
                    }
                    false
                }
                onComplete(success)
            } catch (e: Exception) {
                if (!stillEditing()) return@launch
                refreshCustomerForm()
                val err = e.message ?: "Customer creation failed"
                showBanner(err, err, isError = true)
                onComplete(false)
            } finally {
                releaseActionLock()
            }
        }
    }

    private fun refreshCustomerForm(open: Boolean = false, rejected: Boolean = false) {
        val form = "customer_create"
        val restored = try {
            val pending = repository.getActiveDraftRecord(form)
            val recovering = pending != null || repository.isDraftRecovering(form)
            // The store returns the pending ID or replaces a terminal intent atomically.
            val operation = pending?.commandId ?: if (rejected || (open && productionRepository != null)) {
                repository.getDraftOperationId(form)
            } else null
            val payload = if (recovering) repository.getActiveDraftPayload(form) else null
            Triple(operation, recovering, payload)
        } catch (_: Exception) {
            // If storage cannot establish what was sent, leave the editor locked.
            Triple(null, true, null)
        }
        if (!canCreateCustomer()) return
        val (operation, recovering, payload) = restored
        _uiState.update {
            it.copy(
                isAddCustomerDialogOpen = open || it.isAddCustomerDialogOpen,
                draftCustomerCreateOperationId = operation ?: it.draftCustomerCreateOperationId,
                activeCustomerCreateDraft = payload,
                customerCreationDenied = productionRepository?.customerCreationDenied == true,
                isCustomerCreateRecovering = recovering
            )
        }
    }

    fun openAddCustomerDialog(open: Boolean) {
        if (open) {
            if (!canCreateCustomer()) return
            refreshCustomerForm(open = true)
        } else {
            _uiState.update {
                it.copy(
                    isAddCustomerDialogOpen = false,
                    activeCustomerCreateDraft = null,
                    isCustomerCreateRecovering = false
                )
            }
        }
    }

    fun prepareSupplierCreateDraft() {
        val payload = repository.getActiveDraftPayload("supplier_create")
        val isRecovering = repository.isDraftRecovering("supplier_create")
        _uiState.update {
            it.copy(
                activeSupplierCreateDraft = payload,
                isSupplierCreateRecovering = isRecovering
            )
        }
    }

    fun verifyPendingPayment(supplier: Boolean, operation: String) {
        val state = _uiState.value
        if (!ensureActiveScope() || !state.currentSession.canVerifyPayment(supplier)) return
        val pending = if (supplier) state.isSupplierPaymentRecovering && !state.isSupplierPaymentSubmitting &&
            state.draftSupplierPaymentOperationId == operation
        else state.isCustomerPaymentRecovering && !state.isCustomerPaymentSubmitting &&
            state.draftCustomerPaymentOperationId == operation
        if (!pending) return

        val form = if (supplier) "supplier_payment" else "customer_payment"
        _uiState.update { if (supplier) it.copy(isSupplierPaymentSubmitting = true) else it.copy(isCustomerPaymentSubmitting = true) }
        viewModelScope.launch {
            fun applyBalance(receipt: com.example.data.VerifiedPayment) {
                if (!repository.isScopeActive()) return
                _uiState.update { latest ->
                    val draft = if (supplier) latest.draftSupplierPaymentOperationId else latest.draftCustomerPaymentOperationId
                    if (draft != operation || latest.currentSession != state.currentSession ||
                        !latest.currentSession.canVerifyPayment(supplier) ||
                        (supplier && !latest.currentSession.canReadVendorBalances())) latest
                    else latest.withVerifiedPayment(receipt)
                }
            }
            val result = try {
                if (productionRepository != null) productionRepository.verifyPendingPayment(form, operation, ::applyBalance)
                else repository.verifyPendingPayment(form, operation).onSuccess { it?.let(::applyBalance) }
            } finally {
                _uiState.update {
                    if (supplier) it.copy(isSupplierPaymentSubmitting = false)
                    else it.copy(isCustomerPaymentSubmitting = false)
                }
            }
            if (!ensureActiveScope() || _uiState.value.currentSession != state.currentSession) return@launch
            val current = _uiState.value
            if (operation != (if (supplier) current.draftSupplierPaymentOperationId else current.draftCustomerPaymentOperationId)) return@launch
            val screen = if (supplier) TraderScreen.SUPPLIERS else TraderScreen.CUSTOMERS
            val receipt = result.getOrNull()
            val confirmed = receipt != null
            val error = result.exceptionOrNull()?.message.orEmpty()
            fun message(lang: AppLanguage): String = when {
                confirmed -> lang.tr("الدفعة مسجّلة. لم نرسل دفعة جديدة.", "Payment confirmed. No new payment was sent.")
                result.isFailure -> paymentProblem(error, lang)
                else -> lang.tr("لم نجد الدفعة ولم نرسل شيئًا. افتح الحساب الأصلي أو اطلب من صاحب المحل إعادته.",
                    "Payment not found. Nothing was sent. Open the original account or ask the owner to restore it.")
            }
            val ar = message(AppLanguage.AR)
            val en = message(AppLanguage.EN)
            if (receipt != null) {
                if (supplier) prepareSupplierPaymentDraft() else prepareCustomerPaymentDraft()
            }
            _uiState.update {
                val reads = if (confirmed) it.readStatus - screen else it.readStatus
                if (supplier) it.copy(
                    readStatus = reads,
                    supplierFeedback = it.supplierFeedback?.takeUnless { previous ->
                        previous === state.supplierFeedback && previous.action == SupplierFeedback.Action.PAYMENT
                    },
                    supplierPaymentCheck = PaymentCheckMessage(ar, en)
                ) else it.copy(
                    readStatus = reads,
                    customerPaymentCheck = PaymentCheckMessage(ar, en)
                )
            }
            if (confirmed) {
                loadScreen(screen)
                if (supplier && current.supplierSearchQuery.isNotBlank()) searchSuppliers(current.supplierSearchQuery)
                if (!supplier && current.customerSearchQuery.isNotBlank()) searchCustomers(current.customerSearchQuery)
            }
        }
    }

    fun prepareCustomerPaymentDraft() {
        // Status confirmation may be waiting for the current balance after the command completed.
        if (_uiState.value.isCustomerPaymentSubmitting) return
        val draftId = repository.getDraftOperationId("customer_payment")
        val payload = repository.getActiveDraftPayload("customer_payment")
        val isRecovering = repository.isDraftRecovering("customer_payment")
        _uiState.update {
            it.copy(
                customerPaymentCheck = null,
                draftCustomerPaymentOperationId = draftId,
                activeCustomerPaymentDraft = payload,
                isCustomerPaymentRecovering = isRecovering,
                customerPaymentError = null
            )
        }
    }

    fun prepareSupplierPaymentDraft() {
        // Status confirmation may be waiting for the current balance after the command completed.
        if (_uiState.value.isSupplierPaymentSubmitting) return
        val draftId = repository.getDraftOperationId("supplier_payment")
        val payload = repository.getActiveDraftPayload("supplier_payment")
        val isRecovering = repository.isDraftRecovering("supplier_payment")
        _uiState.update {
            it.copy(
                supplierPaymentCheck = null,
                draftSupplierPaymentOperationId = draftId,
                activeSupplierPaymentDraft = payload,
                isSupplierPaymentRecovering = isRecovering,
                supplierPaymentError = null
            )
        }
    }

    // Suppliers & Purchasing Operations
    fun openSupplierPayment(supplier: Supplier) {
        if (suppliersDenied) return
        if (!ensureActiveScope()) return
        if (!MerchantAction.PAY.allowed(_uiState.value.currentSession)) return
        val chosen = currentSupplier(supplier) ?: return
        supplierSearchJob?.cancel()
        supplierSearchGeneration++
        prepareSupplierPaymentDraft()
        showSupplierDetail(chosen)
        if (_uiState.value.currentScreen == TraderScreen.SUPPLIER_DETAIL) {
            _uiState.update {
                it.copy(
                    pendingAction = MerchantAction.PAY,
                    supplierSearchQuery = "",
                    supplierSearchHasMore = false,
                    supplierSearchResults = null,
                    isSearchingSuppliers = false,
                    supplierSearchError = null
                )
            }
        }
    }

    fun selectSupplierForDetail(supplier: Supplier) {
        if (suppliersDenied) return
        if (!ensureActiveScope()) return
        if (!_uiState.value.currentSession.canManageSuppliers()) return
        showSupplierDetail(currentSupplier(supplier) ?: return)
    }

    private fun showSupplierDetail(chosen: Supplier) {
        _uiState.update { state ->
            state.copy(
                selectedSupplierForDetail = chosen,
                supplierFeedback = null,
                currentScreen = TraderScreen.SUPPLIER_DETAIL,
                screenHistory = (state.screenHistory + state.currentScreen).takeLast(8)
            )
        }
        supplierDetailJob?.cancel()
        val revision = _uiState.value.supplierDirectoryRevision
        supplierDetailJob = viewModelScope.launch {
            if (productionRepository != null && productionRepository.supplierDirectoryAccess.value.revision != revision) return@launch
            partyDetail(productionRepository?.supplierPartyDelivery(), {
                repository.getSupplierDetail(chosen.id)
            }) { detail ->
                _uiState.update { state ->
                    if (state.selectedSupplierForDetail?.id != detail.id || !state.currentSession.canManageSuppliers()) state
                    else state.copy(
                        selectedSupplierForDetail = detail,
                        supplierSearchResults = state.supplierSearchResults?.map { if (it.id == detail.id) detail else it }
                    )
                }
            }
        }
    }

    fun dismissSupplierFeedback() {
        _uiState.update {
            it.copy(
                supplierPaymentCheck = null,
                supplierFeedback = null
            )
        }
    }

    fun checkPreviousPurchase() {
        val state = _uiState.value
        if (!state.currentSession.canRecordPurchase() || !state.purchaseRecoveryRequired || state.checkingPurchase || !acquireActionLock()) return
        _uiState.update { it.copy(checkingPurchase = true, purchaseCheckFailed = false) }
        viewModelScope.launch {
            try {
                val pending = state.purchaseReview
                if (pending != null && pending.requiresReentry) {
                    val next = runCatching {
                        check(repository.setAsideUnsentPurchase(pending))
                        repository.getDraftOperationId("purchase")
                    }.getOrNull()
                    _uiState.update {
                        if (next == null) it.copy(purchaseCheckFailed = true)
                        else it.copy(purchaseFormId = UUID.randomUUID().toString(), draftPurchaseOperationId = next,
                            purchaseRecoveryRequired = false, purchaseReview = null, purchaseFormSupplierId = null)
                    }
                    return@launch
                }
                val result = repository.recoverPurchase(state.draftPurchaseOperationId, state.purchaseReview)
                // The first dispatch of a saved object can receive a definitive rejection.
                val rejected = result.exceptionOrNull() as? ProductionTraderRepository.PurchaseRejected
                if (rejected?.operationId == state.draftPurchaseOperationId) {
                    val next = repository.getDraftOperationId("purchase")
                    _uiState.update { it.copy(purchaseFormId = UUID.randomUUID().toString(),
                        draftPurchaseOperationId = next, purchaseRecoveryRequired = false, purchaseReview = null) }
                    showBanner("رُفض الشراء. راجع البيانات وأعد إدخالها.",
                        "Purchase rejected. Review and re-enter the details.", isError = true)
                    return@launch
                }
                val review = runCatching { repository.purchaseReview(state.draftPurchaseOperationId) }.getOrNull()
                _uiState.update {
                    it.copy(purchaseReview = review, recoveredPurchase = result.getOrNull(), purchaseCheckFailed = result.isFailure,
                        purchaseBills = repository.getPurchaseBills())
                }
            } finally {
                _uiState.update { it.copy(checkingPurchase = false) }
                releaseActionLock()
            }
        }
    }

    fun acknowledgePurchase() {
        val state = _uiState.value
        if (!state.currentSession.canRecordPurchase() || state.recoveredPurchase == null || state.checkingPurchase ||
            repository.getDraftOperationId("purchase") != state.draftPurchaseOperationId) return
        val next = repository.rotateDraftOperationId("purchase")
        _uiState.update { it.copy(purchaseFormId = UUID.randomUUID().toString(),
            draftPurchaseOperationId = next, purchaseRecoveryRequired = false,
            purchaseReview = null, recoveredPurchase = null, isReceivePurchaseDialogOpen = false) }
    }

    fun openReceivePurchaseDialog(open: Boolean) {
        if (_uiState.value.submittingPurchaseFormId != null) return
        showPurchaseDialog(open)
    }

    private fun showPurchaseDialog(open: Boolean) {
        val session = _uiState.value.currentSession
        if (open && (!session.canManageSuppliers() || !ensureActiveScope())) return
        val recovery = open && repository.needsPurchaseRecovery()
        if (open && !recovery && !session.canRecordPurchase()) return
        val op = if (recovery) repository.getDraftOperationId("purchase") else _uiState.value.draftPurchaseOperationId
        val review = if (recovery && session.canRecordPurchase()) runCatching { repository.purchaseReview(op) }.getOrNull() else null
        _uiState.update { state ->
            val supplierId = if (open && !recovery) {
                state.selectedSupplierForDetail?.id.takeIf { state.currentScreen == TraderScreen.SUPPLIER_DETAIL }
            } else state.purchaseFormSupplierId
            state.copy(
                purchaseFormSupplierId = supplierId,
                purchaseFormId = if (supplierId == state.purchaseFormSupplierId) state.purchaseFormId
                    else UUID.randomUUID().toString(),
                isReceivePurchaseDialogOpen = open, purchaseRecoveryRequired = recovery,
                draftPurchaseOperationId = op, purchaseReview = review,
                recoveredPurchase = null, purchaseCheckFailed = false
            )
        }
    }

    fun recordPurchaseBill(
        supplierId: String,
        itemsSummary: String,
        totalIls: Double,
        paidNowIls: Double,
        expectedProductId: String? = null,
        expectedQuantity: Int = 0,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        // Only the demo supports free-form bills. Live purchases require the retained structured form.
        if (repository !is OfflineDemoTraderRepository || !acquireActionLock()) {
            onComplete(false)
            return false
        }

        val session = _uiState.value.currentSession
        try {
            val result = kotlinx.coroutines.runBlocking {
                repository.recordPurchaseBill(
                    supplierId = supplierId,
                    itemsSummary = itemsSummary,
                    totalIls = totalIls,
                    paidNowIls = paidNowIls,
                    operator = session,
                    expectedProductId = expectedProductId,
                    expectedQuantity = expectedQuantity
                )
            }
            val success = if (result.isSuccess) {
                val bill = result.getOrNull()
                syncSuppliersAndPurchases()
                _uiState.update { state ->
                    val billCode = bill?.let { WesternFormatters.formatBillCode(it.billNumber) } ?: ""
                    val remStr = bill?.let { StitchBidiUtils.formatHumanMoney2dp(it.remainingPayableExact, it.currency, state.language) } ?: ""
                    val stockNoteAr = if (expectedProductId != null && expectedQuantity > 0) {
                        " — مسجل بانتظار استلام (${WesternFormatters.formatInt(expectedQuantity)} وحدة) مخزنياً"
                    } else {
                        " — قيد مالي فقط دون إضافة مخزون تلقائي"
                    }
                    val stockNoteEn = if (expectedProductId != null && expectedQuantity > 0) {
                        " — pending physical goods receipt (${expectedQuantity} units)"
                    } else {
                        " — financial entry only, stock not auto-incremented"
                    }
                    state.copy(
                        purchaseFormId = UUID.randomUUID().toString(),
                        isReceivePurchaseDialogOpen = false,
                        selectedSupplierForDetail = state.suppliers.firstOrNull { it.id == supplierId },
                        supplierPaymentCheck = null,
                        supplierFeedback = SupplierFeedback(
                            SupplierFeedback.Action.PURCHASE,
                            "تم قيد فاتورة الشراء $billCode (المتبقي للمورد: $remStr)$stockNoteAr",
                            "Purchase bill $billCode recorded (Payable added: $remStr)$stockNoteEn",
                            supplierId = supplierId, billId = bill?.id
                        )
                    )
                }
                true
            } else {
                val rawErr = result.exceptionOrNull()?.message ?: "Purchase bill rejected"
                val parts = rawErr.split(" | ", limit = 2)
                val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                _uiState.update {
                    it.copy(
                        supplierPaymentCheck = null,
                        supplierFeedback = SupplierFeedback(
                            SupplierFeedback.Action.PURCHASE,
                            errAr,
                            errEn,
                            supplierId = supplierId, isError = true
                        )
                    )
                }
                showBanner(errAr, errEn, isError = true)
                false
            }
            onComplete(success)
            return success
        } finally {
            releaseActionLock()
        }
    }

    fun recordStructuredPurchaseBill(
        supplierId: String,
        lines: List<PurchaseLineItem>,
        paidNowIls: Double,
        note: String = "",
        operationId: String = "",
        onComplete: (Result<PurchaseBill>) -> Unit = {}
    ): Result<PurchaseBill> {
        if (!paidNowIls.isFinite()) {
            return Result.failure<PurchaseBill>(IllegalArgumentException("Invalid payment")).also(onComplete)
        }
        return recordStructuredPurchaseBill(supplierId, lines, paidNowIls.toBigDecimal(), note, operationId, onComplete)
    }

    fun recordStructuredPurchaseBill(
        supplierId: String,
        lines: List<PurchaseLineItem>,
        paidNowIls: BigDecimal,
        note: String = "",
        operationId: String = "",
        onComplete: (Result<PurchaseBill>) -> Unit = {}
    ): Result<PurchaseBill> {
        val snapshot = _uiState.value
        if (suppliersDenied || !snapshot.currentSession.canRecordPurchase() || !ensureActiveScope()) {
            val denied = Result.failure<PurchaseBill>(SecurityException("Purchase permission required"))
            onComplete(denied)
            return denied
        }
        val formId = snapshot.purchaseFormId
        if (!acquireActionLock(formId)) {
            val err = Result.failure<PurchaseBill>(IllegalStateException("Action in progress"))
            onComplete(err)
            return err
        }

        val opId = if (operationId.isNotBlank()) operationId else snapshot.draftPurchaseOperationId
        val session = snapshot.currentSession
        fun finishSubmission() {
            _uiState.update {
                if (it.submittingPurchaseFormId != formId) it
                else it.copy(isActionBusy = false, submittingPurchaseFormId = null)
            }
        }

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking {
                    repository.recordStructuredPurchaseBill(supplierId, lines, paidNowIls, session, note, opId)
                }
                if (result.isSuccess) {
                    val created = result.getOrNull()
                    val updatedSuppliers = repository.getSuppliers()
                    val updatedBills = repository.getPurchaseBills()
                    val updatedSup = updatedSuppliers.firstOrNull { it.id == supplierId }
                    _uiState.update { state ->
                        state.copy(
                            draftPurchaseOperationId = repository.rotateDraftOperationId("purchase"),
                            purchaseFormId = UUID.randomUUID().toString(),
                            isReceivePurchaseDialogOpen = false,
                            suppliers = updatedSuppliers,
                            purchaseBills = updatedBills,
                            selectedSupplierForDetail = updatedSup ?: state.selectedSupplierForDetail,
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.PURCHASE,
                                "تم اعتماد فاتورة الشراء #${created?.billNumber ?: ""} بنجاح",
                                "Purchase bill #${created?.billNumber ?: ""} recorded successfully",
                                supplierId = supplierId, billId = created?.id
                            )
                        )
                    }
                } else if (repository.needsPurchaseRecovery()) {
                    showPurchaseDialog(true)
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Purchase bill rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.PURCHASE,
                                errAr,
                                errEn,
                                supplierId = supplierId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                }
                onComplete(result)
                return result
            } finally {
                finishSubmission()
            }
        }

        viewModelScope.launch {
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.recordStructuredPurchaseBill(supplierId, lines, paidNowIls, session, note, opId)
                }
                if (_uiState.value.submittingPurchaseFormId != formId || !ensureActiveScope()) return@launch
                if (result.isSuccess) {
                    val created = result.getOrNull()
                    val updatedSuppliers = repository.getSuppliers()
                    val updatedBills = repository.getPurchaseBills()
                    val updatedSup = updatedSuppliers.firstOrNull { it.id == supplierId }
                    _uiState.update { state ->
                        state.copy(
                            draftPurchaseOperationId = repository.rotateDraftOperationId("purchase"),
                            purchaseFormId = UUID.randomUUID().toString(),
                            isReceivePurchaseDialogOpen = false,
                            suppliers = updatedSuppliers,
                            purchaseBills = updatedBills,
                            selectedSupplierForDetail = updatedSup ?: state.selectedSupplierForDetail,
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.PURCHASE,
                                "تم اعتماد فاتورة الشراء #${created?.billNumber ?: ""} بنجاح",
                                "Purchase bill #${created?.billNumber ?: ""} recorded successfully",
                                supplierId = supplierId, billId = created?.id
                            )
                        )
                    }
                } else if (repository.needsPurchaseRecovery()) {
                    showPurchaseDialog(true)
                } else {
                    val rejection = result.exceptionOrNull() as? ProductionTraderRepository.PurchaseRejected
                    val next = if (rejection?.operationId == opId && _uiState.value.draftPurchaseOperationId == opId) {
                        repository.getDraftOperationId("purchase")
                    } else null
                    val rawErr = result.exceptionOrNull()?.message ?: "Purchase bill rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            draftPurchaseOperationId = if (it.draftPurchaseOperationId == opId && next != null) next
                                else it.draftPurchaseOperationId,
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.PURCHASE,
                                errAr,
                                errEn,
                                supplierId = supplierId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                }
                onComplete(result)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_uiState.value.submittingPurchaseFormId != formId || !ensureActiveScope()) return@launch
                val err = Result.failure<PurchaseBill>(e)
                val msg = e.message ?: "Purchase bill rejected"
                showBanner(msg, msg, isError = true)
                onComplete(err)
            }
        }.invokeOnCompletion { finishSubmission() }
        return Result.failure(IllegalStateException("Action in progress"))
    }

    fun paySupplierAmount(
        supplierId: String,
        amountIls: Double,
        note: String = "سداد نقدي للمورد من الصندوق",
        paymentId: String = "",
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        val result = paySupplierAmountResult(supplierId, amountIls, note, paymentId) { res ->
            onComplete(res.isSuccess)
        }
        return result.isSuccess
    }

    fun paySupplierAmountResult(
        supplierId: String,
        amountIls: Double,
        note: String = "سداد نقدي للمورد من الصندوق",
        paymentId: String = "",
        onComplete: (Result<SupplierPayment>) -> Unit = {}
    ): Result<SupplierPayment> = paySupplierAmountExactResult(
        supplierId = supplierId,
        amount = BigDecimal(amountIls.toString()),
        note = note,
        paymentId = paymentId,
        cashAccountId = null,
        paymentDate = null,
        allocations = emptyList(),
        onComplete = onComplete
    )

    fun paySupplierAmountExactResult(
        supplierId: String,
        amount: BigDecimal,
        note: String = "سداد نقدي للمورد من الصندوق",
        paymentId: String = "",
        cashAccountId: String? = null,
        paymentDate: String? = null,
        allocations: List<PaymentAllocationInput> = emptyList(),
        onComplete: (Result<SupplierPayment>) -> Unit = {}
    ): Result<SupplierPayment> {
        if (repository is ProductionTraderRepository &&
            (!ensureActiveScope() || suppliersDenied || !MerchantAction.PAY.allowed(_uiState.value.currentSession))) {
            val err = Result.failure<SupplierPayment>(SecurityException("Payment permission is unavailable"))
            onComplete(err)
            return err
        }
        if (_uiState.value.isSupplierPaymentSubmitting || !acquireActionLock()) {
            val err = Result.failure<SupplierPayment>(IllegalStateException("Action in progress"))
            onComplete(err)
            return err
        }

        val pid = if (repository is ProductionTraderRepository) {
            val persistedDraftId = repository.getDraftOperationId("supplier_payment")
            if (paymentId.isNotBlank() && paymentId != persistedDraftId) {
                releaseActionLock()
                val currentLang = _uiState.value.language
                val errEn = "Supplier payment operation ID mismatch with persisted draft"
                val errAr = "تعارض معرّف عملية الصرف مع المسودة المحفوظة"
                val localized = currentLang.tr(errAr, errEn)
                _uiState.update {
                    it.copy(
                        draftSupplierPaymentOperationId = persistedDraftId,
                        activeSupplierPaymentDraft = repository.getActiveDraftPayload("supplier_payment"),
                        isSupplierPaymentRecovering = repository.isDraftRecovering("supplier_payment"),
                        supplierPaymentError = PaymentFormError(supplierId, localized)
                    )
                }
                showBanner(errAr, errEn, isError = true)
                val err = Result.failure<SupplierPayment>(IllegalStateException(errEn))
                onComplete(err)
                return err
            }
            persistedDraftId
        } else {
            if (paymentId.isNotBlank()) paymentId else _uiState.value.draftSupplierPaymentOperationId
        }
        val session = _uiState.value.currentSession
        val currencyMinorUnits = _uiState.value.businessInfo.defaultCurrencyMinorUnits
        val amountExact = try {
            amount.setScale(currencyMinorUnits, RoundingMode.UNNECESSARY)
        } catch (e: ArithmeticException) {
            releaseActionLock()
            val errAr = "دقة المبلغ تتجاوز الحد المسموح ($currencyMinorUnits خانات)"
            val errEn = "Amount precision exceeds allowed limit ($currencyMinorUnits decimals)"
            val localized = _uiState.value.language.tr(errAr, errEn)
            _uiState.update { it.copy(supplierPaymentError = PaymentFormError(supplierId, localized)) }
            showBanner(errAr, errEn, isError = true)
            val err = Result.failure<SupplierPayment>(IllegalArgumentException(errEn))
            onComplete(err)
            return err
        }

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking {
                    repository.recordSupplierPayment(
                        supplierId = supplierId,
                        amount = amountExact,
                        note = note,
                        operator = session,
                        paymentId = pid,
                        cashAccountId = cashAccountId,
                        paymentDate = paymentDate,
                        allocations = allocations
                    )
                }
                if (result.isSuccess) {
                    val updatedSuppliers = repository.getSuppliers()
                    val updatedBills = repository.getPurchaseBills()
                    val updatedPayments = repository.getSupplierPayments()
                    val payment = result.getOrThrow()
                    _uiState.update { state ->
                        val update = state.afterSupplierPayment(payment, updatedSuppliers, payment.refreshedBalance)
                        state.copy(
                            draftSupplierPaymentOperationId = repository.rotateDraftOperationId("supplier_payment"),
                            isSupplierPaymentSubmitting = false,
                            supplierPaymentError = null,
                            suppliers = updatedSuppliers,
                            purchaseBills = updatedBills,
                            supplierPayments = updatedPayments,
                            selectedSupplierForDetail = update.selected,
                            supplierSearchResults = update.results,
                            supplierPaymentCheck = null,
                            supplierFeedback = update.message?.let { message ->
                                SupplierFeedback(SupplierFeedback.Action.PAYMENT, message.ar, message.en, supplierId = supplierId)
                            }
                        )
                    }
                } else {
                    val message = result.exceptionOrNull()?.message.orEmpty()
                    val errAr = paymentProblem(message, AppLanguage.AR)
                    val errEn = paymentProblem(message, AppLanguage.EN)
                    _uiState.update {
                        it.copy(
                            isSupplierPaymentSubmitting = false,
                            supplierPaymentError = PaymentFormError(supplierId, it.language.tr(errAr, errEn)),
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.PAYMENT,
                                errAr,
                                errEn,
                                supplierId = supplierId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                }
                releaseActionLock()
                onComplete(result)
                return result
            } finally {
                releaseActionLock()
            }
        }

        _uiState.update {
            it.copy(
                isSupplierPaymentSubmitting = true,
                supplierPaymentError = null,
                draftSupplierPaymentOperationId = pid
            )
        }

        val feedback = productionRepository?.supplierPaymentFeedback(supplierId)
        viewModelScope.launch {
            var completionResult: Result<SupplierPayment>? = null
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.recordSupplierPayment(
                        supplierId = supplierId,
                        amount = amountExact,
                        note = note,
                        operator = session,
                        paymentId = pid,
                        cashAccountId = cashAccountId,
                        paymentDate = paymentDate,
                        allocations = allocations
                    )
                }
                if (result.isSuccess) {
                    val payment = result.getOrThrow()
                    val nextDraftId = if (repository is ProductionTraderRepository) {
                        repository.getDraftOperationId("supplier_payment")
                    } else {
                        repository.rotateDraftOperationId("supplier_payment")
                    }
                    val nextActiveDraft = repository.getActiveDraftPayload("supplier_payment")
                    val nextRecovering = repository.isDraftRecovering("supplier_payment")

                    _uiState.update { state ->
                        state.copy(
                            draftSupplierPaymentOperationId = nextDraftId,
                            activeSupplierPaymentDraft = nextActiveDraft,
                            isSupplierPaymentRecovering = nextRecovering,
                            isSupplierPaymentSubmitting = false,
                            supplierPaymentError = null,
                            purchaseBills = repository.getPurchaseBills(),
                            supplierPayments = repository.getSupplierPayments()
                        )
                    }
                    fun show(balance: SupplierBalance?) {
                        val directory = repository.getSuppliers()
                        _uiState.update { state ->
                            if (state.currentSession != session || !session.canReadVendorBalances()) return@update state
                            val update = state.afterSupplierPayment(payment, directory, balance)
                            val listed = directory.firstOrNull { it.id == supplierId }
                            val shown = if (listed == null) balance?.net else listed.netBalanceExact
                            state.copy(
                                suppliers = directory,
                                selectedSupplierForDetail = update.selected,
                                supplierSearchResults = update.results,
                                supplierPaymentCheck = null,
                                supplierFeedback = update.message?.let { message ->
                                    SupplierFeedback(SupplierFeedback.Action.PAYMENT, message.ar, message.en,
                                        supplierId = supplierId, includesBalance = shown != null)
                                }
                            )
                        }
                    }
                    if (feedback == null) show(payment.refreshedBalance)
                    else if (repository.isScopeActive()) feedback.publish(::show)
                } else {
                    val message = result.exceptionOrNull()?.message.orEmpty()
                    val errAr = paymentProblem(message, AppLanguage.AR)
                    val errEn = paymentProblem(message, AppLanguage.EN)
                    val isScopeActive = repository.isScopeActive()
                    val currentDraftId = if (isScopeActive) repository.getDraftOperationId("supplier_payment") else _uiState.value.draftSupplierPaymentOperationId
                    val activeDraft = if (isScopeActive) repository.getActiveDraftPayload("supplier_payment") else null
                    val stillRecovering = if (isScopeActive) repository.isDraftRecovering("supplier_payment") else false
                    _uiState.update {
                        it.copy(
                            draftSupplierPaymentOperationId = currentDraftId,
                            activeSupplierPaymentDraft = activeDraft,
                            isSupplierPaymentRecovering = stillRecovering,
                            isSupplierPaymentSubmitting = false,
                            supplierPaymentError = PaymentFormError(supplierId, it.language.tr(errAr, errEn),
                                (result.exceptionOrNull() as? ProductionTraderRepository.PaymentRejected)?.operationId),
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.PAYMENT,
                                errAr,
                                errEn,
                                supplierId = supplierId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                }
                completionResult = result
            } catch (e: Exception) {
                val err = Result.failure<SupplierPayment>(e)
                val msg = e.message ?: "Supplier payment rejected"
                val isScopeActive = repository.isScopeActive()
                val currentDraftId = if (isScopeActive) repository.getDraftOperationId("supplier_payment") else _uiState.value.draftSupplierPaymentOperationId
                val activeDraft = if (isScopeActive) repository.getActiveDraftPayload("supplier_payment") else null
                val stillRecovering = if (isScopeActive) repository.isDraftRecovering("supplier_payment") else false
                _uiState.update {
                    it.copy(
                        draftSupplierPaymentOperationId = currentDraftId,
                        activeSupplierPaymentDraft = activeDraft,
                        isSupplierPaymentRecovering = stillRecovering,
                        isSupplierPaymentSubmitting = false,
                        supplierPaymentError = PaymentFormError(supplierId, paymentProblem(msg, it.language))
                    )
                }
                showBanner(paymentProblem(msg, AppLanguage.AR), paymentProblem(msg, AppLanguage.EN), isError = true)
                completionResult = err
            } finally {
                releaseActionLock()
            }
            completionResult?.let { onComplete(it) }
        }.invokeOnCompletion { feedback?.close() }
        return Result.failure(IllegalStateException("Action in progress"))
    }

    fun openAddExpenseDialog(open: Boolean) {
        val state = _uiState.value
        if (open && (!state.currentSession.canRecordExpense() || !ensureActiveScope())) return
        if (!open && state.expenseRecovery != null) {
            _uiState.update { it.copy(isAddExpenseDialogOpen = false, expenseRecovery = ExpenseRecovery.Check) }
            return
        }
        if (open && state.expenseRecovery != null) {
            checkExpense(state.draftExpenseOperationId)
            return
        }
        if (open && !state.currentSession.isDemoSession && state.expenseCategoryStatus != ReadStatus.LOADING) {
            _uiState.update { it.copy(expenseCategoryStatus = ReadStatus.LOADING, serverExpenseCategories = emptyList()) }
            val revision = productionRepository?.expenseDenialRevision?.value
            viewModelScope.launch {
                val result = repository.loadExpenseCategories()
                if (!ensureActiveScope() || revision != productionRepository?.expenseDenialRevision?.value) return@launch
                _uiState.update { it.copy(
                    expenseCategoryStatus = if (result.isSuccess) ReadStatus.READY else ReadStatus.FAILED,
                    serverExpenseCategories = result.getOrNull().orEmpty()
                ) }
            }
        }
        _uiState.update { it.copy(isAddExpenseDialogOpen = open) }
    }

    private fun checkExpense(operationId: String) {
        val live = productionRepository ?: return
        if (!acquireActionLock()) return
        val revision = live.expenseDenialRevision.value
        _uiState.update { it.copy(isAddExpenseDialogOpen = true, expenseRecovery = ExpenseRecovery.Check) }
        viewModelScope.launch {
            try {
                val confirmed = live.verifyPendingExpense(operationId).getOrThrow()
                if (!ensureActiveScope()) return@launch
                if (confirmed) {
                    val next = live.getDraftOperationId("expense")
                    _uiState.update { it.copy(
                        draftExpenseOperationId = next, expenseFormId = next, isAddExpenseDialogOpen = false,
                        expenseRecovery = null, expenses = live.getExpenses(), isExpenseActionError = false,
                        lastExpenseActionMessageAr = "تم تأكيد سند المصروف",
                        lastExpenseActionMessageEn = "Expense voucher confirmed"
                    ) }
                    return@launch
                }
                // Only an authoritative not-found permits a review of the original request.
                val categories = live.loadExpenseCategories().getOrThrow()
                val retry = withContext(Dispatchers.IO) {
                    val data = live.pendingExpenseRequest(operationId).properties
                    val id = data.getValue("expense_category_id").asString()
                    val category = categories.singleOrNull { it.id == id }
                    if (category == null) ExpenseRecovery.MissingCategory
                    else ExpenseRecovery.Retry(data.getValue("description").asString(),
                        data.getValue("amount").asString().toBigDecimal(), category)
                }
                if (!ensureActiveScope() || revision != live.expenseDenialRevision.value) return@launch
                _uiState.update {
                    if (!it.isAddExpenseDialogOpen || it.draftExpenseOperationId != operationId || it.expenseDenialRevision != revision) it
                    else it.copy(expenseRecovery = retry)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // No positive answer. Keep the operation and offer only another status lookup.
                if (ensureActiveScope()) _uiState.update { it.copy(expenseRecovery = ExpenseRecovery.Check) }
            } finally {
                releaseActionLock()
            }
        }
    }

    fun dismissExpenseFeedback() {
        _uiState.update {
            it.copy(
                lastExpenseActionMessageAr = null,
                lastExpenseActionMessageEn = null,
                isExpenseActionError = false
            )
        }
    }

    fun addExpense(
        title: String,
        category: ExpenseCategory,
        amountIls: Double,
        categoryId: String? = null,
        operationId: String = "",
        onComplete: (Boolean) -> Unit = {}
    ): Boolean = addExpense(title, category, BigDecimal.valueOf(amountIls), categoryId, operationId, onComplete)

    fun addExpense(
        title: String,
        category: ExpenseCategory,
        amountIls: BigDecimal,
        categoryId: String? = null,
        operationId: String = "",
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        val current = _uiState.value
        if (!current.currentSession.canRecordExpense() ||
            (operationId.isNotBlank() && operationId != current.draftExpenseOperationId) ||
            !acquireActionLock()) {
            onComplete(false)
            return false
        }

        val opId = if (operationId.isNotBlank()) operationId else _uiState.value.draftExpenseOperationId
        val session = _uiState.value.currentSession

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking {
                    repository.recordExpense(title, category, amountIls, session, categoryId, opId)
                }
                val success = if (result.isSuccess) {
                    val recorded = result.getOrNull()
                    syncExpenses()
                    val amtStr = WesternFormatters.formatIls(recorded?.amountExact ?: amountIls)
                    val nextId = repository.rotateDraftOperationId("expense")
                    _uiState.update {
                        it.copy(
                            draftExpenseOperationId = nextId,
                            expenseFormId = nextId,
                            isAddExpenseDialogOpen = false,
                            lastExpenseActionMessageAr = "تم تسجيل وصرف $amtStr (${category.labelAr}) من نقد الصندوق لليوم",
                            lastExpenseActionMessageEn = "Recorded and disbursed $amtStr (${category.labelEn}) from today's cash drawer",
                            isExpenseActionError = false
                        )
                    }
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Expense rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            lastExpenseActionMessageAr = errAr,
                            lastExpenseActionMessageEn = errEn,
                            isExpenseActionError = true
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
                return success
            } finally {
                releaseActionLock()
            }
        }

        suspend fun failed(error: Throwable) {
            if (error is CancellationException) throw error
            if (!ensureActiveScope()) return
            val rejected = error as? ProductionTraderRepository.ExpenseRejected
            val nextId = if (rejected?.operationId == opId && _uiState.value.draftExpenseOperationId == opId) {
                // The store retires only terminal intents and preserves any unresolved command.
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    runCatching { repository.getDraftOperationId("expense") }.getOrNull()
                }
            } else null
            if (!ensureActiveScope()) return
            val pending = nextId == null && withContext(Dispatchers.IO) {
                runCatching { repository.isDraftRecovering("expense") }.getOrDefault(true)
            }
            if (!ensureActiveScope()) return
            val status = (error as? HttpTransportException)?.httpStatusCode
            val (ar, en) = when {
                status == 401 || status == 403 ->
                    "لا تملك صلاحية تسجيل المصروف. راجع صاحب المحل." to
                    "You need permission to record expenses. Check with the owner."
                nextId != null -> "راجع المبلغ والتصنيف ورصيد الصندوق." to
                    "Check the amount, category and available cash."
                else -> "تعذّر تأكيد المصروف. تحقّق من السجل قبل المحاولة مجددًا." to
                    "Expense unconfirmed. Check the expense list before retrying."
            }
            _uiState.update { it.copy(
                draftExpenseOperationId = nextId ?: it.draftExpenseOperationId,
                expenseRecovery = if (pending) ExpenseRecovery.Check else null,
                lastExpenseActionMessageAr = ar, lastExpenseActionMessageEn = en, isExpenseActionError = true
            ) }
            showBanner(ar, en, isError = true)
        }

        viewModelScope.launch {
            try {
                val recorded = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.recordExpense(title, category, amountIls, session, categoryId, opId)
                }.getOrThrow()
                if (!ensureActiveScope()) return@launch
                val nextId = repository.rotateDraftOperationId("expense")
                _uiState.update { state ->
                    val rows = repository.getExpenses()
                    val amount = rows.find { it.id == recorded.id && !it.reversed }?.let {
                        state.businessInfo.expenseMoney(it.amountExact, it.currency)
                    }
                    state.copy(
                        expenses = rows,
                        expenseRecovery = null,
                        draftExpenseOperationId = nextId,
                        expenseFormId = nextId,
                        isAddExpenseDialogOpen = false,
                        lastExpenseActionMessageAr = amount?.let { "تم تسجيل مصروف بقيمة $it" } ?: "تم تأكيد سند المصروف",
                        lastExpenseActionMessageEn = amount?.let { "Expense recorded: $it" } ?: "Expense voucher confirmed",
                        isExpenseActionError = false
                    )
                }
                onComplete(true)
            } catch (e: Exception) {
                failed(e)
                onComplete(false)
            } finally {
                releaseActionLock()
            }
        }
        return false
    }

    fun setPrinterSheetOpen(open: Boolean) {
        _uiState.update { it.copy(isPrinterSheetOpen = open && it.currentSession.isDemoSession) }
    }

    fun selectPaperWidth(widthMm: Int) {
        if (!_uiState.value.currentSession.isDemoSession) return
        _uiState.update { state ->
            val printer = state.connectedPrinter
            state.copy(
                receiptPaperWidthMm = widthMm,
                printProgressStepAr = if (printer != null) {
                    "وضع المحاكاة: تم ضبط عرض الورق ${widthMm}mm (${printer.name})"
                } else {
                    "وضع المحاكاة: تم ضبط عرض المعاينة ${widthMm}mm (لا توجد طابعة محددة)"
                },
                printProgressStepEn = if (printer != null) {
                    "Simulation mode: Paper width set to ${widthMm}mm (${printer.name})"
                } else {
                    "Simulation mode: Preview width set to ${widthMm}mm (no printer selected)"
                }
            )
        }
    }

    fun scanBluetoothPrinters() {
        if (!_uiState.value.currentSession.isDemoSession) return
        printJob?.cancel()
        _uiState.update { state ->
            val ready = state.connectedPrinter != null && state.connectedPrinter.isPaired
            val pairedCount = state.availablePrinters.count { it.isPaired }
            state.copy(
                printerStatus = if (ready) PrinterStatus.READY else PrinterStatus.DISCONNECTED,
                printProgressStepAr = "وضع المحاكاة: ${state.availablePrinters.size} أجهزة افتراضية (${pairedCount} متاحة، 1 خارج النطاق)",
                printProgressStepEn = "Simulation mode: ${state.availablePrinters.size} virtual devices (${pairedCount} available, 1 offline)"
            )
        }
    }

    fun connectBluetoothPrinter(device: BluetoothPrinterDevice) {
        if (!_uiState.value.currentSession.isDemoSession) return
        printJob?.cancel()
        if (!device.isPaired) {
            _uiState.update {
                it.copy(
                    connectedPrinter = null,
                    printerStatus = PrinterStatus.ERROR,
                    printProgressFraction = 0f,
                    printProgressStepAr = "تعذر الاتصال المحاكى بـ ${device.name} (خارج التغطية / غير مقترنة) — اختر طابعة متاحة أو أعد المحاولة",
                    printProgressStepEn = "Simulated connection to ${device.name} failed (offline / unpaired) — select an available printer or retry"
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                connectedPrinter = device,
                receiptPaperWidthMm = device.paperWidthMm,
                printerStatus = PrinterStatus.READY,
                printProgressFraction = 0f,
                printProgressStepAr = "وضع المحاكاة: متصل افتراضياً بـ ${device.name} (${device.paperWidthMm}mm)",
                printProgressStepEn = "Simulation mode: Virtually connected to ${device.name} (${device.paperWidthMm}mm)"
            )
        }
    }

    fun disconnectBluetoothPrinter() {
        if (!_uiState.value.currentSession.isDemoSession) return
        printJob?.cancel()
        _uiState.update {
            it.copy(
                connectedPrinter = null,
                printerStatus = PrinterStatus.DISCONNECTED,
                printProgressFraction = 0f,
                printProgressStepAr = "وضع المحاكاة: غير متصل بأي طابعة — اختر طابعة أو شارك الإيصال كنص",
                printProgressStepEn = "Simulation mode: No printer selected — select a printer or share receipt text"
            )
        }
    }

    fun simulateThermalPrint() {
        val state = _uiState.value
        if (!state.currentSession.isDemoSession) return
        val activeReceipt = state.activeReceipt ?: state.invoices.firstOrNull() ?: return
        val detail = com.example.ui.screens.matchingReceiptDetail(activeReceipt, state.selectedInvoiceDetail)
        val amounts = com.example.ui.screens.resolveReceiptAmounts(activeReceipt, detail)
        if (!amounts.canIssueDocument) {
            _uiState.update {
                it.copy(
                    printerStatus = PrinterStatus.ERROR,
                    printProgressFraction = 0f,
                    printProgressStepAr = "الطباعة غير متاحة قبل تأكيد ترحيل الفاتورة.",
                    printProgressStepEn = "Printing is unavailable until invoice posting is confirmed."
                )
            }
            return
        }
        val printer = state.connectedPrinter

        printJob?.cancel()
        if (printer == null || !printer.isPaired) {
            _uiState.update {
                it.copy(
                    printerStatus = PrinterStatus.ERROR,
                    printProgressFraction = 0f,
                    printProgressStepAr = "تعذرت محاكاة الطباعة: لا توجد طابعة متصلة. اختر طابعة من الإعدادات أو شارك النص.",
                    printProgressStepEn = "Simulated print failed: No printer connected. Select a printer in settings or share text."
                )
            }
            return
        }

        _uiState.update { current ->
            if (!current.currentSession.isDemoSession || current.currentSession != state.currentSession ||
                (current.activeReceipt ?: current.invoices.firstOrNull()) != activeReceipt
            ) return@update current
            val updatedReceipt = activeReceipt.copy(printCount = activeReceipt.printCount + 1)
            val updatedInvoices = current.invoices.map { inv ->
                if (inv.id == updatedReceipt.id) updatedReceipt else inv
            }
            current.copy(
                activeReceipt = updatedReceipt,
                invoices = updatedInvoices,
                printerStatus = PrinterStatus.PRINTED_SUCCESS,
                printProgressFraction = 1.0f,
                printProgressStepAr = "تمت محاكاة الطباعة (#${updatedReceipt.printCount}) عبر ${printer.name} (${current.receiptPaperWidthMm}mm)",
                printProgressStepEn = "Simulated print (#${updatedReceipt.printCount}) completed via ${printer.name} (${current.receiptPaperWidthMm}mm)"
            )
        }
    }

    private fun receiptForExport(): InvoiceRecord? = with(_uiState.value) {
        activeReceipt ?: invoices.firstOrNull().takeUnless { invoiceAccessDenied }
    }

    fun formatReceiptShareText(receipt: InvoiceRecord? = receiptForExport()): String =
        formatReceiptShareText(receipt, overrideDetail = null)

    internal fun formatReceiptShareText(
        receipt: InvoiceRecord?,
        overrideDetail: com.example.data.mobile.merchantread.LiveInvoiceRecord?
    ): String {
        val target = receipt ?: return ""
        val state = _uiState.value
        if (!repository.isScopeActive() || !state.canReviewReceipt(target) || state.isLoadingInvoiceDetail ||
            (state.invoiceHistoryRestricted && overrideDetail != null)) return ""
        val lang = state.language
        val business = state.businessInfo
        val matchingDetail = com.example.ui.screens.matchingReceiptDetail(target, overrideDetail ?: state.selectedInvoiceDetail)
        val reviewed = com.example.ui.screens.ReviewedReceipt(target, matchingDetail, business, lang, state.currentSession.isDemoSession)
        return reviewed.text
    }

    fun recordReceiptShare(receipt: InvoiceRecord? = receiptForExport()): String {
        if (productionRepository != null || !_uiState.value.currentSession.isDemoSession) return ""
        val text = formatReceiptShareText(receipt)
        if (text.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    receiptShareCount = it.receiptShareCount + 1,
                    lastSharedReceiptText = text
                )
            }
        }
        return text
    }

    fun recordReceiptCopy(receipt: InvoiceRecord? = receiptForExport()): String {
        if (productionRepository != null || !_uiState.value.currentSession.isDemoSession) return ""
        val text = formatReceiptShareText(receipt)
        if (text.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    receiptCopyCount = it.receiptCopyCount + 1,
                    lastSharedReceiptText = text
                )
            }
        }
        return text
    }

    // =========================================================================
    // Interactive Demo Extensions: Product CRUD, Drafts, Quotations, GRN & Shift
    // =========================================================================

    private fun syncEditedProduct(id: String, confirmed: Boolean) {
        if (!ensureActiveScope()) return
        productSearchJob?.cancel()
        productSearchGeneration++
        _uiState.update { state ->
            val current = repository.findProductById(id)
            val lostSelection = current == null && state.selectedProductForDetail?.id == id
            state.copy(
                // A READY catalog would otherwise skip the read on return from detail.
                readStatus = if (current == null) state.readStatus - TraderScreen.PRODUCTS_CATALOG else state.readStatus,
                missingProductEditStatus = when {
                    !lostSelection -> state.missingProductEditStatus
                    confirmed -> MissingProductEditStatus.CONFIRMED
                    else -> MissingProductEditStatus.UNCONFIRMED
                },
                selectedProductHistory = if (lostSelection) null else state.selectedProductHistory,
                isLoadingProductHistory = !lostSelection && state.isLoadingProductHistory,
                productHistoryError = if (lostSelection) null else state.productHistoryError,
                products = repository.getProducts(),
                productSearchResults = state.productSearchResults?.mapNotNull { if (it.id == id) current else it },
                isSearchingProducts = false,
                selectedProductForDetail = state.selectedProductForDetail?.let { if (it.id == id) current else it }
            )
        }
    }

    suspend fun loadProductEdit(id: String): ProductEditSnapshot =
        (repository as ProductionTraderRepository).loadProductEdit(id)

    suspend fun reviewProductEdit(id: String) =
        (repository as ProductionTraderRepository).reviewProductEdit(id)

    suspend fun retryProductEdit(review: ProductionTraderRepository.EditReview) {
        val live = repository as ProductionTraderRepository
        check(acquireActionLock())
        var confirmed = false
        try {
            live.retryProductEdit(review)
            confirmed = true
            check(live.isScopeActive())
            showBanner("تم تأكيد التعديل السابق فقط", "Only the previous edit was confirmed", isError = false)
        } finally {
            releaseActionLock()
            syncEditedProduct(review.id, confirmed)
        }
    }

    suspend fun saveProductEdit(original: ProductEditSnapshot, draft: CatalogDraft) {
        val live = repository as ProductionTraderRepository
        check(acquireActionLock())
        try {
            var confirmed = false
            try {
                live.saveProductEdit(original, draft)
                confirmed = true
            } finally {
                syncEditedProduct(original.productId, confirmed)
            }
            check(live.isScopeActive())
            _uiState.update { state ->
                state.copy(
                    isInventoryActionError = false,
                    lastInventoryActionMessageAr = "تم حفظ تعديلات الصنف",
                    lastInventoryActionMessageEn = "Product changes saved"
                )
            }
        } finally {
            releaseActionLock()
        }
    }

    fun saveProduct(
        productId: String?,
        nameAr: String,
        nameEn: String = "",
        category: ProductCategory,
        unitAr: String,
        unitEn: String = "",
        barcode: String,
        priceIls: BigDecimal,
        costIls: BigDecimal?,
        minStockThreshold: Int,
        initialStock: Int,
        warehouseAr: String = "المستودع الرئيسي - نابلس",
        lotBatchCode: String = "LOT-2026-A",
        expiryDate: String? = null,
        isWeightedDisplayOnly: Boolean = false,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        if (repository !is OfflineDemoTraderRepository || !acquireActionLock()) {
            onComplete(false)
            return false
        }

        try {
            val session = _uiState.value.currentSession
            val result = kotlinx.coroutines.runBlocking {
                repository.saveProduct(
                    productId = productId,
                    nameAr = nameAr,
                    nameEn = nameEn,
                    category = category,
                    unitAr = unitAr,
                    unitEn = unitEn,
                    barcode = barcode,
                    priceIls = priceIls,
                    costIls = costIls,
                    minStockThreshold = minStockThreshold,
                    initialStock = initialStock,
                    warehouseAr = warehouseAr,
                    lotBatchCode = lotBatchCode,
                    expiryDate = expiryDate,
                    isWeightedDisplayOnly = isWeightedDisplayOnly,
                    operator = session
                )
            }
            val success = if (result.isSuccess) {
                val saved = result.getOrNull()
                syncFromRepository()
                _uiState.update { state ->
                    val actionAr = if (productId == null) "تمت إضافة الصنف «${saved?.nameAr}» إلى الكتالوج" else "تم حفظ تعديلات الصنف «${saved?.nameAr}»"
                    val actionEn = if (productId == null) "Added product ${saved?.nameEn} to catalog" else "Saved changes for ${saved?.nameEn}"
                    state.copy(
                        selectedProductForDetail = saved ?: state.selectedProductForDetail,
                        lastInventoryActionMessageAr = actionAr,
                        lastInventoryActionMessageEn = actionEn,
                        isInventoryActionError = false
                    )
                }
                true
            } else {
                val rawErr = result.exceptionOrNull()?.message ?: "Product save failed"
                val parts = rawErr.split(" | ", limit = 2)
                val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                _uiState.update {
                    it.copy(
                        lastInventoryActionMessageAr = errAr,
                        lastInventoryActionMessageEn = errEn,
                        isInventoryActionError = true
                    )
                }
                showBanner(errAr, errEn, isError = true)
                false
            }
            onComplete(success)
            return success
        } finally {
            releaseActionLock()
        }
    }

    private var draftIdCounter = 0L

    private class DraftValidationException(
        val ar: String,
        val en: String
    ) : IllegalStateException(en)

    private data class ProductionResumeCapture(
        val draftId: String,
        val draft: SaleDraft,
        val warehouseId: String,
        val distinctProductIds: List<String>,
        val session: UserSession,
        val authScope: CurrentAuthScope?,
        val saleSessionId: Long,
        val basket: List<BasketItem>,
        val selectedCustomerId: String?,
        val customerNote: String,
        val discountPreset: DiscountPreset,
        val customDiscountText: String,
        val clientEventId: String,
        val resumeGeneration: Long
    )

    // Banners outlive the directory access that was valid when they were created.
    private fun SaleDraft.bannerTitle(lang: AppLanguage): String =
        if (customerId != null && !_uiState.value.currentSession.isDemoSession) timestamp else title(lang)

    fun saveCurrentBasketAsDraft(customTitle: String = ""): Boolean {
        if (!ensureActiveScope()) return false
        val state = _uiState.value
        if (state.basket.isEmpty() || state.isPaymentUnverifiedHold || state.isSubmittingSale || state.isResumingDraft) return false
        val isDemo = state.currentSession.isDemoSession
        val authoritativeWarehouseId = if (isDemo) {
            null
        } else {
            val wh = repository.activeWarehouseId()?.takeIf { ServerUlid.isValid(it) }
            if (wh == null) {
                showBanner(
                    ar = "تعذر حفظ المسودة: المستودع النشط غير متاح",
                    en = "Cannot save draft: active warehouse context is unavailable",
                    isError = true
                )
                return false
            }
            wh
        }
        val normalizedItems = state.basket.withStableLineIds()
        // Live customer labels come from the current directory at display time, never a saved name or note.
        val linkedCust = state.selectedCustomer.takeIf { isDemo }
        val noteTitle = state.customerNote.trim().takeIf { it.isNotEmpty() && (isDemo || state.selectedCustomerId == null) }
        val fallbackAr = linkedCust?.let { "مسودة: ${it.nameAr}" }
            ?: noteTitle?.let { "مسودة: $it" }
            ?: "مسودة بيع"
        val fallbackEn = linkedCust?.let { "Draft: ${it.nameEn}" }
            ?: noteTitle?.let { "Draft: $it" }
            ?: "Sale Draft"
        val cleanTitle = customTitle.trim()
        val existingDraft = state.activeRecoveryDraftId?.let { id ->
            state.savedDrafts.firstOrNull { it.id == id }
        }
        if (existingDraft != null && !isDemo && existingDraft.warehouseId != null && existingDraft.warehouseId != authoritativeWarehouseId) {
            showBanner(
                ar = "المسودة مرتبطة بمستودع مختلف — ألغِ التعديل قبل الحفظ",
                en = "Draft belongs to a different warehouse — cancel adjustment before saving",
                isError = true
            )
            return false
        }
        // A recovery edit can change or clear the party. Do not relabel that sale with the previous party.
        val priorTitle = existingDraft?.takeIf { isDemo || it.customerId == state.selectedCustomerId }
        val draft = SaleDraft(
            id = existingDraft?.id ?: "draft_${System.currentTimeMillis()}_${++draftIdCounter}",
            titleAr = cleanTitle.ifEmpty { priorTitle?.titleAr ?: fallbackAr },
            titleEn = cleanTitle.ifEmpty { priorTitle?.titleEn ?: fallbackEn },
            timestamp = WesternFormatters.currentTimestamp(),
            items = normalizedItems,
            customerId = state.selectedCustomerId,
            customerNote = state.customerNote,
            discountPreset = state.discountPreset,
            customDiscountText = state.customDiscountText,
            subtotalIls = state.basketSubtotalIls,
            netTotalIls = state.basketNetTotalIls,
            netTotalExact = state.basketNetTotalExact,
            hasExplicitDiscountIntent = true,
            warehouseId = authoritativeWarehouseId
        )
        _uiState.update { current ->
            val targetRecoveryId = current.activeRecoveryDraftId
            val existsInCurrent = targetRecoveryId != null && current.savedDrafts.any { it.id == targetRecoveryId }
            val updatedDrafts = if (existsInCurrent) {
                current.savedDrafts.map { if (it.id == targetRecoveryId) draft else it }
            } else {
                listOf(draft) + current.savedDrafts
            }
            resetSaleBasketState(current).copy(savedDrafts = updatedDrafts)
        }
        if (existingDraft != null) {
            showBanner(
                ar = "تم تحديث مسودة البيع: ${draft.bannerTitle(AppLanguage.AR)}",
                en = "Updated sale draft: ${draft.bannerTitle(AppLanguage.EN)}",
                isError = false
            )
        } else {
            showBanner(
                ar = "تم حفظ السلة كمسودة بيع: ${draft.bannerTitle(AppLanguage.AR)}",
                en = "Saved basket as sale draft: ${draft.bannerTitle(AppLanguage.EN)}",
                isError = false
            )
        }
        return true
    }

    fun resumeSaleDraft(draftId: String): Boolean =
        resumeSaleDraft(draftId = draftId, allowInsufficientStock = false) {}

    fun resumeSaleDraft(
        draftId: String,
        allowInsufficientStock: Boolean = false,
        onComplete: (Boolean) -> Unit
    ): Boolean {
        if (!ensureActiveScope()) {
            onComplete(false)
            return false
        }
        val state = _uiState.value
        if (state.currentSession.isDemoSession) {
            val ok = resumeDemoSaleDraft(draftId, allowInsufficientStock = allowInsufficientStock)
            onComplete(ok)
            return ok
        }
        val capture = tryAcquireProductionResumeLock(draftId)
        if (capture == null) {
            onComplete(false)
            return false
        }
        resumeDraftJob = viewModelScope.launch {
            val res = try {
                executeProductionDraftResume(capture, allowInsufficientStock = allowInsufficientStock)
            } catch (ce: CancellationException) {
                onComplete(false)
                throw ce
            }
            onComplete(res.isSuccess)
        }
        return false
    }

    suspend fun resumeSaleDraftAsync(
        draftId: String,
        allowInsufficientStock: Boolean = false
    ): Result<Unit> {
        if (!ensureActiveScope()) {
            return Result.failure(SecurityException("Authenticated scope is not active"))
        }
        val state = _uiState.value
        if (state.currentSession.isDemoSession) {
            return if (resumeDemoSaleDraft(draftId, allowInsufficientStock = allowInsufficientStock)) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException("Demo draft resume refused"))
            }
        }
        val capture = tryAcquireProductionResumeLock(draftId)
            ?: return Result.failure(IllegalStateException("Production draft resume refused"))
        return executeProductionDraftResume(capture, allowInsufficientStock = allowInsufficientStock)
    }

    private fun TraderUiState.withResumedDraft(
        draftId: String,
        restoredItems: List<BasketItem>,
        hasInsufficientStock: Boolean,
        activeScope: ScopedWarehouseAvailabilityKey,
        availabilityScope: ScopedWarehouseAvailabilityKey?,
        availabilityByProduct: Map<String, ScopedProductAvailability>,
        selectedCustomerId: String?,
        customerNote: String,
        discountPreset: DiscountPreset,
        customDiscountText: String
    ): TraderUiState = copy(
        basket = restoredItems,
        activeWarehouseScope = activeScope,
        warehouseAvailabilityScope = availabilityScope,
        warehouseAvailabilityByProduct = availabilityByProduct,
        saleSessionId = saleSessionId + 1,
        savedDrafts = if (hasInsufficientStock) savedDrafts else savedDrafts.filterNot { it.id == draftId },
        activeRecoveryDraftId = if (hasInsufficientStock) draftId else null,
        isRecoveryStockCheckActive = hasInsufficientStock,
        selectedCustomerId = selectedCustomerId,
        customerNote = customerNote,
        discountPreset = discountPreset,
        customDiscountText = customDiscountText,
        cashInputText = "",
        checkoutErrorAr = null,
        checkoutErrorEn = null,
        isResumingDraft = false,
        resumingDraftId = null,
        resumingGeneration = null
    )

    private fun showResumedDraftBanner(draft: SaleDraft, hasInsufficientStock: Boolean) {
        if (hasInsufficientStock) {
            showBanner(
                ar = "تم فتح المسودة للتعديل: أنقص أو احذف الأصناف التي يتجاوز طلبها المخزون المتاح قبل الدفع",
                en = "Opened draft for adjustment: reduce or remove items exceeding available stock before payment",
                isError = false
            )
        } else {
            showBanner(
                ar = "تم استئناف المسودة: ${draft.bannerTitle(AppLanguage.AR)}",
                en = "Resumed sale draft: ${draft.bannerTitle(AppLanguage.EN)}",
                isError = false
            )
        }
    }

    private fun resumeDemoSaleDraft(
        draftId: String,
        allowInsufficientStock: Boolean = false
    ): Boolean {
        val state = _uiState.value
        if (state.isPaymentUnverifiedHold || state.isSubmittingSale || state.isResumingDraft) return false
        if (state.activeRecoveryDraftId == draftId) return false
        val draft = state.savedDrafts.firstOrNull { it.id == draftId } ?: return false
        val draftItems = draft.items.withStableLineIds()
        if (draftItems.isEmpty() || draftItems.any { item ->
                !isValidPositiveLineQuantity(item.quantity.stripTrailingZeros(), item.product.isPackagedUnit())
            }
        ) return false

        val demandByProduct = LinkedHashMap<String, BigDecimal>()
        val freshById = LinkedHashMap<String, Product>()
        val freshByLine = draftItems.map { item ->
            val freshProd = state.products.firstOrNull { it.id == item.product.id } ?: item.product
            freshById.putIfAbsent(freshProd.id, freshProd)
            if (freshProd.isStockTracked) {
                demandByProduct[freshProd.id] = (demandByProduct[freshProd.id] ?: BigDecimal.ZERO)
                    .add(item.quantity.multiply(item.product.normalizedConversionToBase()))
            }
            freshProd
        }

        var hasInsufficientStock = false
        for ((productId, totalDemand) in demandByProduct) {
            val freshProd = freshById.getValue(productId)
            if (totalDemand > freshProd.stockCountExact) {
                hasInsufficientStock = true
                if (!allowInsufficientStock) {
                    showBanner(
                        ar = "المخزون غير كافٍ للصنف «${freshProd.nameAr}»؛ تم الاحتفاظ بالمسودة دون تغيير",
                        en = "Insufficient stock for \"${freshProd.nameEn}\"; draft retained unchanged",
                        isError = true
                    )
                    return false
                }
            }
        }

        val restoredItems = draftItems.mapIndexed { idx, item ->
            val freshProd = freshByLine[idx]
            item.copy(
                product = freshProd.copy(
                    priceExact = item.product.priceExact?.let { item.unitPriceExact },
                    unitAr = item.product.unitAr,
                    unitEn = item.product.unitEn,
                    productUnitId = item.product.productUnitId,
                    conversionToBaseExact = item.product.conversionToBaseExact,
                    taxRateId = item.taxRateId,
                    taxRateExact = item.taxRateExact,
                    isTaxInclusive = item.isTaxInclusive
                ),
                quantity = item.quantity,
                unitPriceExact = item.unitPriceExact,
                taxRateId = item.taxRateId,
                taxRateExact = item.taxRateExact,
                isTaxInclusive = item.isTaxInclusive,
                precomputedLineTotalExact = item.precomputedLineTotalExact,
                lineId = item.lineId
            )
        }
        // Only explicit demo drafts without explicit intent may encode an implicit legacy discount.
        val implicitDiscount = if (!draft.hasExplicitDiscountIntent) {
            BigDecimal(draft.subtotalIls.toString()).subtract(BigDecimal(draft.netTotalIls.toString()))
        } else BigDecimal.ZERO
        val (effectivePreset, effectiveCustomText) = if (draft.discountPreset == DiscountPreset.NONE &&
            draft.customDiscountText.isBlank() &&
            implicitDiscount > BigDecimal.ZERO
        ) {
            DiscountPreset.CUSTOM_ILS to implicitDiscount.stripTrailingZeros().toPlainString()
        } else {
            draft.discountPreset to draft.customDiscountText
        }

        _uiState.update { current ->
            val resolvedScope = buildWarehouseScopeKey(current.currentSession)
            current.withResumedDraft(
                draftId = draftId,
                restoredItems = restoredItems,
                hasInsufficientStock = hasInsufficientStock,
                activeScope = resolvedScope,
                availabilityScope = if (hasInsufficientStock) resolvedScope else current.warehouseAvailabilityScope,
                availabilityByProduct = current.warehouseAvailabilityByProduct,
                selectedCustomerId = draft.customerId,
                customerNote = draft.customerNote,
                discountPreset = effectivePreset,
                customDiscountText = effectiveCustomText
            )
        }
        showResumedDraftBanner(draft, hasInsufficientStock)
        return true
    }

    private fun tryAcquireProductionResumeLock(draftId: String): ProductionResumeCapture? {
        while (true) {
            if (!ensureActiveScope()) return null
            val current = _uiState.value
            if (current.isScopeInvalidated || current.isResumingDraft || current.isPaymentUnverifiedHold || current.isSubmittingSale) {
                return null
            }
            if (current.activeRecoveryDraftId == draftId) return null
            val draft = current.savedDrafts.firstOrNull { it.id == draftId } ?: return null

            val currentWarehouseId = repository.activeWarehouseId()?.takeIf { ServerUlid.isValid(it) }
            if (currentWarehouseId == null) {
                showBanner(
                    ar = "المستودع النشط غير متاح؛ تم الاحتفاظ بالمسودة دون تغيير",
                    en = "Active warehouse is unavailable; draft retained unchanged",
                    isError = true
                )
                return null
            }
            val draftWarehouseId = draft.warehouseId
            if (draftWarehouseId.isNullOrBlank() || !ServerUlid.isValid(draftWarehouseId)) {
                showBanner(
                    ar = "المسودة لا تحتوي على بيانات المستودع؛ تم الاحتفاظ بها دون تغيير",
                    en = "Draft is missing warehouse context; draft retained unchanged",
                    isError = true
                )
                return null
            }
            if (draftWarehouseId != currentWarehouseId) {
                showBanner(
                    ar = "المسودة مرتبطة بمستودع مختلف؛ تم الاحتفاظ بها دون تغيير",
                    en = "Draft belongs to a different warehouse; draft retained unchanged",
                    isError = true
                )
                return null
            }
            if (draft.items.isEmpty()) {
                showBanner(
                    ar = "المسودة فارغة ولا يمكن استئنافها",
                    en = "Draft has no items and cannot be resumed",
                    isError = true
                )
                return null
            }
            val distinctIds = LinkedHashSet<String>(draft.items.size)
            for (item in draft.items) {
                val normalizedQty = item.quantity.stripTrailingZeros()
                val conv = item.product.conversionToBaseExact
                if (!isValidPositiveLineQuantity(normalizedQty, conv.compareTo(BigDecimal.ONE) != 0) ||
                    !ServerUlid.isValid(item.product.id) ||
                    item.product.productUnitId.isNullOrBlank() ||
                    !ServerUlid.isValid(item.product.productUnitId) ||
                    conv <= BigDecimal.ZERO
                ) {
                    showBanner(
                        ar = "بيانات الصنف أو الوحدة في المسودة غير صالحة؛ تم الاحتفاظ بالمسودة دون تغيير",
                        en = "Draft contains invalid product or unit metadata; draft retained unchanged",
                        isError = true
                    )
                    return null
                }
                distinctIds.add(item.product.id)
            }
            if (distinctIds.size > ContractConstants.MAX_LINE_ITEMS) {
                showBanner(
                    ar = "تجاوزت المسودة الحد الأقصى للأصناف المميزة (${ContractConstants.MAX_LINE_ITEMS})",
                    en = "Draft exceeds maximum ${ContractConstants.MAX_LINE_ITEMS} distinct products",
                    isError = true
                )
                return null
            }

            val gen = resumeDraftGeneration + 1
            val next = current.copy(isResumingDraft = true, resumingDraftId = draftId, resumingGeneration = gen)
            if (_uiState.compareAndSet(current, next)) {
                resumeDraftGeneration = gen
                return ProductionResumeCapture(
                    draftId = draftId,
                    draft = draft,
                    warehouseId = currentWarehouseId,
                    distinctProductIds = distinctIds.toList(),
                    session = current.currentSession,
                    authScope = repository.currentAuthScopeSnapshot(),
                    saleSessionId = current.saleSessionId,
                    basket = current.basket,
                    selectedCustomerId = current.selectedCustomerId,
                    customerNote = current.customerNote,
                    discountPreset = current.discountPreset,
                    customDiscountText = current.customDiscountText,
                    clientEventId = current.currentSaleClientEventId,
                    resumeGeneration = gen
                )
            }
        }
    }

    private fun isResumeCaptureStillValid(current: TraderUiState, capture: ProductionResumeCapture): Boolean {
        if (resumeDraftGeneration != capture.resumeGeneration) return false
        if (current.isScopeInvalidated || !repository.isScopeActive()) return false
        if (repository.currentAuthScopeSnapshot() != capture.authScope) return false
        if (repository.activeWarehouseId() != capture.warehouseId) return false
        if (current.currentSession != capture.session) return false
        if (current.isPaymentUnverifiedHold || current.isSubmittingSale) return false
        if (!current.isResumingDraft || current.resumingDraftId != capture.draftId || current.resumingGeneration != capture.resumeGeneration) return false
        if (current.saleSessionId != capture.saleSessionId) return false
        if (current.basket != capture.basket) return false
        if (current.selectedCustomerId != capture.selectedCustomerId ||
            current.customerNote != capture.customerNote ||
            current.discountPreset != capture.discountPreset ||
            current.customDiscountText != capture.customDiscountText ||
            current.currentSaleClientEventId != capture.clientEventId
        ) return false
        return current.savedDrafts.any { it.id == capture.draftId && it == capture.draft }
    }

    private fun releaseStaleResumeFlag(capture: ProductionResumeCapture) {
        _uiState.update { current ->
            if (current.resumingDraftId == capture.draftId && current.resumingGeneration == capture.resumeGeneration) {
                current.copy(isResumingDraft = false, resumingDraftId = null, resumingGeneration = null)
            } else {
                current
            }
        }
    }

    private fun failProductionDraftResume(
        capture: ProductionResumeCapture,
        ex: Throwable,
        bannerAr: String,
        bannerEn: String
    ): Result<Unit> {
        var wasActiveAndCurrent = false
        while (true) {
            val current = _uiState.value
            val stillValid = isResumeCaptureStillValid(current, capture)
            val next = if (current.resumingDraftId == capture.draftId && current.resumingGeneration == capture.resumeGeneration) {
                current.copy(isResumingDraft = false, resumingDraftId = null, resumingGeneration = null)
            } else {
                current
            }
            if (next === current || _uiState.compareAndSet(current, next)) {
                wasActiveAndCurrent = stillValid
                break
            }
        }
        if (!repository.isScopeActive()) {
            invalidateForInactiveScope()
        } else if (wasActiveAndCurrent) {
            showBanner(ar = bannerAr, en = bannerEn, isError = true)
        }
        return Result.failure(ex)
    }

    private fun mapDraftLookupFailureBanner(ex: Throwable): Pair<String, String> {
        val httpEx = ex as? HttpTransportException
        val isAuthFailure = ex is SecurityException ||
            httpEx?.httpStatusCode == 401 ||
            httpEx?.httpStatusCode == 403
        return when {
            isAuthFailure ->
                "انتهت صلاحية الجلسة أو تعذر التحقق من الصلاحية؛ تم الاحتفاظ بالمسودة دون تغيير" to
                    "Session or permission verification failed; draft retained unchanged"
            ex is java.io.IOException ->
                "تعذر الاتصال بالخادم للتحقق من الأصناف؛ تم الاحتفاظ بالمسودة دون تغيير" to
                    "Network error while verifying draft items; draft retained unchanged"
            else ->
                "تعذر التحقق من أصناف المسودة؛ تم الاحتفاظ بالمسودة دون تغيير" to
                    "Unable to verify draft items; draft retained unchanged"
        }
    }

    private fun validateAndRehydrateProductionDraft(
        draft: SaleDraft,
        batch: ProductLookupBatchResult,
        allowInsufficientStock: Boolean = false
    ): Result<Pair<List<BasketItem>, Boolean>> {
        val itemsWithStableIds = draft.items.withStableLineIds()
        val demandByProduct = LinkedHashMap<String, BigDecimal>()
        val matchedPairs = ArrayList<Pair<ProductCatalogItem, ProductPackagingUnit>>(itemsWithStableIds.size)

        for (item in itemsWithStableIds) {
            if (item.product.priceExact == null) {
                return Result.failure(DraftValidationException(
                    ar = "سعر البيع غير محدد لأحد الأصناف؛ تم الاحتفاظ بالمسودة دون تغيير",
                    en = "An item has no configured sale price; draft retained unchanged"
                ))
            }
            val freshItem = batch.productsById[item.product.id]
                ?: return Result.failure(
                    DraftValidationException(
                        ar = "الصنف «${item.product.nameAr}» غير متاح أو غير نشط؛ تم الاحتفاظ بالمسودة دون تغيير",
                        en = "Product \"${item.product.nameEn}\" is missing or inactive; draft retained unchanged"
                    )
                )
            val savedUnitId = item.product.productUnitId
            val matchedUnit = freshItem.units.firstOrNull { it.productUnitId.value == savedUnitId }
                ?: return Result.failure(
                    DraftValidationException(
                        ar = "وحدة الصنف «${item.product.nameAr}» غير نشطة أو غير متاحة؛ تم الاحتفاظ بالمسودة دون تغيير",
                        en = "Saved unit for \"${item.product.nameEn}\" is inactive or missing; draft retained unchanged"
                    )
                )
            if (matchedUnit.conversionToBase.value.compareTo(item.product.conversionToBaseExact) != 0) {
                return Result.failure(
                    DraftValidationException(
                        ar = "تغير معامل تحويل وحدة «${item.product.nameAr}»؛ تم الاحتفاظ بالمسودة دون تغيير",
                        en = "Unit conversion changed for \"${item.product.nameEn}\"; draft retained unchanged"
                    )
                )
            }
            if (freshItem.isTracked) {
                val lineBaseDemand = item.quantity.multiply(item.product.conversionToBaseExact)
                demandByProduct[freshItem.id.value] = (demandByProduct[freshItem.id.value] ?: BigDecimal.ZERO).add(lineBaseDemand)
            }
            matchedPairs.add(freshItem to matchedUnit)
        }

        var hasInsufficientStock = false
        for ((productId, totalBaseDemand) in demandByProduct) {
            val freshItem = batch.productsById.getValue(productId)
            if (totalBaseDemand > freshItem.availableQuantity.value) {
                hasInsufficientStock = true
                if (!allowInsufficientStock) {
                    return Result.failure(
                        DraftValidationException(
                            ar = "المخزون غير كافٍ للصنف «${freshItem.name}» في المستودع؛ تم الاحتفاظ بالمسودة دون تغيير",
                            en = "Insufficient warehouse stock for \"${freshItem.name}\"; draft retained unchanged"
                        )
                    )
                }
            }
        }

        val warehouseName = repository.activeWarehouseName()
        val minorUnits = repository.activeCurrencyMinorUnits()
        val restored = itemsWithStableIds.mapIndexed { idx, item ->
            val (freshItem, matchedUnit) = matchedPairs[idx]
            val refreshedProduct = item.product.copy(
                nameAr = freshItem.name,
                nameEn = freshItem.name,
                sku = freshItem.sku,
                barcode = "",
                catalogBarcodeHint = null,
                isStockTracked = freshItem.isTracked,
                stockCountExact = freshItem.availableQuantity.value,
                stockCount = freshItem.availableQuantity.value.toInt(),
                warehouseName = warehouseName ?: item.product.warehouseName,
                unitAr = matchedUnit.name,
                unitEn = matchedUnit.code,
                productUnitId = matchedUnit.productUnitId.value,
                conversionToBaseExact = item.product.conversionToBaseExact,
                priceExact = item.unitPriceExact,
                taxRateId = item.taxRateId,
                taxRateExact = item.taxRateExact,
                isTaxInclusive = item.isTaxInclusive,
                saleCurrencyMinorUnits = item.product.saleCurrencyMinorUnits ?: minorUnits
            )
            item.copy(
                product = refreshedProduct,
                quantity = item.quantity,
                unitPriceExact = item.unitPriceExact,
                taxRateId = item.taxRateId,
                taxRateExact = item.taxRateExact,
                isTaxInclusive = item.isTaxInclusive,
                precomputedLineTotalExact = item.precomputedLineTotalExact,
                lineId = item.lineId
            )
        }
        return Result.success(restored to hasInsufficientStock)
    }

    private suspend fun executeProductionDraftResume(
        capture: ProductionResumeCapture,
        allowInsufficientStock: Boolean = false
    ): Result<Unit> {
        try {
            val lookupResult = repository.lookupProductsByIds(
                productIds = capture.distinctProductIds,
                warehouseId = capture.warehouseId
            )
            if (!repository.isScopeActive()) {
                invalidateForInactiveScope()
                return Result.failure(SecurityException("Authenticated scope is no longer active"))
            }
            val preCheck = _uiState.value
            if (!isResumeCaptureStillValid(preCheck, capture)) {
                releaseStaleResumeFlag(capture)
                return Result.failure(IllegalStateException("Draft resume discarded due to concurrent state change"))
            }
            if (lookupResult.isFailure) {
                val ex = lookupResult.exceptionOrNull() ?: RuntimeException("Draft product lookup failed")
                if (ex is CancellationException) throw ex
                val (ar, en) = mapDraftLookupFailureBanner(ex)
                return failProductionDraftResume(capture, ex, ar, en)
            }

            val batch = lookupResult.getOrThrow()
            val returnedRequested = batch.requestedIds.mapTo(HashSet(batch.requestedIds.size)) { it.value }
            if (batch.warehouseId.value != capture.warehouseId ||
                capture.distinctProductIds.any { it !in returnedRequested }
            ) {
                val err = IllegalStateException("Lookup response context mismatch")
                return failProductionDraftResume(
                    capture,
                    err,
                    "تعارض في بيانات التحقق من المستودع؛ تم الاحتفاظ بالمسودة دون تغيير",
                    "Warehouse verification mismatch; draft retained unchanged"
                )
            }

            val validationResult = validateAndRehydrateProductionDraft(
                draft = capture.draft,
                batch = batch,
                allowInsufficientStock = allowInsufficientStock
            )
            if (validationResult.isFailure) {
                val err = validationResult.exceptionOrNull() as? DraftValidationException
                    ?: DraftValidationException(
                        ar = "تعذر التحقق من أصناف المسودة؛ تم الاحتفاظ بالمسودة دون تغيير",
                        en = "Unable to verify draft items; draft retained unchanged"
                    )
                return failProductionDraftResume(capture, err, err.ar, err.en)
            }

            val (restoredItems, hasInsufficientStock) = validationResult.getOrThrow()

            // Production drafts never infer implicit discount from historical display totals.
            while (true) {
                val current = _uiState.value
                if (!isResumeCaptureStillValid(current, capture)) {
                    val cleared = if (current.resumingDraftId == capture.draftId && current.resumingGeneration == capture.resumeGeneration) {
                        current.copy(isResumingDraft = false, resumingDraftId = null, resumingGeneration = null)
                    } else {
                        current
                    }
                    if (cleared === current || _uiState.compareAndSet(current, cleared)) {
                        if (!repository.isScopeActive()) invalidateForInactiveScope()
                        return Result.failure(IllegalStateException("Draft resume discarded due to concurrent state change"))
                    }
                } else {
                    val retainedAvailability = batch.productsById.mapValues { (_, freshItem) ->
                        ScopedProductAvailability(
                            isStockTracked = freshItem.isTracked,
                            availableQuantityExact = freshItem.availableQuantity.value
                        )
                    }
                    val resolvedWarehouseScope = buildWarehouseScopeKey(current.currentSession).copy(
                        companyId = batch.companyId.value,
                        warehouseId = batch.warehouseId.value
                    )
                    val mergedAvailability = if (current.warehouseAvailabilityScope == resolvedWarehouseScope) {
                        current.warehouseAvailabilityByProduct + retainedAvailability
                    } else {
                        retainedAvailability
                    }
                    val committedState = current.withResumedDraft(
                        draftId = capture.draftId,
                        restoredItems = restoredItems,
                        hasInsufficientStock = hasInsufficientStock,
                        activeScope = resolvedWarehouseScope,
                        availabilityScope = resolvedWarehouseScope,
                        availabilityByProduct = mergedAvailability,
                        selectedCustomerId = capture.draft.customerId,
                        customerNote = capture.draft.customerNote,
                        discountPreset = capture.draft.discountPreset,
                        customDiscountText = capture.draft.customDiscountText
                    )
                    if (_uiState.compareAndSet(current, committedState)) {
                        break
                    }
                }
            }

            showResumedDraftBanner(capture.draft, hasInsufficientStock)
            return Result.success(Unit)
        } catch (ce: CancellationException) {
            releaseStaleResumeFlag(capture)
            throw ce
        } catch (e: Exception) {
            if (!repository.isScopeActive()) {
                invalidateForInactiveScope()
                return Result.failure(e)
            }
            val (ar, en) = mapDraftLookupFailureBanner(e)
            return failProductionDraftResume(capture, e, ar, en)
        }
    }

    fun deleteSaleDraft(draftId: String) {
        _uiState.update { current ->
            current.copy(
                savedDrafts = current.savedDrafts.filterNot { it.id == draftId },
                activeRecoveryDraftId = if (current.activeRecoveryDraftId == draftId) null else current.activeRecoveryDraftId
            )
        }
    }

    internal suspend fun verifyQuotationExport(reviewed: TraderUiState): Boolean {
        if (_uiState.value !== reviewed || reviewed.currentScreen != TraderScreen.INVOICE_REVIEW ||
            reviewed.isScopeInvalidated || reviewed.basket.isEmpty() || reviewed.isResumingDraft ||
            reviewed.isSubmittingSale || reviewed.isPaymentUnverifiedHold) return false
        val live = productionRepository ?: return repository is OfflineDemoTraderRepository &&
            reviewed.currentSession.isDemoSession && repository.isScopeActive()
        val scope = live.currentAuthScopeSnapshot() ?: return false
        val customer = reviewed.selectedCustomer
        val access = live.customerDirectoryAccess.value
        if (access.revision != reviewed.customerDirectoryRevision || (customer != null && access.denied)) return false
        if (reviewed.isNetworkOffline || live.isNetworkOffline || !live.canExportDocument() ||
            reviewed.currentSession != live.getCurrentSession() || reviewed.businessInfo != live.getBusinessInfo() ||
            reviewed.selectedCustomerId != customer?.id) return false
        val verified = try {
            live.verifyQuotation(scope, reviewed.basket, customer, reviewed.language)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        return verified && _uiState.value === reviewed && !live.isNetworkOffline && live.canExportDocument() &&
            scope == live.currentAuthScopeSnapshot() && live.customerDirectoryAccess.value == access
    }

    fun formatQuotationShareText(): String = formatQuotationShareText(_uiState.value)

    internal fun formatQuotationShareText(state: TraderUiState): String {
        if (state.basket.isEmpty() || state.needsCustomerDecision) return ""
        val lang = state.language
        val b = state.businessInfo
        fun money(value: BigDecimal?) = StitchBidiUtils.formatHumanMoney2dp(value, b.defaultCurrency, lang)
        val totalsAvailable = !state.hasUnresolvedSaleTax
        val custName = state.selectedCustomer?.name(lang)
            ?: state.customerNote.trim().takeIf { it.isNotEmpty() }
            ?: lang.tr("زبون كريم", "Valued Customer")
        val sb = StringBuilder()
        sb.appendLine(b.name(lang))
        sb.appendLine("${b.city(lang)} • ${b.phone}")
        sb.appendLine("--------------------------------")
        sb.appendLine(lang.tr("عرض سعر تجاري (وثيقة غير مرحلة محاسبياً)", "Price Quotation (Non-Posting Commercial Document)"))
        sb.appendLine("${lang.tr("التاريخ", "Date")}: ${WesternFormatters.currentTimestamp()}")
        sb.appendLine("${lang.tr("موجه إلى", "Prepared for")}: $custName")
        sb.appendLine("--------------------------------")
        state.basket.forEachIndexed { idx, item ->
            sb.appendLine(
                "${idx + 1}. ${item.product.name(lang)} (${WesternFormatters.formatInt(item.quantity)} × ${money(item.unitPriceExact.takeIf { item.product.priceExact != null })}) = ${money(item.lineTotalExact.takeIf { totalsAvailable })}"
            )
        }
        sb.appendLine("--------------------------------")
        if (state.hasDiscount) {
            sb.appendLine("${lang.tr("المجموع الفرعي", "Subtotal")}: ${money(state.basketSubtotalExact.takeIf { totalsAvailable })}")
            sb.appendLine("${lang.tr("الخصم المقترح", "Proposed Discount")}: -${money(state.calculatedDiscountExact.takeIf { totalsAvailable })}")
        }
        sb.appendLine("${lang.tr("الصافي الإجمالي لعرض السعر", "Quoted Net Total")}: ${money(state.basketNetTotalExact.takeIf { totalsAvailable })}")
        sb.appendLine(lang.tr("* ملاحظة: عرض السعر لا يخصم من المخزون ولا يقيد ذمة مالية حتى اعتماد البيع.", "* Note: This quotation does not deduct stock or post financial debt until confirmed as a sale."))
        return sb.toString().trim()
    }

    fun updateCustomer(
        customerId: String,
        name: String,
        phone: String,
        address: String,
        creditLimitIls: Double = 1000.0,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        return updateCustomer(
            customerId = customerId,
            name = name,
            phone = phone,
            address = address,
            updatePhone = true,
            updateAddress = true,
            updateCreditLimit = true,
            creditLimit = BigDecimal.valueOf(creditLimitIls),
            onComplete = onComplete
        )
    }

    fun updateCustomer(
        customerId: String,
        name: String,
        phone: String,
        address: String,
        updatePhone: Boolean,
        updateAddress: Boolean,
        updateCreditLimit: Boolean,
        creditLimit: BigDecimal?,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        if (customersDenied || !_uiState.value.currentSession.canReadCustomers() ||
            !canManageCustomers() || !acquireActionLock()) {
            onComplete(false)
            return false
        }

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking {
                    repository.updateCustomer(
                        customerId = customerId,
                        name = name,
                        phone = phone,
                        address = address,
                        updatePhone = updatePhone,
                        updateAddress = updateAddress,
                        updateCreditLimit = updateCreditLimit,
                        creditLimit = creditLimit
                    )
                }
                val success = if (result.isSuccess) {
                    val updated = result.getOrNull()
                    syncFromRepository()
                    _uiState.update { state ->
                        val currency = state.businessInfo.defaultCurrency
                        val limitDesc = if (updateCreditLimit) {
                            creditLimit?.let { " (${StitchBidiUtils.formatHumanMoney2dp(it, currency, state.language)})" } ?: " (${state.language.tr("غير محدد", "Not set")})"
                        } else ""
                        state.copy(
                            selectedCustomerForDetail = updated ?: state.selectedCustomerForDetail,
                            customerBalanceMessageId = null,
                            lastCustomerPaymentMessageAr = "تم تحديث بيانات الزبون «${updated?.nameAr}»$limitDesc",
                            lastCustomerPaymentMessageEn = "Updated customer ${updated?.nameEn}$limitDesc"
                        )
                    }
                    _uiState.value.customerSearchQuery.takeIf { it.isNotBlank() }?.let(::searchCustomers)
                    true
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Customer update failed"
                    showBanner(err, err, isError = true)
                    false
                }
                onComplete(success)
                return success
            } finally {
                releaseActionLock()
            }
        }

        val editingSession = _uiState.value.currentSession
        val access = productionRepository?.customerDirectoryAccess?.value
        viewModelScope.launch {
            fun stillEditing() = ensureActiveScope() && _uiState.value.currentSession == editingSession &&
                !customersDenied && productionRepository?.customerDirectoryAccess?.value == access
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.updateCustomer(
                        customerId = customerId,
                        name = name,
                        phone = phone,
                        address = address,
                        updatePhone = updatePhone,
                        updateAddress = updateAddress,
                        updateCreditLimit = updateCreditLimit,
                        creditLimit = creditLimit
                    )
                }
                if (!stillEditing()) return@launch
                val success = if (result.isSuccess) {
                    val updated = result.getOrNull()
                    syncFromRepository()
                    _uiState.update { state ->
                        val currency = state.businessInfo.defaultCurrency
                        val limitDesc = if (updateCreditLimit) {
                            creditLimit?.let { " (${StitchBidiUtils.formatHumanMoney2dp(it, currency, state.language)})" } ?: " (${state.language.tr("غير محدد", "Not set")})"
                        } else ""
                        state.copy(
                            selectedCustomerForDetail = state.selectedCustomerForDetail?.let { selected ->
                                if (selected.id != updated?.id) selected
                                else selected.copy(
                                    nameAr = updated.nameAr, nameEn = updated.nameEn, phone = updated.phone, code = updated.code,
                                    addressAr = updated.addressAr, addressEn = updated.addressEn,
                                    creditLimitExact = if (updateCreditLimit) updated.creditLimitExact else selected.creditLimitExact
                                )
                            },
                            customerBalanceMessageId = null,
                            lastCustomerPaymentMessageAr = "تم تحديث بيانات الزبون «${updated?.nameAr}»$limitDesc",
                            lastCustomerPaymentMessageEn = "Updated customer ${updated?.nameEn}$limitDesc"
                        )
                    }
                    _uiState.value.customerSearchQuery.takeIf { it.isNotBlank() }?.let(::searchCustomers)
                    true
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Customer update failed"
                    showBanner(err, err, isError = true)
                    false
                }
                onComplete(success)
            } catch (e: Exception) {
                if (!stillEditing()) return@launch
                val err = e.message ?: "Customer update failed"
                showBanner(err, err, isError = true)
                onComplete(false)
            } finally {
                releaseActionLock()
            }
        }
        return false
    }

    // Authentication can be locked before the next UI emission reaches Compose.
    internal fun canExportDocument(reviewed: TraderUiState, destination: TraderScreen): Boolean {
        // A crossfade still composes the outgoing destination with the latest state.
        if (reviewed.isScopeInvalidated || reviewed.currentScreen != destination) return false
        when (destination) {
            TraderScreen.RECEIPT -> if (reviewed.activeReceipt == null || reviewed.isLoadingInvoiceDetail ||
                !reviewed.canReviewReceipt(reviewed.activeReceipt) || reviewed.receiptExportBlock() != null ||
                (productionRepository != null && reviewed.currentSession != productionRepository.getCurrentSession())) return false
            TraderScreen.CUSTOMER_DETAIL -> {
                val customer = reviewed.selectedCustomerForDetail ?: return false
                if (!canReadStatement(reviewed.currentSession)) return false
                if (!reviewed.currentSession.isDemoSession &&
                    (reviewed.selectedCustomerStatement?.customerId != customer.id ||
                        reviewed.isLoadingCustomerStatement || reviewed.customerStatementError != null)) return false
            }
            else -> return false
        }
        val allowed = productionRepository?.canExportDocument()
            ?: (reviewed.currentSession.isDemoSession && repository.isScopeActive())
        return allowed && _uiState.value === reviewed
    }

    // The invoice GET checks live sales.invoice.view. A denial still applies after navigation,
    // but only the original expanded review may use a successful response.
    internal suspend fun verifyReceiptExport(reviewed: TraderUiState): Boolean {
        val live = productionRepository ?: return false
        val receipt = reviewed.activeReceipt ?: return false
        val id = receipt.serverInvoiceUlid ?: return false
        val scope = live.currentAuthScopeSnapshot() ?: return false
        if (live.isNetworkOffline || receiptExportJob?.isActive == true ||
            !canExportDocument(reviewed, TraderScreen.RECEIPT)) return false
        val access = invoiceAccessGeneration
        val generation = invoiceDetailGeneration
        val check = viewModelScope.async {
            val result = live.getSalesInvoiceDetail(id)
            if (access != invoiceAccessGeneration || scope != live.currentAuthScopeSnapshot()) return@async false
            if (result.exceptionOrNull() is SecurityException) {
                // Clear denied history and detail, retaining the cashier’s own checkout evidence.
                denyInvoiceAccess()
                return@async false
            }
            val response = result.getOrNull() ?: return@async false
            if (response.companyId != scope.companyId || response.id.value != id ||
                response.status !in setOf("posted", "void")) return@async false
            val previous = reviewed.selectedInvoiceDetail
            val fresh = com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveInvoiceRecord(response)
            if (previous != null) {
                // The local event link is not part of the server document.
                previous == fresh.copy(clientEventId = previous.clientEventId) &&
                    (!receipt.isCapturedCheckout || receipt.matchesInvoiceForExport(fresh, live.walkInCustomerId.value))
            } else {
                // Only a labelled server list summary may omit detail. Never export a local basket.
                !receipt.needsPostedLines && receipt.customerNote == fresh.customerName.orEmpty() &&
                    receipt.matchesInvoiceForExport(fresh, live.walkInCustomerId.value)
            }
        }
        receiptExportJob = check
        return check.await() && generation == invoiceDetailGeneration && access == invoiceAccessGeneration &&
            !live.isNetworkOffline && scope == live.currentAuthScopeSnapshot() &&
            canExportDocument(reviewed, TraderScreen.RECEIPT)
    }

    // Finish the read in the ViewModel even if the dialog closes, so a denial still clears the ledger.
    // Only the waiting, still-visible dialog can hand its original text to Android.
    internal suspend fun verifyStatementExport(reviewed: TraderUiState): Boolean {
        val live = productionRepository ?: return false
        val statement = reviewed.selectedCustomerStatement ?: return false
        val scope = live.currentAuthScopeSnapshot() ?: return false
        if (!canExportDocument(reviewed, TraderScreen.CUSTOMER_DETAIL) || customerStatementJob?.isActive == true) return false
        val generation = customerStatementGeneration
        val check = viewModelScope.async {
            val result: Result<LiveCustomerStatement> = if (reviewed.isNetworkOffline || live.isNetworkOffline) {
                Result.failure(java.io.IOException())
            } else {
                readStatement(statement.customerId, statement.fromDate, statement.toDate)
            }
            if (generation != customerStatementGeneration || !ensureActiveScope()) return@async false
            val current = _uiState.value
            if (current.currentSession != reviewed.currentSession || current.selectedCustomerStatement !== statement) return@async false
            if (result.getOrNull() != statement) {
                val message = if (result.isFailure) statementError(result.exceptionOrNull())
                    else "تغيّر كشف الحساب. أعد تحميله وراجعه قبل المشاركة. | Statement changed. Reload and review it before sharing."
                _uiState.update { it.copy(selectedCustomerStatement = null, customerStatementError = message) }
                return@async false
            }
            true
        }
        customerStatementJob = check
        return check.await() && generation == customerStatementGeneration && !live.isNetworkOffline &&
            scope == live.currentAuthScopeSnapshot() && canExportDocument(reviewed, TraderScreen.CUSTOMER_DETAIL)
    }

    fun formatCustomerStatementText(customer: Customer): String {
        val state = _uiState.value
        if (!canReadStatement(state.currentSession) || state.isScopeInvalidated || !repository.isScopeActive() ||
            state.isLoadingCustomerStatement || state.customerStatementError != null) return ""
        val lang = state.language
        val b = state.businessInfo
        val currency = b.defaultCurrency
        val liveStatement = state.selectedCustomerStatement?.takeIf { !state.currentSession.isDemoSession && it.customerId == customer.id }
        val sb = StringBuilder()
        sb.appendLine(b.name(lang))
        sb.appendLine("${b.city(lang)} • ${b.phone}")
        sb.appendLine("--------------------------------")
        sb.appendLine(lang.tr("كشف حساب زبون تفصيلي", "Customer Account Statement"))
        // A fresh statement verifies the account name, not cached directory details.
        val identity = liveStatement?.customerName ?: "${customer.name(lang)} (${customer.phone})"
        sb.appendLine("${lang.tr("الزبون", "Customer")}: $identity")
        sb.appendLine("${lang.tr("تاريخ الكشف", "Statement Date")}: ${WesternFormatters.currentTimestamp()}")
        if (liveStatement != null && (liveStatement.fromDate != null || liveStatement.toDate != null)) {
            val fromLabel = liveStatement.fromDate ?: "—"
            val toLabel = liveStatement.toDate ?: "—"
            sb.appendLine("${lang.tr("الفترة", "Period")}: $fromLabel -> $toLabel")
        }
        if (liveStatement == null) {
            val limitDisplay = customer.creditLimitExact?.let { StitchBidiUtils.formatHumanMoney2dp(it, currency, lang) }
                ?: lang.tr("غير محدد", "Not set")
            sb.appendLine("${lang.tr("سقف الائتمان", "Credit Limit")}: $limitDisplay")
        }

        if (liveStatement != null) {
            sb.appendLine("--------------------------------")
            val orderedSummaries = liveStatement.currencies.values.sortedWith(
                compareBy<com.example.data.mobile.merchantread.CustomerStatementCurrencySummary> { it.currency != currency }
                    .thenBy { it.currency }
            )
            if (orderedSummaries.isEmpty()) {
                sb.appendLine(lang.tr("لا توجد أرصدة أو حركات مسجلة في كشف الحساب", "No balances or entries in statement"))
            } else {
                orderedSummaries.forEachIndexed { idx, summary ->
                    if (idx > 0) sb.appendLine("--------------------------------")
                    val currCode = summary.currency
                    val closingBal = summary.closingBalance
                    val closingDisplay = when {
                        closingBal > BigDecimal.ZERO -> lang.tr(
                            "ذمة مستحقة للمتجر: ${StitchBidiUtils.formatHumanMoney2dp(closingBal, currCode, lang)}",
                            "Balance Due to Store: ${StitchBidiUtils.formatHumanMoney2dp(closingBal, currCode, lang)}"
                        )
                        closingBal < BigDecimal.ZERO -> lang.tr(
                            "رصيد مقدم للزبون: ${StitchBidiUtils.formatHumanMoney2dp(closingBal.abs(), currCode, lang)}",
                            "Customer Advance Credit: ${StitchBidiUtils.formatHumanMoney2dp(closingBal.abs(), currCode, lang)}"
                        )
                        else -> lang.tr(
                            "الحساب خالص (${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currCode, lang)})",
                            "Settled Account (${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currCode, lang)})"
                        )
                    }
                    sb.appendLine(lang.tr("العملة ($currCode) — الرصيد الختامي: $closingDisplay", "Currency ($currCode) — Closing Balance: $closingDisplay"))
                    sb.appendLine(
                        lang.tr(
                            "الرصيد الافتتاحي: ${StitchBidiUtils.formatHumanMoney2dp(summary.openingBalance, currCode, lang)} | مدين: ${StitchBidiUtils.formatHumanMoney2dp(summary.totalDebits, currCode, lang)} | دائن: ${StitchBidiUtils.formatHumanMoney2dp(summary.totalCredits, currCode, lang)}",
                            "Opening: ${StitchBidiUtils.formatHumanMoney2dp(summary.openingBalance, currCode, lang)} | Debits: ${StitchBidiUtils.formatHumanMoney2dp(summary.totalDebits, currCode, lang)} | Credits: ${StitchBidiUtils.formatHumanMoney2dp(summary.totalCredits, currCode, lang)}"
                        )
                    )
                    if (summary.entries.isEmpty()) {
                        sb.appendLine(lang.tr("لا توجد حركات بهذه العملة", "No entries in this currency"))
                    } else {
                        summary.entries.forEach { entry ->
                            val mov = when {
                                entry.debit > BigDecimal.ZERO && entry.credit <= BigDecimal.ZERO ->
                                    "+${StitchBidiUtils.formatHumanMoney2dp(entry.debit, currCode, lang)}"
                                entry.credit > BigDecimal.ZERO && entry.debit <= BigDecimal.ZERO ->
                                    "-${StitchBidiUtils.formatHumanMoney2dp(entry.credit, currCode, lang)}"
                                entry.debit > BigDecimal.ZERO && entry.credit > BigDecimal.ZERO ->
                                    "+${StitchBidiUtils.formatHumanMoney2dp(entry.debit, currCode, lang)} / -${StitchBidiUtils.formatHumanMoney2dp(entry.credit, currCode, lang)}"
                                else -> StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currCode, lang)
                            }
                            val entryBal = StitchBidiUtils.formatHumanMoney2dp(entry.balance, currCode, lang)
                            val titlePart = if (entry.description.isNotBlank()) "${entry.number} (${entry.description})" else entry.number
                            sb.appendLine("${entry.date} | $titlePart | $mov | ${lang.tr("الرصيد", "Bal")}: $entryBal")
                        }
                    }
                }
            }
            return sb.toString().trim()
        }

        val txs = state.customerTransactions.filter { it.customerId == customer.id }
        val balExact = customer.balanceExact
        val balStr = when {
            balExact == null -> lang.tr("غير متاح (يتطلب تحديث كشف الحساب)", "Unavailable (statement refresh required)")
            balExact > BigDecimal.ZERO -> lang.tr(
                "ذمة مستحقة للمتجر: ${StitchBidiUtils.formatHumanMoney2dp(balExact, currency, lang)}",
                "Balance Due to Store: ${StitchBidiUtils.formatHumanMoney2dp(balExact, currency, lang)}"
            )
            balExact < BigDecimal.ZERO -> lang.tr(
                "رصيد مقدم للزبون: ${StitchBidiUtils.formatHumanMoney2dp(balExact.abs(), currency, lang)}",
                "Customer Advance Credit: ${StitchBidiUtils.formatHumanMoney2dp(balExact.abs(), currency, lang)}"
            )
            else -> lang.tr(
                "الحساب خالص (${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)})",
                "Settled Account (${StitchBidiUtils.formatHumanMoney2dp(BigDecimal.ZERO, currency, lang)})"
            )
        }
        sb.appendLine(if (balExact == null) "${lang.tr("الرصيد الحالي", "Current Balance")}: $balStr" else balStr)
        if (!state.currentSession.isDemoSession) {
            sb.appendLine(
                lang.tr(
                    "ملاحظة: يتم عرض الملخص المحمّل حالياً لأن كشف الحساب المباشر الكامل غير محمّل.",
                    "Note: Full live statement is not loaded — showing currently loaded summary."
                )
            )
        }
        sb.appendLine("--------------------------------")
        txs.forEach { tx ->
            val txCurr = tx.currency
            val mov = if (tx.debitExact > BigDecimal.ZERO && tx.creditExact <= BigDecimal.ZERO) {
                "+${StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, txCurr, lang)}"
            } else if (tx.creditExact > BigDecimal.ZERO && tx.debitExact <= BigDecimal.ZERO) {
                "-${StitchBidiUtils.formatHumanMoney2dp(tx.creditExact, txCurr, lang)}"
            } else if (tx.debitExact > BigDecimal.ZERO && tx.creditExact > BigDecimal.ZERO && tx.debitExact > tx.creditExact) {
                val netDebit = tx.debitExact.subtract(tx.creditExact)
                lang.tr(
                    "إجمالي ${StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, txCurr, lang)} / مدفوع ${StitchBidiUtils.formatHumanMoney2dp(tx.creditExact, txCurr, lang)} / متبقي +${StitchBidiUtils.formatHumanMoney2dp(netDebit, txCurr, lang)}",
                    "Total ${StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, txCurr, lang)} / Paid ${StitchBidiUtils.formatHumanMoney2dp(tx.creditExact, txCurr, lang)} / Rem +${StitchBidiUtils.formatHumanMoney2dp(netDebit, txCurr, lang)}"
                )
            } else if (tx.debitExact > BigDecimal.ZERO && tx.creditExact > BigDecimal.ZERO) {
                val debit = StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, txCurr, lang)
                val credit = StitchBidiUtils.formatHumanMoney2dp(tx.creditExact, txCurr, lang)
                val effect = if (tx.debitExact.compareTo(tx.creditExact) == 0) {
                    lang.tr(" (دون تغيير في الرصيد)", " (balance unchanged)")
                } else ""
                "+$debit / -$credit$effect"
            } else {
                StitchBidiUtils.formatHumanMoney2dp(tx.debitExact, txCurr, lang)
            }
            val runBalStr = tx.runningBalanceExact?.let { StitchBidiUtils.formatHumanMoney2dp(it, txCurr, lang) }
                ?: lang.tr("غير متاح", "Unavailable")
            sb.appendLine("${tx.date} | ${tx.type(lang)} | $mov | ${lang.tr("الرصيد", "Bal")}: $runBalStr")
        }
        return sb.toString().trim()
    }

    fun saveSupplier(
        supplierId: String?,
        name: String,
        company: String,
        phone: String,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        if (!acquireActionLock()) {
            onComplete(false)
            return false
        }

        val opId = if (supplierId == null) _uiState.value.draftSupplierCreateOperationId else ""
        if (repository is OfflineDemoTraderRepository) {
            try {
                val session = _uiState.value.currentSession
                val result = kotlinx.coroutines.runBlocking {
                    repository.saveSupplier(supplierId, name, company, phone, session, opId)
                }
                val success = if (result.isSuccess) {
                    val saved = result.getOrNull()
                    syncFromRepository()
                    val nextOpId = if (supplierId == null) repository.rotateDraftOperationId("supplier_create") else _uiState.value.draftSupplierCreateOperationId
                    _uiState.update { state ->
                        val msgAr = if (supplierId == null) "تمت إضافة المورد «${saved?.nameAr}»" else "تم تحديث بيانات المورد «${saved?.nameAr}»"
                        val msgEn = if (supplierId == null) "Added supplier ${saved?.nameEn}" else "Updated supplier ${saved?.nameEn}"
                        state.copy(
                            draftSupplierCreateOperationId = nextOpId,
                            activeSupplierCreateDraft = if (supplierId == null) null else state.activeSupplierCreateDraft,
                            isSupplierCreateRecovering = if (supplierId == null) false else state.isSupplierCreateRecovering,
                            selectedSupplierForDetail = saved ?: state.selectedSupplierForDetail,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.CONTACT,
                                msgAr,
                                msgEn,
                                supplierId = saved?.id ?: supplierId
                            )
                        )
                    }
                    _uiState.value.supplierSearchQuery.takeIf { it.isNotBlank() }?.let(::searchSuppliers)
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Supplier save failed"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.CONTACT,
                                errAr,
                                errEn,
                                supplierId = supplierId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
                return success
            } finally {
                releaseActionLock()
            }
        }

        val editingSession = _uiState.value.currentSession
        val access = productionRepository?.supplierDirectoryAccess?.value
        viewModelScope.launch {
            fun stillEditing() = ensureActiveScope() && _uiState.value.currentSession == editingSession &&
                !suppliersDenied && productionRepository?.supplierDirectoryAccess?.value == access
            try {
                val session = _uiState.value.currentSession
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.saveSupplier(supplierId, name, company, phone, session, opId)
                }
                if (!stillEditing()) return@launch
                val success = if (result.isSuccess) {
                    val saved = result.getOrNull()
                    syncFromRepository()
                    val nextOpId = if (supplierId == null) repository.rotateDraftOperationId("supplier_create") else _uiState.value.draftSupplierCreateOperationId
                    _uiState.update { state ->
                        val msgAr = if (supplierId == null) "تمت إضافة المورد «${saved?.nameAr}»" else "تم تحديث بيانات المورد «${saved?.nameAr}»"
                        val msgEn = if (supplierId == null) "Added supplier ${saved?.nameEn}" else "Updated supplier ${saved?.nameEn}"
                        state.copy(
                            draftSupplierCreateOperationId = nextOpId,
                            activeSupplierCreateDraft = if (supplierId == null) null else state.activeSupplierCreateDraft,
                            isSupplierCreateRecovering = if (supplierId == null) false else state.isSupplierCreateRecovering,
                            selectedSupplierForDetail = when {
                                supplierId == null -> saved ?: state.selectedSupplierForDetail
                                saved == null -> state.selectedSupplierForDetail
                                else -> state.selectedSupplierForDetail?.let { selected ->
                                    if (selected.id != saved.id) selected else selected.copy(
                                        nameAr = saved.nameAr, nameEn = saved.nameEn,
                                        phone = saved.phone, code = saved.code
                                    )
                                }
                            },
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.CONTACT,
                                msgAr,
                                msgEn,
                                supplierId = saved?.id ?: supplierId
                            )
                        )
                    }
                    _uiState.value.supplierSearchQuery.takeIf { it.isNotBlank() }?.let(::searchSuppliers)
                    true
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Supplier save failed"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.CONTACT,
                                errAr,
                                errEn,
                                supplierId = supplierId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                    false
                }
                onComplete(success)
            } catch (e: Exception) {
                if (!stillEditing()) return@launch
                val rawErr = e.message ?: "Supplier save failed"
                val parts = rawErr.split(" | ", limit = 2)
                val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                _uiState.update {
                    it.copy(
                        supplierFeedback = SupplierFeedback(
                            SupplierFeedback.Action.CONTACT,
                            errAr,
                            errEn,
                            supplierId = supplierId, isError = true
                        )
                    )
                }
                showBanner(errAr, errEn, isError = true)
                onComplete(false)
            } finally {
                releaseActionLock()
            }
        }
        return false
    }

    private var supplierSearchJob: Job? = null
    private var supplierSearchGeneration = 0L
    private var customerSearchJob: Job? = null
    private var customerSearchGeneration = 0L

    // The generation also changes when a picker closes or a session is replaced.
    private fun <T> partySearch(
        delayFirstPage: Boolean,
        current: () -> Boolean,
        delivery: () -> ProductionTraderRepository.PartyDelivery<T, *>?,
        fetch: suspend () -> Result<PartyPage<T>>,
        publish: (PartyPage<T>?, String?, (List<T>) -> List<T>) -> Unit
    ) = viewModelScope.launch {
        if (delayFirstPage) delay(250)
        if (!current() || !ensureActiveScope()) return@launch
        delivery().use { live ->
            val page = try {
                fetch().getOrThrow()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (current() && ensureActiveScope()) publish(null, error.message ?: "Search failed") { it }
                return@launch
            }
            if (!current() || !ensureActiveScope()) return@launch
            if (live == null) publish(page, null) { it }
            else live.publish(page) { resolve -> publish(page, null, resolve) }
        }
    }

    fun searchSuppliers(query: String) {
        val session = _uiState.value.currentSession
        if (!session.canManageSuppliers() || !ensureActiveScope()) return
        supplierSearchJob?.cancel()
        val generation = ++supplierSearchGeneration
        val revision = productionRepository?.supplierDirectoryAccess?.value?.revision
        _uiState.update {
            it.copy(
                supplierSearchQuery = query,
                supplierSearchResults = null,
                supplierSearchHasMore = false,
                isSearchingSuppliers = query.isNotBlank(),
                supplierSearchError = null
            )
        }
        if (query.isBlank()) return
        supplierSearchJob = partySearch(
            delayFirstPage = true,
            current = {
                generation == supplierSearchGeneration && session == _uiState.value.currentSession &&
                    productionRepository?.supplierDirectoryAccess?.value?.revision == revision
            },
            delivery = { productionRepository?.supplierPartyDelivery() },
            fetch = { repository.searchSuppliers(query.trim()) }
        ) { page, error, resolve ->
            _uiState.update {
                val rows = resolve(page?.rows.orEmpty())
                it.copy(
                    supplierSearchResults = rows,
                    selectedSupplierForDetail = it.selectedSupplierForDetail?.let { selected ->
                        val hit = rows.firstOrNull { row -> row.id == selected.id }
                        if (productionRepository == null || hit == null) selected
                        else selected.copy(balanceOwedExact = hit.balanceOwedExact, advancesExact = hit.advancesExact)
                    },
                    supplierSearchHasMore = page?.hasMore == true,
                    isSearchingSuppliers = false,
                    supplierSearchError = error
                )
            }
        }
    }

    fun searchCustomers(query: String) = requestCustomers(query, null)

    fun loadMoreCustomers() {
        val state = _uiState.value
        if (state.isLoadingMoreCustomers || state.isSearchingCustomers || !state.customerSearchHasMore) return
        requestCustomers(state.customerSearchQuery, state.customerSearchNextCursor ?: return)
    }

    private fun requestCustomers(query: String, cursor: String?) {
        val session = _uiState.value.currentSession
        if (!session.canReadCustomers() || !ensureActiveScope()) return
        customerSearchJob?.cancel()
        val generation = ++customerSearchGeneration
        val revision = productionRepository?.customerDirectoryAccess?.value?.revision
        _uiState.update {
            it.copy(
                customerSearchQuery = query,
                customerSearchResults = if (cursor == null) null else it.customerSearchResults,
                customerSearchHasMore = cursor != null,
                customerSearchNextCursor = cursor,
                isSearchingCustomers = cursor == null && query.isNotBlank(),
                isLoadingMoreCustomers = cursor != null,
                customerSearchError = null
            )
        }
        if (query.isBlank()) return
        customerSearchJob = partySearch(
            delayFirstPage = cursor == null,
            current = {
                generation == customerSearchGeneration && session == _uiState.value.currentSession &&
                    productionRepository?.customerDirectoryAccess?.value?.revision == revision
            },
            delivery = { productionRepository?.customerPartyDelivery() },
            fetch = { repository.searchCustomers(query.trim(), cursor) }
        ) { page, error, resolve ->
            _uiState.update { state ->
                val preceding = if (cursor != null && page != null) state.customerSearchResults.orEmpty() else emptyList()
                val rows = (preceding + page?.rows.orEmpty()).associateBy(Customer::id).values.toList()
                state.copy(
                    customerSearchResults = resolve(rows),
                    customerSearchHasMore = page?.hasMore == true,
                    customerSearchNextCursor = page?.cursor,
                    isSearchingCustomers = false,
                    isLoadingMoreCustomers = false,
                    customerSearchError = error
                )
            }
        }
    }

    private var productSearchJob: Job? = null
    private var productSearchGeneration = 0L

    fun searchProductsOnServer(query: String) {
        if (!ensureActiveScope()) return
        val session = _uiState.value.currentSession
        if (session.isDemoSession || _uiState.value.isNetworkOffline) {
            productSearchJob?.cancel()
            productSearchGeneration++
            _uiState.update {
                it.copy(
                    productSearchQuery = query,
                    productSearchResults = null,
                    isSearchingProducts = false,
                    productSearchError = null
                )
            }
            return
        }
        productSearchJob?.cancel()
        val trimmed = query.trim()
        val generation = ++productSearchGeneration
        if (trimmed.isBlank()) {
            _uiState.update {
                it.copy(
                    productSearchQuery = "",
                    productSearchResults = null,
                    isSearchingProducts = false,
                    productSearchError = null
                )
            }
            return
        }
        _uiState.update { state ->
            val committed = state.productSearchQuery.trim()
            val canKeepDuringDebounce = state.productSearchResults != null &&
                committed.isNotEmpty() &&
                (trimmed.startsWith(committed, ignoreCase = true) ||
                    committed.startsWith(trimmed, ignoreCase = true))
            state.copy(
                productSearchQuery = if (canKeepDuringDebounce) state.productSearchQuery else "",
                productSearchResults = if (canKeepDuringDebounce) state.productSearchResults else null,
                isSearchingProducts = true,
                productSearchError = null
            )
        }
        productSearchJob = viewModelScope.launch {
            delay(250)
            if (!ensureActiveScope()) return@launch
            try {
                val res = repository.searchProductsOnServer(trimmed, limit = 30)
                if (!ensureActiveScope()) return@launch
                if (generation == productSearchGeneration) {
                    if (res.isSuccess) {
                        _uiState.update {
                            it.copy(
                                productSearchQuery = query,
                                productSearchResults = res.getOrThrow(),
                                isSearchingProducts = false,
                                productSearchError = null
                            )
                        }
                    } else {
                        val errMsg = res.exceptionOrNull()?.message ?: "Product search failed"
                        _uiState.update {
                            it.copy(
                                productSearchQuery = query,
                                productSearchResults = emptyList(),
                                isSearchingProducts = false,
                                productSearchError = errMsg
                            )
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (!ensureActiveScope()) return@launch
                if (generation == productSearchGeneration) {
                    _uiState.update {
                        it.copy(
                            productSearchQuery = query,
                            productSearchResults = emptyList(),
                            isSearchingProducts = false,
                            productSearchError = e.message
                        )
                    }
                }
            }
        }
    }

    fun confirmPhysicalGoodsReceiptResult(
        billId: String,
        productId: String,
        receivedQty: BigDecimal,
        batchNote: String = "",
        operationId: String = "",
        lineId: String? = null,
        onComplete: (Result<StockMovement>) -> Unit = {}
    ): Result<StockMovement> {
        if (!acquireActionLock()) {
            val err = Result.failure<StockMovement>(IllegalStateException("Action in progress"))
            onComplete(err)
            return err
        }

        val opId = operationId.ifBlank {
            if (productionRepository == null) _uiState.value.draftGrnOperationId else java.util.UUID.randomUUID().toString()
        }
        val session = _uiState.value.currentSession

        if (repository is OfflineDemoTraderRepository) {
            try {
                val result = kotlinx.coroutines.runBlocking {
                    repository.confirmPhysicalGoodsReceipt(billId, productId, receivedQty, batchNote, session, opId, lineId)
                }
                if (result.isSuccess) {
                    val updatedProducts = repository.getProducts()
                    val updatedSuppliers = repository.getSuppliers()
                    val updatedBills = repository.getPurchaseBills()
                    _uiState.update { state ->
                        state.copy(
                            draftGrnOperationId = repository.rotateDraftOperationId("goods_receipt_note"),
                            products = updatedProducts,
                            stockMovements = repository.getStockMovements(),
                            suppliers = updatedSuppliers,
                            purchaseBills = updatedBills,
                            supplierPayments = repository.getSupplierPayments(),
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.RECEIPT,
                                "تم اعتماد سند الاستلام المخزني",
                                "Physical Goods Receipt confirmed",
                                billId = billId
                            )
                        )
                    }
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Goods receipt rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.RECEIPT,
                                errAr,
                                errEn,
                                billId = billId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                }
                onComplete(result)
                return result
            } finally {
                releaseActionLock()
            }
        }

        viewModelScope.launch {
            try {
                val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                    val attempt = receiptSession?.state?.value
                    if (productionRepository != null && attempt?.operation == opId && attempt.busy &&
                        attempt.bill == billId && attempt.line == lineId) {
                        productionRepository.submitReceipt(billId, productId, receivedQty, batchNote, opId, lineId,
                            recovering = attempt.pending != null, reviewedReceipts = attempt.reviewedReceipts)
                    } else {
                        repository.confirmPhysicalGoodsReceipt(billId, productId, receivedQty, batchNote, session, opId, lineId)
                    }
                }
                if (result.isSuccess) {
                    val updatedProducts = repository.getProducts()
                    val updatedSuppliers = repository.getSuppliers()
                    val updatedBills = repository.getPurchaseBills()
                    _uiState.update { state ->
                        state.copy(
                            draftGrnOperationId = java.util.UUID.randomUUID().toString(),
                            products = updatedProducts,
                            stockMovements = repository.getStockMovements(),
                            suppliers = updatedSuppliers,
                            purchaseBills = updatedBills,
                            supplierPayments = repository.getSupplierPayments(),
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.RECEIPT,
                                "تم اعتماد سند الاستلام المخزني",
                                "Physical Goods Receipt confirmed",
                                billId = billId
                            )
                        )
                    }
                } else {
                    val rawErr = result.exceptionOrNull()?.message ?: "Goods receipt rejected"
                    val parts = rawErr.split(" | ", limit = 2)
                    val errAr = parts.firstOrNull()?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    val errEn = parts.getOrNull(1)?.trim().takeUnless { it.isNullOrEmpty() } ?: rawErr
                    _uiState.update {
                        it.copy(
                            supplierPaymentCheck = null,
                            supplierFeedback = SupplierFeedback(
                                SupplierFeedback.Action.RECEIPT,
                                errAr,
                                errEn,
                                billId = billId, isError = true
                            )
                        )
                    }
                    showBanner(errAr, errEn, isError = true)
                }
                onComplete(result)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                onComplete(Result.failure(cancelled))
                throw cancelled
            } catch (e: Exception) {
                val err = Result.failure<StockMovement>(e)
                val msg = e.message ?: "Goods receipt rejected"
                showBanner(msg, msg, isError = true)
                onComplete(err)
            } finally {
                releaseActionLock()
            }
        }
        return Result.failure(IllegalStateException("Action in progress"))
    }

    fun confirmPhysicalGoodsReceiptResult(
        billId: String,
        productId: String,
        receivedQty: Int,
        batchNote: String = "",
        operationId: String = "",
        lineId: String? = null,
        onComplete: (Result<StockMovement>) -> Unit = {}
    ): Result<StockMovement> = confirmPhysicalGoodsReceiptResult(billId, productId, BigDecimal(receivedQty), batchNote, operationId, lineId, onComplete)

    fun confirmPhysicalGoodsReceipt(
        billId: String,
        productId: String,
        receivedQty: Int,
        batchNote: String = "",
        operationId: String = "",
        lineId: String? = null,
        onComplete: (Boolean) -> Unit = {}
    ): Boolean {
        val result = confirmPhysicalGoodsReceiptResult(billId, productId, BigDecimal(receivedQty), batchNote, operationId, lineId) { res ->
            onComplete(res.isSuccess)
        }
        return result.isSuccess
    }

    fun updateStartingDrawerCash(openingIls: Double): Boolean {
        val session = _uiState.value.currentSession
        if (!session.canViewReports()) return false
        if (openingIls < 0.0) return false
        val exactOpening = BigDecimal(openingIls.toString()).setScale(2, RoundingMode.HALF_UP).toDouble()
        _uiState.update {
            it.copy(
                startingDrawerCashIls = exactOpening,
                isShiftClosedPreview = false,
                shiftClosedTimestamp = null
            )
        }
        return true
    }

    private var customerSettlementJob: Job? = null
    private var customerSettlementGeneration = 0L

    private var customerSettlementOwner: String? = null

    fun loadCustomerSettlementTargets(customerId: String, resetPagination: Boolean = false): Job {
        if (customerId.isBlank() || customersDenied || !_uiState.value.currentSession.canReadCustomers() ||
            !ensureActiveScope()) return Job().apply { complete() }
        val restart = resetPagination || customerSettlementOwner != customerId
        if (!restart && _uiState.value.isLoadingCustomerSettlementTargets) {
            customerSettlementJob?.let { return it }
        }
        customerSettlementOwner = customerId
        if (restart) {
            customerSettlementJob?.cancel()
        }
        val generation = if (restart) ++customerSettlementGeneration else customerSettlementGeneration
        val currentCursor = if (restart) null else _uiState.value.customerSettlementTargetsNextCursor

        _uiState.update { state ->
            state.copy(
                isLoadingCustomerSettlementTargets = true,
                customerSettlementTargetsError = null,
                customerSettlementTargets = if (restart) emptyList() else state.customerSettlementTargets,
                customerSettlementTargetsNextCursor = if (restart) null else state.customerSettlementTargetsNextCursor,
                customerSettlementTargetsHasMore = if (restart) false else state.customerSettlementTargetsHasMore
            )
        }

        val job = viewModelScope.launch {
            try {
                val res = repository.getCustomerSettlementTargets(
                    customerId = customerId,
                    currency = productionRepository?.baseCurrency,
                    limit = 50,
                    cursor = currentCursor
                )
                if (generation == customerSettlementGeneration) {
                    if (res.isSuccess) {
                        val data = res.getOrThrow()
                        require(data.partyId == customerId)
                        _uiState.update { state ->
                            val existing = if (restart) emptyList() else state.customerSettlementTargets
                            val rows = (existing + data.targets).associateBy { it.targetType to it.targetId }.values.toList()
                            state.copy(
                                customerSettlementTargets = rows,
                                customerSettlementTargetsHasMore = data.hasMore,
                                customerSettlementTargetsNextCursor = data.nextCursor,
                                isLoadingCustomerSettlementTargets = false,
                                customerSettlementTargetsError = null
                            )
                        }
                    } else {
                        val ex = res.exceptionOrNull()
                        val err = ex?.message ?: "Failed to load customer settlement targets"
                        _uiState.update { state ->
                            state.copy(
                                isLoadingCustomerSettlementTargets = false,
                                customerSettlementTargets = emptyList(),
                                customerSettlementTargetsHasMore = false,
                                customerSettlementTargetsNextCursor = null,
                                customerSettlementTargetsError = err
                            )
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (generation == customerSettlementGeneration) {
                    _uiState.update { state ->
                        state.copy(
                            isLoadingCustomerSettlementTargets = false,
                            customerSettlementTargets = emptyList(),
                            customerSettlementTargetsHasMore = false,
                            customerSettlementTargetsNextCursor = null,
                            customerSettlementTargetsError = e.message ?: "Error loading customer settlement targets"
                        )
                    }
                }
            }
        }
        customerSettlementJob = job
        return job
    }

    fun resetCustomerSettlementTargets() {
        customerSettlementOwner = null
        customerSettlementJob?.cancel()
        customerSettlementGeneration++
        _uiState.update { state ->
            state.copy(
                customerSettlementTargets = emptyList(),
                isLoadingCustomerSettlementTargets = false,
                customerSettlementTargetsError = null,
                customerSettlementTargetsHasMore = false,
                customerSettlementTargetsNextCursor = null
            )
        }
    }

    private var supplierSettlementJob: Job? = null
    private var supplierSettlementGeneration = 0L

    private var supplierSettlementOwner: String? = null

    fun loadSupplierSettlementTargets(supplierId: String, resetPagination: Boolean = false): Job {
        if (supplierId.isBlank() || !_uiState.value.currentSession.canReadVendorBalances()) {
            resetSupplierSettlementTargets()
            return Job().apply { complete() }
        }
        val restart = resetPagination || supplierSettlementOwner != supplierId
        if (!restart && _uiState.value.isLoadingSupplierSettlementTargets) {
            supplierSettlementJob?.let { return it }
        }
        supplierSettlementOwner = supplierId
        if (restart) {
            supplierSettlementJob?.cancel()
        }
        val generation = if (restart) ++supplierSettlementGeneration else supplierSettlementGeneration
        val currentCursor = if (restart) null else _uiState.value.supplierSettlementTargetsNextCursor

        _uiState.update { state ->
            state.copy(
                isLoadingSupplierSettlementTargets = true,
                supplierSettlementTargetsError = null,
                supplierSettlementTargets = if (restart) emptyList() else state.supplierSettlementTargets,
                supplierSettlementTargetsNextCursor = if (restart) null else state.supplierSettlementTargetsNextCursor,
                supplierSettlementTargetsHasMore = if (restart) false else state.supplierSettlementTargetsHasMore
            )
        }

        val job = viewModelScope.launch {
            try {
                val res = repository.getSupplierSettlementTargets(
                    supplierId = supplierId,
                    currency = productionRepository?.baseCurrency,
                    limit = 50,
                    cursor = currentCursor
                )
                if (generation == supplierSettlementGeneration) {
                    if (res.isSuccess) {
                        val data = res.getOrThrow()
                        require(data.partyId == supplierId)
                        _uiState.update { state ->
                            val existing = if (restart) emptyList() else state.supplierSettlementTargets
                            val rows = (existing + data.targets).associateBy { it.targetType to it.targetId }.values.toList()
                            state.copy(
                                supplierSettlementTargets = rows,
                                supplierSettlementTargetsHasMore = data.hasMore,
                                supplierSettlementTargetsNextCursor = data.nextCursor,
                                isLoadingSupplierSettlementTargets = false,
                                supplierSettlementTargetsError = null
                            )
                        }
                    } else {
                        val ex = res.exceptionOrNull()
                        val rawErr = ex?.message ?: "Failed to load supplier settlement targets"
                        val isCostDenied = rawErr.contains("403") || rawErr.contains("FORBIDDEN") || rawErr.contains("purchasing cost")
                        val err = if (isCostDenied) {
                            "غير مصرح: استعراض الذمم المالية للموردين يتطلب صلاحية تكلفة المشتريات | Permission denied: Viewing supplier financial settlement targets requires purchasing cost permission"
                        } else {
                            rawErr
                        }
                        _uiState.update { state ->
                            state.copy(
                                isLoadingSupplierSettlementTargets = false,
                                supplierSettlementTargets = emptyList(),
                                supplierSettlementTargetsHasMore = false,
                                supplierSettlementTargetsNextCursor = null,
                                supplierSettlementTargetsError = err
                            )
                        }
                    }
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                if (generation == supplierSettlementGeneration) {
                    _uiState.update { state ->
                        state.copy(
                            isLoadingSupplierSettlementTargets = false,
                            supplierSettlementTargets = emptyList(),
                            supplierSettlementTargetsHasMore = false,
                            supplierSettlementTargetsNextCursor = null,
                            supplierSettlementTargetsError = e.message ?: "Error loading supplier settlement targets"
                        )
                    }
                }
            }
        }
        supplierSettlementJob = job
        return job
    }

    fun resetSupplierSettlementTargets() {
        supplierSettlementOwner = null
        supplierSettlementJob?.cancel()
        supplierSettlementGeneration++
        _uiState.update { state ->
            state.copy(
                supplierSettlementTargets = emptyList(),
                isLoadingSupplierSettlementTargets = false,
                supplierSettlementTargetsError = null,
                supplierSettlementTargetsHasMore = false,
                supplierSettlementTargetsNextCursor = null
            )
        }
    }

    fun updateCountedPhysicalCashText(rawInput: String) {
        val sanitized = WesternFormatters.sanitizeWesternDigits(rawInput)
        _uiState.update {
            it.copy(countedPhysicalCashText = sanitized)
        }
    }

    fun toggleShiftClosePreview(closed: Boolean) {
        if (!_uiState.value.currentSession.isDemoSession) {
            openShiftCloseDialog(closed)
            return
        }
        _uiState.update {
            it.copy(
                isShiftClosedPreview = closed,
                shiftClosedTimestamp = if (closed) WesternFormatters.currentTimestamp() else null
            )
        }
    }

    private fun TraderUiState.canAccessCount() = !isScopeInvalidated && !reportAccessDenied &&
        currentSession.canViewReports() && (productionRepository == null || currentSession == initialSession)

    fun openShiftCloseDialog(open: Boolean) {
        if (open) {
            if (!ensureActiveScope() || reportsDenied || !_uiState.value.canAccessCount()) return
            val draftId = repository.getDraftOperationId("shift_close")
            val payload = repository.getActiveDraftPayload("shift_close")
            val isRecovering = repository.isDraftRecovering("shift_close")
            val recCount = payload?.properties?.get("counted_cash")?.asString()
            val recNotes = payload?.properties?.get("notes")?.asString()
            _uiState.update { current ->
                val isDemo = current.currentSession.isDemoSession
                val review = current.liveShiftSummary.takeUnless { isRecovering }
                val sameReview = current.shiftCloseReview == review
                val countInput = when {
                    isRecovering && recCount != null -> recCount
                    sameReview && current.shiftCloseCountedCashInput.isNotBlank() -> current.shiftCloseCountedCashInput
                    recCount != null -> recCount
                    !isDemo -> "" // Production requires explicitly entered actual count: no book/demo copy or defaults
                    else -> current.countedPhysicalCashText
                }
                val notesInput = when {
                    isRecovering -> recNotes.orEmpty()
                    sameReview && current.shiftCloseNotesInput.isNotBlank() -> current.shiftCloseNotesInput
                    recNotes != null -> recNotes
                    else -> ""
                }
                current.copy(
                    isShiftCloseDialogOpen = true,
                    countFeedback = null,
                    shiftCloseReview = review,
                    draftShiftCloseOperationId = draftId,
                    activeShiftCloseDraft = payload,
                    isShiftCloseRecovering = isRecovering,
                    shiftCloseCountedCashInput = countInput,
                    shiftCloseNotesInput = notesInput,
                    shiftCloseError = null
                )
            }
        } else {
            _uiState.update { current ->
                current.copy(
                    isShiftCloseDialogOpen = false,
                    shiftCloseError = null
                )
            }
        }
    }

    fun updateShiftCloseCountedCash(text: String) {
        if (_uiState.value.isShiftCloseRecovering) return
        val sanitized = WesternFormatters.decimalEdit(text)
        _uiState.update {
            it.copy(shiftCloseCountedCashInput = sanitized, shiftCloseError = null, countFeedback = null)
        }
    }

    fun updateShiftCloseNotes(text: String) {
        if (_uiState.value.isShiftCloseRecovering) return
        _uiState.update {
            it.copy(shiftCloseNotesInput = text, countFeedback = null)
        }
    }

    fun closeShift(
        countedCashText: String? = null,
        notesText: String? = null,
        commandId: String? = null,
        onComplete: ((Result<com.example.data.mobile.merchantread.ShiftCloseResponse>) -> Unit)? = null
    ) {
        val current = _uiState.value
        val reportRevision = productionRepository?.reportAccess?.value?.revision
        if (!ensureActiveScope() || reportsDenied || !current.canAccessCount()) {
            onComplete?.invoke(Result.failure(SecurityException("Financial report access denied")))
            return
        }
        val effectiveCommandId = when {
            !commandId.isNullOrBlank() -> commandId
            current.draftShiftCloseOperationId.isNotBlank() -> current.draftShiftCloseOperationId
            else -> repository.getDraftOperationId("shift_close")
        }

        val rawCount = (countedCashText ?: current.shiftCloseCountedCashInput).trim()
        val effectiveNotes = cashCountNotes(notesText ?: current.shiftCloseNotesInput)

        val activePayload = repository.getActiveDraftPayload("shift_close")
        val isRecovering = repository.isDraftRecovering("shift_close")
        if (isRecovering && activePayload != null) {
            val origCount = activePayload.properties["counted_cash"]?.asString() ?: ""
            val origNotes = activePayload.properties["notes"]?.asString() ?: ""
            if (rawCount != origCount || effectiveNotes != cashCountNotes(origNotes)) {
                val err = current.language.tr(
                    "لا يمكن تعديل بيانات جرد معلق قيد الإرسال. جاري استعادة القيم الأصلية",
                    "Restoring the original cash count while confirmation is pending."
                )
                _uiState.update {
                    it.copy(
                        shiftCloseCountedCashInput = origCount,
                        shiftCloseNotesInput = origNotes,
                        shiftCloseError = err
                    )
                }
                onComplete?.invoke(Result.failure(IllegalStateException(err)))
                return
            }
        }

        if (rawCount.isEmpty()) {
            val err = current.language.tr("يرجى إدخال المبلغ الفعلي بالدرج", "Please enter counted cash in drawer")
            _uiState.update { it.copy(shiftCloseError = err) }
            onComplete?.invoke(Result.failure(IllegalArgumentException(err)))
            return
        }

        // A read-only stored decimal may exceed today's editor limits. Never parse arbitrary edits as legacy.
        val parsed = if (isRecovering && activePayload != null && activePayload["reviewed_shift"] == null) {
            rawCount.takeIf { it.matches(Regex("""(?:0|[1-9][0-9]*)(?:\.[0-9]+)?""")) }?.toBigDecimalOrNull()
        } else WesternFormatters.enteredDecimal(rawCount)
        if (parsed == null) {
            val err = current.language.tr("المبلغ المدخل غير صالح", "Invalid cash amount")
            _uiState.update { it.copy(shiftCloseError = err) }
            onComplete?.invoke(Result.failure(IllegalArgumentException(err)))
            return
        }

        if (parsed.signum() < 0) {
            val err = current.language.tr("لا يمكن أن يكون المبلغ سالباً", "Counted cash cannot be negative")
            _uiState.update { it.copy(shiftCloseError = err) }
            onComplete?.invoke(Result.failure(IllegalArgumentException(err)))
            return
        }

        val minorUnits = activePayload?.get("currency_minor_units")?.asInt()
            ?: current.shiftCloseReview?.currencyMinorUnits ?: current.businessInfo.defaultCurrencyMinorUnits
        if (parsed.scale() > minorUnits) {
            val err = current.language.tr(
                "دقة المبلغ تتجاوز الحد المسموح ($minorUnits خانات)",
                "Counted cash precision exceeds $minorUnits decimal places"
            )
            _uiState.update { it.copy(shiftCloseError = err) }
            onComplete?.invoke(Result.failure(IllegalArgumentException(err)))
            return
        }

        if (current.isShiftCloseSubmitting) {
            return
        }

        _uiState.update {
            it.copy(
                isShiftCloseSubmitting = true,
                countFeedback = null,
                shiftCloseError = null,
                draftShiftCloseOperationId = effectiveCommandId,
                shiftCloseCountedCashInput = rawCount,
                shiftCloseNotesInput = effectiveNotes ?: ""
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val submittedReview = current.shiftCloseReview.takeUnless { isRecovering || current.isShiftCloseRecovering }
            val result = repository.closeShift(
                countedCash = parsed,
                notes = effectiveNotes,
                commandId = effectiveCommandId,
                reviewedShift = submittedReview
            )
            // A denial can arrive during the POST or its follow-up summary read.
            if (!ensureActiveScope() || _uiState.value.currentSession != current.currentSession) return@launch
            if (reportRevision != productionRepository?.reportAccess?.value?.revision) {
                val recovering = repository.isDraftRecovering("shift_close")
                _uiState.update { it.copy(isShiftCloseSubmitting = false, isShiftCloseRecovering = recovering) }
                onComplete?.invoke(Result.failure(SecurityException("Financial report access changed")))
                return@launch
            }
            fun TraderUiState.stillAuthorized() = isShiftCloseSubmitting && canAccessCount() &&
                currentSession == current.currentSession && repository.isScopeActive() && !reportsDenied &&
                reportRevision == productionRepository?.reportAccess?.value?.revision
            val error = result.exceptionOrNull()
            val absent = error is ProductionTraderRepository.CountNotRecorded
            val stale = error is ProductionTraderRepository.ShiftReviewChanged
            if (result.isSuccess || absent || stale) {
                val nextDraftId = repository.getDraftOperationId("shift_close")
                val visible = repository.shiftCloseSuccessFlow.value
                val outcome = when {
                    absent -> Outcome.ABSENT
                    stale -> Outcome.STALE
                    isRecovering -> Outcome.VERIFIED
                    else -> Outcome.SAVED
                }
                // A fresh submission has no saved draft yet. The follow-up summary may already be for another drawer.
                val freshReview = submittedReview?.takeIf { !stale && activePayload == null }
                val original = if (freshReview != null) SavedCount.reviewed(freshReview) else SavedCount.from(activePayload)
                val feedback = CountFeedback(outcome, original, result.getOrNull()?.shiftDate)
                _uiState.update {
                    if (!it.stillAuthorized()) return@update it.copy(isShiftCloseSubmitting = false)
                    it.copy(
                        countFeedback = if (it.currentScreen == current.currentScreen) feedback else null,
                        isShiftCloseSubmitting = false,
                        isShiftCloseDialogOpen = false,
                        isShiftCloseRecovering = false,
                        activeShiftCloseDraft = null,
                        shiftCloseReview = null,
                        draftShiftCloseOperationId = nextDraftId,
                        // Publish the latest comparison with the result even if the summary collector is still queued.
                        liveShiftSummary = if (freshReview == null) it.liveShiftSummary else repository.shiftSummaryFlow.value
                            ?.let(com.example.data.mobile.merchantread.MerchantReadAdapter::toLiveShiftSummary),
                        shiftCloseSuccessSnapshot = visible,
                        shiftClosedTimestamp = visible?.takeIf { it.isShiftClosed }?.effectiveTimestamp,
                        shiftObservedTimestamp = visible?.effectiveTimestamp,
                        shiftCloseCountedCashInput = "",
                        shiftCloseNotesInput = "",
                        shiftCloseError = null
                    )
                }
            } else {
                val pending = repository.isDraftRecovering("shift_close")
                val draft = repository.getActiveDraftPayload("shift_close")
                val feedback = CountFeedback(if (pending) Outcome.PENDING else Outcome.FAILED)
                _uiState.update {
                    if (!it.stillAuthorized()) return@update it.copy(isShiftCloseSubmitting = false)
                    it.copy(
                        countFeedback = if (it.currentScreen == current.currentScreen) feedback else null,
                        isShiftCloseSubmitting = false,
                        isShiftCloseRecovering = pending,
                        activeShiftCloseDraft = draft,
                        shiftCloseCountedCashInput = draft?.get("counted_cash")?.asString() ?: it.shiftCloseCountedCashInput,
                        shiftCloseNotesInput = if (pending) draft?.get("notes")?.asString().orEmpty() else it.shiftCloseNotesInput,
                        shiftCloseError = null
                    )
                }
            }
            onComplete?.invoke(result)
        }
    }

    fun startNewShiftWorkflow() {
        if (_uiState.value.isShiftCloseSubmitting || _uiState.value.isShiftCloseRecovering ||
            repository.getActiveDraftPayload("shift_close") != null) {
            return
        }
        val nextDraftId = repository.rotateDraftOperationId("shift_close")
        _uiState.update {
            it.copy(
                draftShiftCloseOperationId = nextDraftId,
                isShiftCloseRecovering = false,
                activeShiftCloseDraft = null,
                shiftCloseCountedCashInput = "",
                shiftCloseNotesInput = "",
                countFeedback = null,
                shiftCloseSuccessSnapshot = null,
                shiftClosedTimestamp = null,
                isShiftClosedPreview = false,
                shiftCloseError = null
            )
        }
    }

    private fun showBanner(ar: String, en: String, isError: Boolean = false) {
        _uiState.update {
            it.copy(
                lastScannedBannerAr = ar,
                lastScannedBannerEn = en,
                isBannerError = isError
            )
        }
        bannerJob?.cancel()
        bannerJob = viewModelScope.launch {
            delay(4000)
            _uiState.update {
                it.copy(lastScannedBannerAr = null, lastScannedBannerEn = null, isBannerError = false)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        repository.close()
    }
}

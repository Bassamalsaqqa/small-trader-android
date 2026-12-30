package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.example.ui.navigation.*
import com.example.ui.shell.QuickActionSheet
import com.example.ui.shell.QuickPartyPickerDialog
import com.example.ui.screens.PeopleHubScreen
import com.example.ui.screens.PurchasesScreen
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.TraderScreen
import com.example.model.AppLanguage
import com.example.ui.components.BluetoothPrinterModalSheet
import com.example.ui.components.CustomQuickItemDialog
import com.example.ui.components.SimulatedBarcodeScannerSheet
import com.example.ui.components.SmallTraderBottomBar
import com.example.ui.components.SmallTraderTopBar
import com.example.ui.screens.AddCustomerDialog
import com.example.ui.screens.AddExpenseDialog
import com.example.ui.screens.BusinessSettingsScreen
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.CustomerDetailScreen
import com.example.ui.screens.CustomerPaymentCollectionDialog
import com.example.ui.screens.CustomersScreen
import com.example.ui.screens.ExpensesScreen
import com.example.ui.screens.FinancialReportsScreen
import com.example.ui.screens.ShiftCloseDialog
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.screens.InvoicesHistoryScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.ProductDetailScreen
import com.example.ui.screens.ProductsCatalogScreen
import com.example.ui.screens.ReceiptScreen
import com.example.ui.screens.ReceivePurchaseBillDialog
import com.example.ui.screens.SupplierDetailScreen
import com.example.ui.screens.SuppliersScreen
import com.example.ui.screens.UserProfileScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val launchTarget = com.example.ui.navigation.AppLaunchTargetResolver.resolve(
                isDebug = BuildConfig.DEBUG,
                staffReadWorkspace = BuildConfig.STAFF_READ_WORKSPACE,
                configuredOrigin = BuildConfig.STAFF_WORKSPACE_ORIGIN,
                demoModeOptIn = false,
                allowHttpLoopback = BuildConfig.DEBUG && BuildConfig.STAFF_ALLOW_HTTP_LOOPBACK,
                fullShell = true
            )
            when (launchTarget) {
                com.example.ui.navigation.AppLaunchTarget.FULL_SHELL -> {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val authDenialListener = androidx.compose.runtime.remember(context) {
                        com.example.data.mobile.integration.OutboxAuthDenialBridge.create(context.applicationContext)
                    }
                    com.example.ui.AuthenticatedTraderApp(
                        configuredOrigin = BuildConfig.STAFF_WORKSPACE_ORIGIN,
                        allowHttpLoopback = BuildConfig.DEBUG && BuildConfig.STAFF_ALLOW_HTTP_LOOPBACK,
                        authDenialListener = authDenialListener
                    )
                }
                com.example.ui.navigation.AppLaunchTarget.STAFF_WORKSPACE -> {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val authDenialListener = androidx.compose.runtime.remember(context) {
                        com.example.data.mobile.integration.OutboxAuthDenialBridge.create(context.applicationContext)
                    }
                    com.example.ui.staff.StaffWorkspaceApp(
                        configuredOrigin = BuildConfig.STAFF_WORKSPACE_ORIGIN,
                        allowHttpLoopback = BuildConfig.DEBUG && BuildConfig.STAFF_ALLOW_HTTP_LOOPBACK,
                        authDenialListener = authDenialListener
                    )
                }
                com.example.ui.navigation.AppLaunchTarget.DEMO_TRADER -> {
                    SmallTraderApp()
                }
                com.example.ui.navigation.AppLaunchTarget.UNCONFIGURED -> {
                    UnconfiguredLaunch()
                }
            }
        }
    }
}

@Composable
internal fun UnconfiguredLaunch() {
    // Before a workspace exists, use only the local configuration and the usual Arabic default.
    val locale = LocalConfiguration.current.locales[0]
    val lang = if (locale?.language == AppLanguage.EN.code) AppLanguage.EN else AppLanguage.AR
    SmallTraderTheme(isRtl = lang.isRtl) {
        com.example.ui.staff.StaffUnconfiguredScreen(lang)
    }
}

@Composable
fun SmallTraderApp(
    traderViewModel: TraderViewModel = viewModel(),
    onSignOut: (() -> Unit)? = null
) {
    androidx.compose.runtime.CompositionLocalProvider(
        com.example.ui.screens.LocalBillReader provides traderViewModel.billReader,
        com.example.ui.screens.LocalReceiptSession provides traderViewModel.receiptSession
    ) {
        TraderContent(traderViewModel, onSignOut)
    }
}

@Composable
private fun TraderContent(traderViewModel: TraderViewModel, onSignOut: (() -> Unit)?) {
    val state by traderViewModel.uiState.collectAsStateWithLifecycle()

    val historyControls = androidx.compose.runtime.remember(traderViewModel, state.currentSession) {
        com.example.ui.screens.InvoiceHistoryControls()
    }
    val screenStates = rememberSaveableStateHolder()
    val customerStates = key(state.customerCreateFormId) { rememberSaveableStateHolder() }
    val purchaseStates = key(state.purchaseFormId) { rememberSaveableStateHolder() }
    val saleScreenStates = key(state.saleSessionId) { rememberSaveableStateHolder() }
    val canNavigateBack = state.isQuickActionOpen || state.pendingAction != null || state.currentScreen != TraderScreen.HOME ||
        state.isScannerSheetOpen ||
        state.isPrinterSheetOpen ||
        state.isCustomItemDialogOpen ||
        state.isPaymentCollectionDialogOpen ||
        state.isAddCustomerDialogOpen ||
        state.isAddExpenseDialogOpen ||
        state.isReceivePurchaseDialogOpen ||
        state.isShiftCloseDialogOpen

    BackHandler(enabled = canNavigateBack) {
        traderViewModel.navigateBack()
    }

    SmallTraderTheme(
        darkTheme = state.isDarkTheme,
        isRtl = state.language.isRtl,
        navyHeader = true,
        navyDock = state.isRootDestination
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                SmallTraderTopBar(
                    state = state,
                    onNavigateBack = {
                        if (state.currentScreen == TraderScreen.SUPPLIER_DETAIL) traderViewModel.resetSupplierSettlementTargets()
                        traderViewModel.navigateBack()
                    },
                    onNavigateTo = { target -> traderViewModel.navigateTo(target) },
                    onToggleLanguage = traderViewModel::toggleLanguage
                )
            },
            bottomBar = {
                if (state.isRootDestination) {
                    SmallTraderBottomBar(
                        state = state,
                        onSelectScreen = { target -> traderViewModel.navigateTo(target) },
                        onOpenQuickActions = { traderViewModel.setQuickActionOpen(true) }
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .imePadding()
            ) {
                Crossfade(
                    targetState = state.currentScreen,
                    animationSpec = tween(durationMillis = 180),
                    label = "screen_transition"
                ) { screen ->
                    key(screen, if (screen in com.example.viewmodel.TraderUiState.CHECKOUT_FLOW_DESTINATIONS) state.saleSessionId else 0L) {
                    (if (screen in com.example.viewmodel.TraderUiState.CHECKOUT_FLOW_DESTINATIONS) saleScreenStates else screenStates).SaveableStateProvider(screen.name) {
                    if (TraderNavigationPolicy.allows(state.currentSession, screen)) when (screen) {
                        TraderScreen.PEOPLE -> PeopleHubScreen(state,
                            customers = {
                                androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.CUSTOMERS) }
                                CustomersScreen(state, traderViewModel::selectCustomerForDetail,
                                { traderViewModel.openAddCustomerDialog(true) },
                                { customer -> traderViewModel.assignCustomerToSale(customer); traderViewModel.navigateTo(TraderScreen.NEW_SALE) },
                                if (MerchantAction.COLLECT.allowed(state.currentSession)) { cust -> traderViewModel.openPaymentCollectionForCustomer(cust) } else null,
                                traderViewModel::dismissCustomerFeedback,
                                onRetryRefresh = { traderViewModel.loadScreen(TraderScreen.CUSTOMERS, retry = true) },
                                onVerifyPayment = { traderViewModel.verifyPendingPayment(false, state.draftCustomerPaymentOperationId) },
                                onLoadMoreCustomers = traderViewModel::loadMoreCustomers,
                                onSearchCustomers = traderViewModel::searchCustomers) },
                            suppliers = {
                                androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.SUPPLIERS) }
                                SuppliersScreen(
                                    state = state,
                                    onSupplierClick = traderViewModel::selectSupplierForDetail,
                                    onOpenReceivePurchaseDialog = { traderViewModel.openReceivePurchaseDialog(true) },
                                    onDismissFeedback = traderViewModel::dismissSupplierFeedback,
                                    onSaveSupplier = traderViewModel::saveSupplier,
                                    onSaveSupplierWithResult = { sid, name, comp, phone, onComplete ->
                                        traderViewModel.saveSupplier(sid, name, comp, phone, onComplete)
                                    },
                                    onVerifyPayment = { traderViewModel.verifyPendingPayment(true, state.draftSupplierPaymentOperationId) },
                                    onSearchSuppliers = traderViewModel::searchSuppliers,
                                    onPrepareSupplierCreateDraft = traderViewModel::prepareSupplierCreateDraft,
                                    onRetryRefresh = { traderViewModel.loadScreen(TraderScreen.SUPPLIERS, retry = true) }
                                ) })
                        TraderScreen.PURCHASES -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(screen) }
                            PurchasesScreen(
                                state = state,
                                onRetryPurchaseHistory = traderViewModel::retryPurchaseHistory,
                                onNewPurchase = { traderViewModel.openReceivePurchaseDialog(true) },
                                onSupplier = traderViewModel::selectSupplierForDetail,
                                onConfirmPhysicalGoodsReceipt = { billId, productId, qty, note ->
                                    traderViewModel.confirmPhysicalGoodsReceipt(billId, productId, qty, note)
                                },
                                onConfirmPhysicalGoodsReceiptResult = { billId, productId, qty, note, operationId, lineId ->
                                    traderViewModel.confirmPhysicalGoodsReceiptResult(billId, productId, qty, note, operationId, lineId)
                                },
                                onConfirmPhysicalGoodsReceiptWithResult = { billId, productId, qty, note, operationId, lineId, onComplete ->
                                    traderViewModel.confirmPhysicalGoodsReceiptResult(billId, productId, qty, note, operationId, lineId, onComplete = onComplete)
                                }
                            )
                        }
                        TraderScreen.HOME -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.HOME) }
                            HomeScreen(
                                state = state,
                                onStartNewSale = { traderViewModel.navigateTo(TraderScreen.NEW_SALE) },
                                onOpenScanner = {
                                    traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                    traderViewModel.setScannerSheetOpen(true)
                                },
                                onOpenCustomItem = {
                                    if (state.currentSession.isDemoSession) traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                    traderViewModel.openCustomItemDialog(true)
                                },
                                onReviewBasket = { traderViewModel.navigateTo(TraderScreen.NEW_SALE) },
                                onOpenInvoice = { invoice -> traderViewModel.openInvoiceReceipt(invoice) },
                                onViewAllInvoices = { traderViewModel.navigateTo(TraderScreen.INVOICES_HISTORY) },
                                onNavigateToCatalog = {
                                    if (state.currentSession.isDemoSession) traderViewModel.openLowStockInventory()
                                    else traderViewModel.navigateTo(TraderScreen.PRODUCTS_CATALOG)
                                },
                                onNavigateToCustomers = { traderViewModel.navigateTo(TraderScreen.CUSTOMERS) },
                                onNavigateToSuppliers = { traderViewModel.navigateTo(TraderScreen.SUPPLIERS) },
                                onNavigateToExpenses = { traderViewModel.navigateTo(TraderScreen.EXPENSES) },
                                onNavigateToReports = { traderViewModel.navigateTo(TraderScreen.FINANCIAL_REPORTS) },
                                onNavigateToSettings = { traderViewModel.navigateTo(TraderScreen.BUSINESS_SETTINGS) },
                                onOpenPurchase = { traderViewModel.openMerchantAction(MerchantAction.PURCHASE) },
                                onRetryRefresh = { traderViewModel.loadScreen(TraderScreen.HOME, retry = true) }
                            )
                        }

                        TraderScreen.NEW_SALE -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) {
                                traderViewModel.loadScreen(TraderScreen.PRODUCTS_CATALOG)
                            }
                            NewSaleScreen(
                                state = state,
                                showTitle = false,
                                onRetryCatalog = { traderViewModel.loadScreen(TraderScreen.PRODUCTS_CATALOG, retry = true) },
                                onSearchQueryChange = traderViewModel::updateSearchQuery,
                                onSelectCategory = traderViewModel::selectCategory,
                                onAddProduct = { product -> traderViewModel.addProductToBasket(product, 1) },
                                onDecrementProduct = traderViewModel::decrementProductInBasket,
                                onRemoveProduct = traderViewModel::removeProductFromBasket,
                                onClearBasket = traderViewModel::clearBasket,
                                onOpenScanner = { traderViewModel.setScannerSheetOpen(true) },
                                onOpenCustomItem = { traderViewModel.openCustomItemDialog(true) },
                                onProceedToInvoiceReview = {
                                    traderViewModel.navigateTo(TraderScreen.INVOICE_REVIEW)
                                },
                                onOpenSaleOptions = { traderViewModel.navigateTo(TraderScreen.INVOICE_REVIEW) },
                                onIncrementLine = traderViewModel::incrementBasketLine,
                                onDecrementLine = traderViewModel::decrementBasketLine,
                                onRemoveLine = traderViewModel::removeBasketLine
                            )
                        }

                        TraderScreen.INVOICE_REVIEW -> {
                            val reviewed = state
                            InvoiceReviewScreen(
                                state = reviewed,
                                onAddMoreItems = { traderViewModel.navigateTo(TraderScreen.NEW_SALE) },
                                onIncrementProduct = { product -> traderViewModel.addProductToBasket(product, 1) },
                                onDecrementProduct = traderViewModel::decrementProductInBasket,
                                onRemoveProduct = traderViewModel::removeProductFromBasket,
                                onSelectDiscountPreset = traderViewModel::selectDiscountPreset,
                                onUpdateCustomDiscount = traderViewModel::updateCustomDiscountText,
                                onUpdateCustomerNote = traderViewModel::updateCustomerNote,
                                onAssignCustomer = traderViewModel::assignCustomerToSale,
                                onProceedToCashPayment = {
                                    traderViewModel.navigateTo(TraderScreen.CASH_PAYMENT)
                                },
                                onSaveDraft = { traderViewModel.saveCurrentBasketAsDraft() },
                                onResumeDraft = { draftId ->
                                    traderViewModel.resumeSaleDraft(draftId, allowInsufficientStock = true) { success ->
                                        if (success && traderViewModel.uiState.value.currentScreen != TraderScreen.INVOICE_REVIEW) {
                                            traderViewModel.navigateTo(TraderScreen.INVOICE_REVIEW)
                                        }
                                    }
                                },
                                onCancelDraftRecovery = traderViewModel::clearBasket,
                                onUpdateLineQuantity = { lineId, qty ->
                                    traderViewModel.updateBasketLineQuantity(lineId, qty)
                                },
                                onDeleteDraft = traderViewModel::deleteSaleDraft,
                                onFormatQuotation = { traderViewModel.formatQuotationShareText(reviewed) },
                                verifyQuotationExport = traderViewModel::verifyQuotationExport,
                                onLoadMoreCustomers = traderViewModel::loadMoreCustomers,
                                onSearchCustomers = traderViewModel::searchCustomers,
                                onSelectLineTax = traderViewModel::selectSaleLineTax,
                                onIncrementLine = traderViewModel::incrementBasketLine,
                                onDecrementLine = traderViewModel::decrementBasketLine,
                                onRemoveLine = traderViewModel::removeBasketLine,
                                onSelectBasketLineTax = traderViewModel::selectBasketLineTax
                            )
                        }

                        TraderScreen.CASH_PAYMENT -> {
                            val onlinePartial = !state.currentSession.isDemoSession && !state.isNetworkOffline
                            CashPaymentScreen(
                                state = state,
                                onSetExactAmount = traderViewModel::setCashExactAmount,
                                onSelectDenomination = traderViewModel::setCashQuickDenomination,
                                onAddCashIncrement = traderViewModel::addCashIncrement,
                                onKeypadPress = traderViewModel::onCashKeypadPress,
                                onUpdateCashText = traderViewModel::updateCashInputText,
                                onAssignCustomer = traderViewModel::assignCustomerToSale,
                                onDismissCheckoutError = traderViewModel::dismissCheckoutError,
                                onEditInvoice = { traderViewModel.navigateTo(TraderScreen.INVOICE_REVIEW) },
                                onCompleteSale = { traderViewModel.completeCashSale(asCreditDebt = false) },
                                onCompletePartialSale = if (onlinePartial) traderViewModel::completePartialSale else null,
                                onCompleteCreditSale = { traderViewModel.completeCashSale(asCreditDebt = true) },
                                onLoadMoreCustomers = traderViewModel::loadMoreCustomers,
                                onSearchCustomers = traderViewModel::searchCustomers,
                                onCheckHeldStatus = traderViewModel::checkHeldSaleStatus,
                                onRetryHeldSale = traderViewModel::retryHeldSale,
                                onAcknowledgeRejectedSale = traderViewModel::acknowledgeRejectedSale
                            )
                        }

                        TraderScreen.RECEIPT -> {
                            val reviewed = state
                            ReceiptScreen(
                                state = reviewed,
                                onRetryReceiptDetail = { traderViewModel.retryReceiptDetail(reviewed) },
                                canExportReceipt = { traderViewModel.canExportDocument(reviewed, TraderScreen.RECEIPT) },
                                verifyReceiptExport = { traderViewModel.verifyReceiptExport(reviewed) },
                                onPrintReceipt = traderViewModel::simulateThermalPrint,
                                onOpenPrinterSettings = { traderViewModel.setPrinterSheetOpen(true) },
                                onStartNewSale = {
                                    if (state.basket.isNotEmpty()) {
                                        traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                    } else {
                                        traderViewModel.startFreshSale()
                                    }
                                },
                                onBackToHome = {
                                    if (!state.isNewlyCompletedSale && state.screenHistory.isNotEmpty()) {
                                        traderViewModel.navigateBack()
                                    } else {
                                        traderViewModel.navigateTo(TraderScreen.HOME)
                                    }
                                },
                                onOpenCustomerAccount = { cust ->
                                    traderViewModel.selectCustomerForDetail(cust)
                                }
                            )
                        }

                        TraderScreen.INVOICES_HISTORY -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel, state.currentSession) {
                                traderViewModel.loadScreen(screen)
                            }
                            InvoicesHistoryScreen(
                                state = state,
                                onOpenInvoice = traderViewModel::openInvoiceReceipt,
                                onStartNewSale = {
                                    if (state.basket.isNotEmpty()) {
                                        traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                    } else {
                                        traderViewModel.startFreshSale()
                                    }
                                },
                                onLoadMore = { traderViewModel.loadMoreInvoices() },
                                onRetry = { traderViewModel.loadScreen(screen, retry = true) },
                                controls = historyControls
                            )
                        }

                        TraderScreen.PRODUCTS_CATALOG -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.PRODUCTS_CATALOG) }
                            ProductsCatalogScreen(
                                state = state,
                                onSearchChange = traderViewModel::updateSearchQuery,
                                onCategorySelect = traderViewModel::selectCategory,
                                onProductClick = traderViewModel::selectProductForDetail,
                                onAddProductToSale = { prod ->
                                    traderViewModel.addProductToBasket(prod, 1)
                                    traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                },
                                onQuickRestock = { prod -> traderViewModel.restockProduct(prod.id, 10) },
                                launchCreate = state.pendingAction == MerchantAction.PRODUCT,
                                onCreateLive = { traderViewModel.openCustomItemDialog(true) },
                                onLaunchConsumed = traderViewModel::consumeAction,
                                onOpenPurchases = { traderViewModel.navigateTo(TraderScreen.PURCHASES) },
                                launchLowStock = state.inventoryLowStockRequested,
                                onLowStockConsumed = traderViewModel::consumeLowStockRequest,
                                onRetryRefresh = { traderViewModel.loadScreen(TraderScreen.PRODUCTS_CATALOG, retry = true) },
                                onSaveProduct = { pid, nameAr, cat, unitAr, barcode, price, cost, minThreshold, initialStock, warehouse, lot, expiry, isWeighted ->
                                    traderViewModel.saveProduct(
                                        productId = pid,
                                        nameAr = nameAr,
                                        category = cat,
                                        unitAr = unitAr,
                                        barcode = barcode,
                                        priceIls = price,
                                        costIls = cost,
                                        minStockThreshold = minThreshold,
                                        initialStock = initialStock,
                                        warehouseAr = warehouse,
                                        lotBatchCode = lot,
                                        expiryDate = expiry,
                                        isWeightedDisplayOnly = isWeighted
                                    )
                                }
                            )
                        }

                        TraderScreen.PRODUCT_DETAIL -> {
                            ProductDetailScreen(
                                loadEdit = traderViewModel::loadProductEdit,
                                saveEdit = traderViewModel::saveProductEdit,
                                reviewEdit = traderViewModel::reviewProductEdit,
                                retryEdit = traderViewModel::retryProductEdit,
                                state = state,
                                onBack = { traderViewModel.navigateBack() },
                                onUpdatePrice = traderViewModel::updateProductPrice,
                                onAdjustStock = { productId, delta, reason ->
                                    traderViewModel.adjustProductStock(productId, delta, reason)
                                },
                                onAdjustStockWithResult = { productId, delta, reason, onComplete ->
                                    traderViewModel.adjustProductStock(productId, delta, reason, onComplete = onComplete)
                                },
                                onAddToBasket = { prod ->
                                    traderViewModel.addProductToBasket(prod, 1)
                                    traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                },
                                onDismissFeedback = traderViewModel::dismissInventoryFeedback,
                                onSaveProduct = { pid, nameAr, cat, unitAr, barcode, price, cost, minThreshold, initialStock, warehouse, lot, expiry, isWeighted ->
                                    traderViewModel.saveProduct(
                                        productId = pid,
                                        nameAr = nameAr,
                                        category = cat,
                                        unitAr = unitAr,
                                        barcode = barcode,
                                        priceIls = price,
                                        costIls = cost,
                                        minStockThreshold = minThreshold,
                                        initialStock = initialStock,
                                        warehouseAr = warehouse,
                                        lotBatchCode = lot,
                                        expiryDate = expiry,
                                        isWeightedDisplayOnly = isWeighted
                                    )
                                },
                                onRetryHistory = { pid -> traderViewModel.loadProductStockHistory(pid) }
                            )
                        }

                        TraderScreen.CUSTOMERS -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.CUSTOMERS) }
                            CustomersScreen(
                                state = state,
                                onCustomerClick = traderViewModel::selectCustomerForDetail,
                                onOpenAddCustomerDialog = { traderViewModel.openAddCustomerDialog(true) },
                                onStartSaleForCustomer = { cust ->
                                    traderViewModel.assignCustomerToSale(cust)
                                    traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                },
                                onQuickCollectPayment = if (MerchantAction.COLLECT.allowed(state.currentSession)) {
                                    { cust -> traderViewModel.openPaymentCollectionForCustomer(cust) }
                                } else null,
                                onDismissFeedback = traderViewModel::dismissCustomerFeedback,
                                onRetryRefresh = { traderViewModel.loadScreen(TraderScreen.CUSTOMERS, retry = true) },
                                onVerifyPayment = { traderViewModel.verifyPendingPayment(false, state.draftCustomerPaymentOperationId) },
                                onLoadMoreCustomers = traderViewModel::loadMoreCustomers,
                                onSearchCustomers = traderViewModel::searchCustomers
                            )
                        }

                        TraderScreen.CUSTOMER_DETAIL -> {
                            val reviewed = state
                            CustomerDetailScreen(
                                state = reviewed,
                                onBack = null, // The app bar owns Back.
                                onOpenPaymentDialog = { traderViewModel.openPaymentCollectionDialog(true) },
                                onStartSaleForCustomer = { cust ->
                                    traderViewModel.assignCustomerToSale(cust)
                                    traderViewModel.navigateTo(TraderScreen.NEW_SALE)
                                },
                                onOpenInvoice = { inv -> traderViewModel.openInvoiceReceipt(inv) },
                                onDismissFeedback = traderViewModel::dismissCustomerFeedback,
                                onUpdateCustomer = { cid, name, phone, addr, limit ->
                                    traderViewModel.updateCustomer(cid, name, phone, addr, limit)
                                },
                                onUpdateCustomerWithResult = { cid, name, phone, addr, limit, onComplete ->
                                    traderViewModel.updateCustomer(cid, name, phone, addr, limit, onComplete)
                                },
                                onUpdateCustomerWithDetails = { cid, name, phone, addr, upPhone, upAddr, upLimit, limitExact, onComplete ->
                                    traderViewModel.updateCustomer(cid, name, phone, addr, upPhone, upAddr, upLimit, limitExact, onComplete)
                                },
                                canExportStatement = { traderViewModel.canExportDocument(reviewed, TraderScreen.CUSTOMER_DETAIL) },
                                verifyStatementExport = { traderViewModel.verifyStatementExport(reviewed) },
                                onFormatStatementText = { cid ->
                                    reviewed.selectedCustomerForDetail?.takeIf { it.id == cid }?.let {
                                        traderViewModel.formatCustomerStatementText(it)
                                    } ?: ""
                                },
                                onRetryStatement = { cid -> traderViewModel.loadCustomerStatement(cid) }
                            )
                        }

                        TraderScreen.SUPPLIERS -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.SUPPLIERS) }
                            SuppliersScreen(
                                state = state,
                                onSupplierClick = traderViewModel::selectSupplierForDetail,
                                onOpenReceivePurchaseDialog = { traderViewModel.openReceivePurchaseDialog(true) },
                                onDismissFeedback = traderViewModel::dismissSupplierFeedback,
                                onSaveSupplier = traderViewModel::saveSupplier,
                                onSaveSupplierWithResult = { sid, name, comp, phone, onComplete ->
                                    traderViewModel.saveSupplier(sid, name, comp, phone, onComplete)
                                },
                                onVerifyPayment = { traderViewModel.verifyPendingPayment(true, state.draftSupplierPaymentOperationId) },
                                onSearchSuppliers = traderViewModel::searchSuppliers,
                                onPrepareSupplierCreateDraft = traderViewModel::prepareSupplierCreateDraft,
                                launchCreate = state.pendingAction == MerchantAction.SUPPLIER,
                                onLaunchConsumed = traderViewModel::consumeAction,
                                onRetryRefresh = { traderViewModel.loadScreen(TraderScreen.SUPPLIERS, retry = true) }
                            )
                        }

                        TraderScreen.SUPPLIER_DETAIL -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(screen) }
                            SupplierDetailScreen(
                                state = state,
                                onRetryPurchaseHistory = traderViewModel::retryPurchaseHistory,
                                onBack = null, // The app bar owns Back.
                                onPaySupplierExactWithResult = { sup, amount, note, paymentId, allocations, onComplete ->
                                    traderViewModel.paySupplierAmountExactResult(
                                        supplierId = sup.id,
                                        amount = amount,
                                        note = note,
                                        paymentId = paymentId,
                                        allocations = allocations,
                                        onComplete = onComplete
                                    )
                                },
                                onLoadSupplierTargets = { supplierId, reset ->
                                    traderViewModel.loadSupplierSettlementTargets(supplierId, resetPagination = reset)
                                },
                                onLoadMoreSupplierTargets = { supplierId ->
                                    traderViewModel.loadSupplierSettlementTargets(supplierId, resetPagination = false)
                                },
                                onPrepareSupplierPaymentDraft = traderViewModel::prepareSupplierPaymentDraft,
                                onOpenReceivePurchaseDialog = { traderViewModel.openReceivePurchaseDialog(true) },
                                onDismissFeedback = traderViewModel::dismissSupplierFeedback,
                                onSaveSupplier = traderViewModel::saveSupplier,
                                onSaveSupplierWithResult = { sid, name, comp, phone, onComplete ->
                                    traderViewModel.saveSupplier(sid, name, comp, phone, onComplete)
                                },
                                onConfirmGoodsReceipt = traderViewModel::confirmPhysicalGoodsReceipt,
                                onConfirmGoodsReceiptResult = { billId, productId, qty, note, opId, lineId -> traderViewModel.confirmPhysicalGoodsReceiptResult(billId, productId, qty, note, opId, lineId) },
                                onConfirmGoodsReceiptWithResult = { billId, productId, qty, note, opId, lineId, onComplete ->
                                    traderViewModel.confirmPhysicalGoodsReceiptResult(billId, productId, qty, note, opId, lineId, onComplete = onComplete)
                                },
                                launchPayment = state.pendingAction == MerchantAction.PAY,
                                onLaunchConsumed = traderViewModel::consumeAction
                            )
                        }

                        TraderScreen.EXPENSES -> {
                            androidx.compose.runtime.LaunchedEffect(traderViewModel) { traderViewModel.loadScreen(TraderScreen.EXPENSES) }
                            ExpensesScreen(
                                state = state,
                                onOpenAddExpenseDialog = { traderViewModel.openAddExpenseDialog(true) },
                                onRetry = { traderViewModel.loadScreen(TraderScreen.EXPENSES, retry = true) },
                                onDismissFeedback = traderViewModel::dismissExpenseFeedback
                            )
                        }

                        TraderScreen.FINANCIAL_REPORTS -> {
                            LaunchedEffect(traderViewModel, state.currentSession) {
                                traderViewModel.loadScreen(TraderScreen.FINANCIAL_REPORTS)
                            }
                            FinancialReportsScreen(
                                onRetry = { traderViewModel.loadScreen(TraderScreen.FINANCIAL_REPORTS, retry = true) },
                                state = state,
                                onUpdateOpeningCash = traderViewModel::updateStartingDrawerCash,
                                onUpdateCountedCashText = traderViewModel::updateCountedPhysicalCashText,
                                onToggleShiftClose = traderViewModel::toggleShiftClosePreview,
                                onOpenShiftCloseDialog = traderViewModel::openShiftCloseDialog
                            )
                        }

                        TraderScreen.USER_PROFILE -> {
                            UserProfileScreen(
                                state = state,
                                onSwitchUser = traderViewModel::switchUserSession,
                                onSignOut = onSignOut,
                                onOpenSettings = { traderViewModel.navigateTo(TraderScreen.BUSINESS_SETTINGS) }
                            )
                        }

                        TraderScreen.BUSINESS_SETTINGS -> {
                            BusinessSettingsScreen(
                                state = state,
                                onToggleLanguage = traderViewModel::toggleLanguage,
                                onToggleTheme = traderViewModel::toggleTheme,
                                onOpenPrinterSheet = { traderViewModel.setPrinterSheetOpen(true) }
                            )
                        }
                    }
                }

                }
                }
                if (state.isQuickActionOpen) QuickActionSheet(state,
                    { traderViewModel.setQuickActionOpen(false) }, traderViewModel::openMerchantAction)
                val showQuickCollectPicker = state.pendingAction == MerchantAction.COLLECT &&
                    MerchantAction.COLLECT.canOpen(state.currentSession)
                val showQuickPayPicker = state.pendingAction == MerchantAction.PAY &&
                    state.currentScreen != TraderScreen.SUPPLIER_DETAIL &&
                    MerchantAction.PAY.canOpen(state.currentSession)
                if (showQuickCollectPicker || showQuickPayPicker) {
                    val pickerAction = if (showQuickCollectPicker) MerchantAction.COLLECT else MerchantAction.PAY
                    QuickPartyPickerDialog(
                        state = state,
                        action = pickerAction,
                        onDismiss = traderViewModel::consumeAction,
                        onLoadMoreCustomers = traderViewModel::loadMoreCustomers,
                        onSearchCustomers = traderViewModel::searchCustomers,
                        onSearchSuppliers = traderViewModel::searchSuppliers,
                        onSelectCustomer = { customer ->
                            traderViewModel.openPaymentCollectionForCustomer(customer)
                            traderViewModel.consumeAction()
                        },
                        onSelectSupplier = { supplier ->
                            traderViewModel.openSupplierPayment(supplier)
                        },
                        onCreateCustomer = if (!state.customerCreationDenied && MerchantAction.CUSTOMER.canOpen(state.currentSession)) {
                            {
                                traderViewModel.consumeAction()
                                traderViewModel.openMerchantAction(MerchantAction.CUSTOMER)
                            }
                        } else null,
                        onCreateSupplier = if (MerchantAction.SUPPLIER.canOpen(state.currentSession)) {
                            {
                                traderViewModel.consumeAction()
                                traderViewModel.openMerchantAction(MerchantAction.SUPPLIER)
                            }
                        } else null,
                        onRetryDirectory = {
                            val dirScreen = if (pickerAction == MerchantAction.COLLECT) TraderScreen.CUSTOMERS else TraderScreen.SUPPLIERS
                            traderViewModel.loadScreen(dirScreen, retry = true)
                        }
                    )
                }
                // Simulated Barcode Scanner Bottom Sheet
                if (state.isScannerSheetOpen) {
                    SimulatedBarcodeScannerSheet(
                        state = state,
                        onDismiss = { traderViewModel.setScannerSheetOpen(false) },
                        onScanProduct = { product -> traderViewModel.simulateBarcodeScan(product) },
                        onScanRandom = { traderViewModel.simulateRandomBarcodeScan() },
                        onToggleFlashlight = traderViewModel::toggleFlashlight,
                        onManualInputChange = traderViewModel::updateManualBarcodeInput,
                        onSubmitManual = { traderViewModel.submitManualBarcode() }
                    )
                }

                // Simulated Bluetooth Receipt Printer Bottom Sheet
                if (state.currentSession.isDemoSession && state.isPrinterSheetOpen) {
                    BluetoothPrinterModalSheet(
                        state = state,
                        onDismiss = { traderViewModel.setPrinterSheetOpen(false) },
                        onScanPrinters = traderViewModel::scanBluetoothPrinters,
                        onConnectPrinter = traderViewModel::connectBluetoothPrinter,
                        onDisconnectPrinter = traderViewModel::disconnectBluetoothPrinter,
                        onSelectPaperWidth = traderViewModel::selectPaperWidth,
                        onTestPrint = {
                            traderViewModel.setPrinterSheetOpen(false)
                            traderViewModel.simulateThermalPrint()
                        }
                    )
                }

                if (state.isCustomItemDialogOpen && !state.isScopeInvalidated) {
                    if (!state.currentSession.isDemoSession) {
                        com.example.ui.screens.CreateCatalogProductDialog(
                            state.language, state.currentSession, state.businessInfo.defaultCurrency,
                            traderViewModel.catalogUnits, state.isActionBusy,
                            traderViewModel::pendingCatalogCreation, traderViewModel::createCatalogProduct,
                            form = traderViewModel.catalogForm,
                            onEdit = { traderViewModel.updateCatalogEntry(state.currentSession, it) },
                            onDismiss = { traderViewModel.openCustomItemDialog(false) }
                        )
                    } else CustomQuickItemDialog(
                        language = state.language,
                        onDismiss = { traderViewModel.openCustomItemDialog(false) },
                        onConfirm = { name, price ->
                            traderViewModel.addCustomQuickItem(name, price)
                        }
                    )
                }

                // Payment Collection Dialog (Customer Debt / Advance Payment)
                if (state.isPaymentCollectionDialogOpen && state.selectedCustomerForDetail != null && MerchantAction.COLLECT.allowed(state.currentSession)) {
                    val cust = state.selectedCustomerForDetail!!
                    screenStates.SaveableStateProvider("collection_${state.currentSession.id}_${cust.id}") {
                    CustomerPaymentCollectionDialog(
                        demo = state.currentSession.isDemoSession,
                        customer = cust,
                        lang = state.language,
                        onDismiss = {
                            traderViewModel.openPaymentCollectionDialog(false)
                            traderViewModel.resetCustomerSettlementTargets()
                        },
                        onConfirmPaymentExact = { customerId, amount, note, paymentId, allocations ->
                            traderViewModel.confirmCustomerCollection(
                                customerId = customerId,
                                amount = amount,
                                note = note,
                                paymentId = paymentId,
                                allocations = allocations
                            )
                        },
                        onConfirmPaymentExactWithResult = { customerId, amount, note, paymentId, allocations, onComplete ->
                            traderViewModel.confirmCustomerCollectionResult(
                                customerId = customerId,
                                amount = amount,
                                note = note,
                                paymentId = paymentId,
                                allocations = allocations,
                                onComplete = onComplete
                            )
                        },
                        settlementTargets = state.customerSettlementTargets,
                        isLoadingTargets = state.isLoadingCustomerSettlementTargets,
                        targetsError = state.customerSettlementTargetsError,
                        targetsHasMore = state.customerSettlementTargetsHasMore,
                        onLoadMoreTargets = { traderViewModel.loadCustomerSettlementTargets(cust.id) },
                        onRetryTargets = { traderViewModel.loadCustomerSettlementTargets(cust.id, resetPagination = true) },
                        currency = state.businessInfo.defaultCurrency,
                        minorUnits = state.businessInfo.defaultCurrencyMinorUnits,
                        operationId = state.draftCustomerPaymentOperationId.takeIf { it.isNotBlank() },
                        initialDraft = state.activeCustomerPaymentDraft,
                        isRecovering = state.isCustomerPaymentRecovering,
                        isSubmitting = state.isCustomerPaymentSubmitting,
                        inlineError = state.customerPaymentError
                    )
                    }
                }

                // Add Customer Dialog
                if (state.isAddCustomerDialogOpen && !state.isScopeInvalidated &&
                    MerchantAction.CUSTOMER.canOpen(state.currentSession)) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    customerStates.SaveableStateProvider(state.customerCreateFormId) {
                    AddCustomerDialog(
                        lang = state.language,
                        onDismiss = { traderViewModel.openAddCustomerDialog(false) },
                        initialDraft = state.activeCustomerCreateDraft,
                        isRecovering = state.isCustomerCreateRecovering,
                        permissionDenied = state.customerCreationDenied,
                        busy = state.isActionBusy,
                        onConfirm = { name, phone, address ->
                            traderViewModel.createCustomer(name, phone, address)
                        },
                        onConfirmWithResult = { name, phone, address, onComplete ->
                            traderViewModel.createCustomer(name, phone, address) { saved ->
                                val current = traderViewModel.uiState.value
                                val message = when {
                                    saved && !current.currentSession.canReadCustomers() ->
                                        current.language.tr("تم حفظ الزبون", "Customer saved")
                                    !saved && !current.isCustomerCreateRecovering && !current.customerCreationDenied ->
                                        current.language.tr("تعذّر الحفظ. راجع البيانات وحاول مجددًا.", "Couldn’t save. Check the details and try again.")
                                    else -> null
                                }
                                if (message != null) android.widget.Toast.makeText(
                                    context, message, android.widget.Toast.LENGTH_SHORT
                                ).show()
                                onComplete(saved)
                            }
                        }
                    )
                    }
                }

                // Add Expense Dialog
                if (state.isAddExpenseDialogOpen) {
                    screenStates.SaveableStateProvider("form_expense_${state.expenseFormId}") {
                    AddExpenseDialog(
                        state = state,
                        onDismiss = { traderViewModel.openAddExpenseDialog(false) },
                        onRetry = { traderViewModel.openAddExpenseDialog(true) },
                        onConfirmExpense = { title, category, amountIls, categoryId ->
                            traderViewModel.addExpense(title, category, amountIls, categoryId, state.draftExpenseOperationId)
                        }
                    )
                    }
                }

                // Receive Purchase Bill Dialog
                if (state.isReceivePurchaseDialogOpen) {
                    if (state.purchaseRecoveryRequired) {
                        com.example.ui.screens.PurchaseRecoveryDialog(
                            state, traderViewModel::checkPreviousPurchase, traderViewModel::acknowledgePurchase
                        ) { traderViewModel.openReceivePurchaseDialog(false) }
                    } else purchaseStates.SaveableStateProvider(state.purchaseFormId) {
                    ReceivePurchaseBillDialog(
                        state = state,
                        onDismiss = { traderViewModel.openReceivePurchaseDialog(false) },
                        onSearchSuppliers = traderViewModel::searchSuppliers,
                        onSearchProducts = traderViewModel::searchProductsOnServer,
                        onConfirmBill = { supplierId, itemsSummary, totalIls, paidNowIls, expectedProductId, expectedQty ->
                            traderViewModel.recordPurchaseBill(
                                supplierId = supplierId,
                                itemsSummary = itemsSummary,
                                totalIls = totalIls,
                                paidNowIls = paidNowIls,
                                expectedProductId = expectedProductId,
                                expectedQuantity = expectedQty
                            )
                        },
                        onConfirmBillWithResult = { supplierId, itemsSummary, totalIls, paidNowIls, expectedProductId, expectedQty, onComplete ->
                            traderViewModel.recordPurchaseBill(
                                supplierId = supplierId,
                                itemsSummary = itemsSummary,
                                totalIls = totalIls,
                                paidNowIls = paidNowIls,
                                expectedProductId = expectedProductId,
                                expectedQuantity = expectedQty,
                                onComplete = onComplete
                            )
                        },
                        onConfirmStructuredBillWithResult = { supplierId, lines, paidNowIls, note, onComplete ->
                            traderViewModel.recordStructuredPurchaseBill(
                                supplierId = supplierId,
                                lines = lines,
                                paidNowIls = paidNowIls,
                                note = note,
                                onComplete = onComplete
                            )
                        }
                    )
                    }
                }

                // Shift Close Dialog
                if (state.isShiftCloseDialogOpen) {
                    screenStates.SaveableStateProvider("form_shift_close") {
                        ShiftCloseDialog(
                            state = state,
                            onDismiss = { traderViewModel.openShiftCloseDialog(false) },
                            onConfirmClose = { countedText, notes ->
                                traderViewModel.closeShift(countedText, notes)
                            },
                            onUpdateCountedCash = traderViewModel::updateShiftCloseCountedCash,
                            onUpdateNotes = traderViewModel::updateShiftCloseNotes
                        )
                    }
                }
            }
        }
    }
}

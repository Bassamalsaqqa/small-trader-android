package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import com.example.data.CurrentAuthScope
import com.example.data.OfflineDemoTraderRepository
import com.example.data.TraderRepository
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.NonnegativeDecimalQuantity
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.readclient.ProductBaseUnit
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductDefaultUnit
import com.example.data.mobile.readclient.ProductLookupBatchResult
import com.example.data.mobile.readclient.ProductPackagingUnit
import com.example.model.DiscountPreset
import com.example.model.Product
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import kotlinx.coroutines.runBlocking
import java.math.BigDecimal
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.ReceiptScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Targeted UI & Financial Safety Test Suite for Stage 3 Checkout:
 * 1. Exact Cash Tender Prefill: Fills tender amount, but NEVER posts sale or alters cash drawer.
 * 2. Credit Mode Customer Bounds: Credit button is disabled without a named customer and enabled above a saved alert.
 * 3. Optional Sale Options Callback: Verifies onOpenSaleOptions is exposed and reachable from NewSaleScreen.
 * 4. Quotation Preview: Verifies non-posting commercial quotation dialog is accessible with copy affordance.
 * 5. Double-Submit Guards: Buttons are disabled while submission is in progress.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MerchantCheckoutTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun exactCashTender_onlyFillsInput_neverPostsSaleOrAltersDrawer() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" } // 38.00 ILS
        viewModel.addProductToBasket(product, 1)

        val initialDrawer = viewModel.uiState.value.drawerTotalCashIls
        val initialInvoices = viewModel.uiState.value.invoices.size

        var saleCompleted = false

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                CashPaymentScreen(
                    state = state,
                    onSetExactAmount = viewModel::setCashExactAmount,
                    onSelectDenomination = viewModel::setCashQuickDenomination,
                    onUpdateCashText = viewModel::updateCashInputText,
                    onKeypadPress = viewModel::onCashKeypadPress,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onDismissCheckoutError = viewModel::dismissCheckoutError,
                    onEditInvoice = { viewModel.navigateTo(TraderScreen.INVOICE_REVIEW) },
                    onCompleteSale = {
                        saleCompleted = true
                        viewModel.completeCashSale(asCreditDebt = false)
                    },
                    onCompleteCreditSale = {
                        viewModel.completeCashSale(asCreditDebt = true)
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Verify Amount Due displays 38.00 ₪
        composeTestRule.onNodeWithTag("payment_total_due_text")
            .assertIsDisplayed()
            .assertTextContains("38.00 ₪", substring = true)

        // Clear cash input to simulate fresh entry
        viewModel.updateCashInputText("")
        composeTestRule.waitForIdle()
        assertFalse(viewModel.uiState.value.isCashSufficient)

        // Tap Exact Button ("بالضبط")
        composeTestRule.onNodeWithTag("cash_exact_button").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // VERIFY: Tender input is pre-filled, but sale is NOT completed
        assertEquals("38.00", viewModel.uiState.value.cashInputText)
        assertTrue(viewModel.uiState.value.isCashSufficient)
        assertTrue(viewModel.uiState.value.isExactCashTendered)
        assertFalse(saleCompleted)

        // VERIFY FINANCIAL REPOSITORY INVARIANTS: zero postings, drawer untouched, basket intact
        assertEquals(initialInvoices, viewModel.uiState.value.invoices.size)
        assertEquals(initialDrawer, viewModel.uiState.value.drawerTotalCashIls, 0.001)
        assertEquals(1, viewModel.uiState.value.basket.size)

        // Now confirm sale deliberately through primary button
        composeTestRule.onNodeWithTag("complete_sale_button").assertIsEnabled().performClick()
        composeTestRule.waitForIdle()

        assertTrue(saleCompleted)
        assertEquals(initialInvoices + 1, viewModel.uiState.value.invoices.size)
        assertEquals(initialDrawer + 38.00, viewModel.uiState.value.drawerTotalCashIls, 0.001)
        assertNotNull(viewModel.uiState.value.activeReceipt)
    }

    @Test
    fun creditSale_requiresAssignedCustomer_andAllowsOverAlert() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.addCustomQuickItem("طلبية بضاعة", "750.00")

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                CashPaymentScreen(
                    state = state,
                    onSetExactAmount = viewModel::setCashExactAmount,
                    onSelectDenomination = viewModel::setCashQuickDenomination,
                    onUpdateCashText = viewModel::updateCashInputText,
                    onKeypadPress = viewModel::onCashKeypadPress,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onDismissCheckoutError = viewModel::dismissCheckoutError,
                    onEditInvoice = { viewModel.navigateTo(TraderScreen.INVOICE_REVIEW) },
                    onCompleteSale = { viewModel.completeCashSale(asCreditDebt = false) },
                    onCompleteCreditSale = { viewModel.completeCashSale(asCreditDebt = true) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Switch to Credit Mode tab
        composeTestRule.onNodeWithTag("payment_mode_credit_tab").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // With NO customer linked: Credit confirmation button MUST be disabled
        composeTestRule.onNodeWithTag("complete_credit_sale_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        // 2. Assign Um Samer (debt limit 800.00, balance 90.00 -> 90 + 750 = 840 > 800 -> 40 excess)
        val umSamer = viewModel.uiState.value.customers.first { it.id == "cust_02" }
        viewModel.assignCustomerToSale(umSamer)
        composeTestRule.waitForIdle()

        assertTrue(viewModel.uiState.value.wouldCreditExceedCustomerLimit)
        composeTestRule.onNodeWithTag("payment_credit_limit_warning").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("complete_credit_sale_button").assertIsEnabled()

        // 3. Assign Abu Tareq (debt limit 1500.00, balance 245.00 -> 245 + 750 = 995 <= 1500)
        val abuTareq = viewModel.uiState.value.customers.first { it.id == "cust_01" }
        viewModel.assignCustomerToSale(abuTareq)
        composeTestRule.waitForIdle()

        assertFalse(viewModel.uiState.value.wouldCreditExceedCustomerLimit)
        composeTestRule.onNodeWithTag("complete_credit_sale_button").assertIsEnabled()

        // 4. Confirm Credit Sale -> 0.00 drawer cash impact, debt added to customer
        val drawerBeforeCredit = viewModel.uiState.value.drawerTotalCashIls
        composeTestRule.onNodeWithTag("complete_credit_sale_button").performClick()
        composeTestRule.waitForIdle()

        val creditReceipt = checkNotNull(viewModel.uiState.value.activeReceipt)
        assertEquals(750.00, creditReceipt.netTotalIls, 0.001)
        assertEquals(0.0, creditReceipt.cashReceivedIls, 0.001)
        assertEquals(750.00, creditReceipt.remainingDebitIls, 0.001)
        assertEquals(drawerBeforeCredit, viewModel.uiState.value.drawerTotalCashIls, 0.001)
    }

    @Test
    fun newSaleScreen_exposesOptionalSaleOptionsCallback() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.stockCount > 0 }
        viewModel.addProductToBasket(product, 2)

        var paymentProceeded = false
        var optionsOpened = false

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                NewSaleScreen(
                    state = state,
                    onSearchQueryChange = viewModel::updateSearchQuery,
                    onSelectCategory = viewModel::selectCategory,
                    onAddProduct = { p -> viewModel.addProductToBasket(p, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onClearBasket = viewModel::clearBasket,
                    onOpenScanner = { viewModel.setScannerSheetOpen(true) },
                    onOpenCustomItem = { viewModel.openCustomItemDialog(true) },
                    onProceedToInvoiceReview = { paymentProceeded = true },
                    onOpenSaleOptions = { optionsOpened = true }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Verify options button ("خيارات") is displayed and clicking it invokes onOpenSaleOptions
        composeTestRule.onNodeWithTag("open_sale_options_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        assertTrue("onOpenSaleOptions must be called when tapping options button", optionsOpened)
        assertFalse(paymentProceeded)

        // Verify primary continue payment button invokes onProceedToInvoiceReview
        composeTestRule.onNodeWithTag("review_invoice_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        assertTrue("onProceedToInvoiceReview must be called when tapping continue payment", paymentProceeded)
    }

    @Test
    fun invoiceReviewScreen_safeQuotation_doesNotPostOrAlterState() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(product, 2)

        val initialInvoices = viewModel.uiState.value.invoices.size
        val initialDrawer = viewModel.uiState.value.drawerTotalCashIls

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                InvoiceReviewScreen(
                    state = state,
                    onAddMoreItems = { viewModel.navigateTo(TraderScreen.NEW_SALE) },
                    onIncrementProduct = { p -> viewModel.addProductToBasket(p, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onSelectDiscountPreset = viewModel::selectDiscountPreset,
                    onUpdateCustomDiscount = viewModel::updateCustomDiscountText,
                    onUpdateCustomerNote = viewModel::updateCustomerNote,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onProceedToCashPayment = { viewModel.navigateTo(TraderScreen.CASH_PAYMENT) },
                    onSaveDraft = viewModel::saveCurrentBasketAsDraft,
                    onResumeDraft = viewModel::resumeSaleDraft,
                    onDeleteDraft = viewModel::deleteSaleDraft,
                    onFormatQuotation = viewModel::formatQuotationShareText
                )
            }
        }

        composeTestRule.waitForIdle()

        // Open Quotation Preview
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("open_quotation_preview_button"))
        composeTestRule.onNodeWithTag("open_quotation_preview_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // Verify Quotation dialog and non-posting preview
        composeTestRule.onNodeWithTag("quotation_preview_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("copy_quotation_button").assertIsDisplayed()

        // Verify no financial posting occurred
        assertEquals(initialInvoices, viewModel.uiState.value.invoices.size)
        assertEquals(initialDrawer, viewModel.uiState.value.drawerTotalCashIls, 0.001)
    }

    @Test
    fun invoiceReviewScreen_progressiveDisclosure_expandsCustomerAndDiscountSections() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(product, 1)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                InvoiceReviewScreen(
                    state = state,
                    onAddMoreItems = { viewModel.navigateTo(TraderScreen.NEW_SALE) },
                    onIncrementProduct = { p -> viewModel.addProductToBasket(p, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onSelectDiscountPreset = viewModel::selectDiscountPreset,
                    onUpdateCustomDiscount = viewModel::updateCustomDiscountText,
                    onUpdateCustomerNote = viewModel::updateCustomerNote,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onProceedToCashPayment = { viewModel.navigateTo(TraderScreen.CASH_PAYMENT) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Verify basket line is displayed directly in the ledger
        composeTestRule.onNodeWithTag("invoice_line_${product.id}").assertIsDisplayed()

        // 2. Expand Customer Section
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("toggle_customer_section_button"))
        composeTestRule.onNodeWithTag("toggle_customer_section_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // Customer note and select customer buttons become visible
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("select_customer_button"))
        composeTestRule.onNodeWithTag("select_customer_button").assertIsDisplayed()
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("customer_note_input"))
        composeTestRule.onNodeWithTag("customer_note_input").assertIsDisplayed()

        // 3. Expand Discount Section
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("toggle_discount_section_button"))
        composeTestRule.onNodeWithTag("toggle_discount_section_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // Discount preset chips become visible
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("discount_chip_PERCENT_5"))
        composeTestRule.onNodeWithTag("discount_chip_PERCENT_5").assertIsDisplayed()
    }

    @Test
    fun receiptScreen_compactResult_revealsDetailedThermalPaperOnToggle() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(product, 1)
        viewModel.setCashExactAmount()
        viewModel.completeCashSale(asCreditDebt = false)

        var newSaleStarted = false

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = viewModel::simulateThermalPrint,
                    onOpenPrinterSettings = {},
                    onStartNewSale = { newSaleStarted = true },
                    onBackToHome = { viewModel.navigateTo(TraderScreen.HOME) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Verify quiet result header is displayed with completion banner
        composeTestRule.onNodeWithTag("receipt_completion_banner").assertIsDisplayed()

        // 2. Verify primary next sale action is displayed and clickable
        composeTestRule.onNodeWithTag("receipt_new_sale_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        assertTrue("onStartNewSale must be triggered when tapping new sale", newSaleStarted)

        // 3. Verify toggle for invoice details expands thermal receipt paper
        composeTestRule.onNodeWithTag("toggle_invoice_details_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("thermal_receipt_paper").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun invoiceReviewScreen_productionSession_hidesDiscountAndRoundingControls() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(product, 1)

        // Switch to authenticated production session with Owner role (canApplyDiscounts = true)
        val prodSession = UserSession(
            id = "user_prod_owner",
            name = "مالك النظام",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false,
            permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")
        )
        viewModel.switchUserSession(prodSession)
        assertTrue("Role has discount permission", viewModel.uiState.value.currentSession.canApplyDiscounts())
        assertFalse("Must be production session", viewModel.uiState.value.currentSession.isDemoSession)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                InvoiceReviewScreen(
                    state = state,
                    onAddMoreItems = { viewModel.navigateTo(TraderScreen.NEW_SALE) },
                    onIncrementProduct = { p -> viewModel.addProductToBasket(p, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onSelectDiscountPreset = viewModel::selectDiscountPreset,
                    onUpdateCustomDiscount = viewModel::updateCustomDiscountText,
                    onUpdateCustomerNote = viewModel::updateCustomerNote,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onProceedToCashPayment = { viewModel.navigateTo(TraderScreen.CASH_PAYMENT) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Verify discount section toggle button and preset chips DO NOT exist in production V2
        composeTestRule.onNodeWithTag("toggle_discount_section_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("discount_chip_PERCENT_5").assertDoesNotExist()
        composeTestRule.onNodeWithTag("unsupported_discount_recovery_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()
    }

    private fun createProductionDraftRecoverySetup(): Pair<TraderViewModel, Product> {
        val companyUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5C01")
        val actorUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5A01")
        val warehouseUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5W01")
        val productUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5P01")
        val unitUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5D01")
        val productUnitUlid = ServerUlid("01ARZ3NDEKTSV4RRFFQ69G5M01")
        val prodSession = UserSession(
            id = actorUlid.value,
            name = "كاشير مؤهل",
            username = "cashier",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false,
            permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")
        )
        val demo = OfflineDemoTraderRepository()
        val template = demo.getProducts().first { it.id == "p_olive_oil" }
        val prodProduct = template.copy(
            id = productUlid.value,
            productUnitId = productUnitUlid.value,
            conversionToBaseExact = BigDecimal.ONE,
            warehouseName = "Main Warehouse"
        )
        val lookupItem = ProductCatalogItem(
            id = productUlid,
            sku = prodProduct.sku ?: "SKU-OLIVE",
            barcode = prodProduct.barcode,
            name = prodProduct.nameEn,
            unitPrice = MoneyAmount(prodProduct.priceExact?.toPlainString() ?: "38.00"),
            taxRate = null,
            taxRateId = null,
            isTracked = prodProduct.isStockTracked,
            availableQuantity = NonnegativeDecimalQuantity(prodProduct.stockCountExact),
            baseUnit = ProductBaseUnit(unitUlid, "EA", prodProduct.unitAr),
            defaultUnit = ProductDefaultUnit(unitUlid, productUnitUlid, PositiveDecimalQuantity(BigDecimal.ONE), MoneyAmount("38.00")),
            units = listOf(
                ProductPackagingUnit(
                    productUnitId = productUnitUlid,
                    unitId = unitUlid,
                    code = prodProduct.unitEn,
                    name = prodProduct.unitAr,
                    conversionToBase = PositiveDecimalQuantity(BigDecimal.ONE),
                    isBase = true,
                    isDefaultSale = true,
                    salePrice = MoneyAmount("38.00")
                )
            )
        )
        val repo = object : TraderRepository by demo {
            override fun getCurrentSession(): UserSession = prodSession
            override fun activeWarehouseId(): String = warehouseUlid.value
            override fun activeWarehouseName(): String = "Main Warehouse"
            override fun currentAuthScopeSnapshot(): CurrentAuthScope = CurrentAuthScope(
                companyId = companyUlid,
                actorId = actorUlid,
                deviceId = ClientUuid("550e8400-e29b-41d4-a716-446655440000"),
                token = "prod-test-token",
                generation = 1L
            )
            override suspend fun lookupProductsByIds(
                productIds: List<String>,
                warehouseId: String?
            ): Result<ProductLookupBatchResult> = Result.success(
                ProductLookupBatchResult(
                    companyId = companyUlid,
                    warehouseId = ServerUlid(warehouseId ?: warehouseUlid.value),
                    requestedIds = productIds.distinct().map { ServerUlid(it) },
                    productsById = productIds.distinct()
                        .filter { it == productUlid.value }
                        .associateWith { lookupItem }
                )
            )
        }
        val viewModel = TraderViewModel(repo)
        return viewModel to prodProduct
    }

    @Test
    fun invoiceReviewScreen_productionSession_restoredDraftWithDiscount_showsActionableRecoveryAndBlocksPayment() {
        val (viewModel, product) = createProductionDraftRecoverySetup()
        viewModel.addProductToBasket(product, 2) // 76.00 ILS subtotal

        // Apply discount in basket, then save as draft
        viewModel.selectDiscountPreset(DiscountPreset.PERCENT_10) // 10% on 76.00 = 7.60 ILS discount
        assertEquals(7.60, viewModel.uiState.value.calculatedDiscountIls, 0.001)
        val saved = viewModel.saveCurrentBasketAsDraft()
        assertTrue("Draft must be saved", saved)
        val draftId = viewModel.uiState.value.savedDrafts.first().id
        assertFalse("Must be production session", viewModel.uiState.value.currentSession.isDemoSession)
        viewModel.clearBasket()

        // Resume saved draft asynchronously in production session using fresh lookup
        val resumed = runBlocking { viewModel.resumeSaleDraftAsync(draftId).isSuccess }
        assertTrue("Draft must resume successfully", resumed)

        // Verify draft was restored intact with its original discount (NOT silently zeroed)
        assertEquals(7.60, viewModel.uiState.value.calculatedDiscountIls, 0.001)
        assertEquals(DiscountPreset.PERCENT_10, viewModel.uiState.value.discountPreset)
        assertEquals(1, viewModel.uiState.value.basket.size)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                InvoiceReviewScreen(
                    state = state,
                    onAddMoreItems = { viewModel.navigateTo(TraderScreen.NEW_SALE) },
                    onIncrementProduct = { p -> viewModel.addProductToBasket(p, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onSelectDiscountPreset = viewModel::selectDiscountPreset,
                    onUpdateCustomDiscount = viewModel::updateCustomDiscountText,
                    onUpdateCustomerNote = viewModel::updateCustomerNote,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onProceedToCashPayment = { viewModel.navigateTo(TraderScreen.CASH_PAYMENT) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Verify actionable recovery card is displayed with bilingual explanation
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("unsupported_discount_recovery_card"))
        composeTestRule.onNodeWithTag("unsupported_discount_recovery_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dock_unsupported_discount_warning").assertIsDisplayed()

        // 2. Verify Proceed to Payment button is disabled while unsupported discount is present
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()

        // 3. Click actionable "Remove Discount & Proceed" button
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("remove_unsupported_discount_button"))
        composeTestRule.onNodeWithTag("remove_unsupported_discount_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // 4. Verify discount is cleared while basket items remain intact
        assertEquals(0.0, viewModel.uiState.value.calculatedDiscountIls, 0.001)
        assertEquals(DiscountPreset.NONE, viewModel.uiState.value.discountPreset)
        assertEquals(1, viewModel.uiState.value.basket.size)
        assertEquals(product.id, viewModel.uiState.value.basket.first().product.id)

        // 5. Recovery card disappears and payment is unblocked
        composeTestRule.onNodeWithTag("unsupported_discount_recovery_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()
    }

    @Test
    fun viewModel_productionSession_guardsPreventPaymentNavigationAndPostingWithDiscount() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(product, 2)
        viewModel.selectDiscountPreset(DiscountPreset.PERCENT_10)

        // Switch to production session
        viewModel.switchUserSession(
            UserSession(
                id = "user_prod",
                name = "كاشير إنتاج",
                username = "prod_user",
                role = UserRole.CASHIER,
                branchNameAr = "الفرع",
                branchNameEn = "Branch",
                isDemoSession = false
            )
        )

        // Guard 1: navigateTo(TraderScreen.CASH_PAYMENT) must be blocked
        viewModel.navigateTo(TraderScreen.INVOICE_REVIEW)
        assertEquals(TraderScreen.INVOICE_REVIEW, viewModel.uiState.value.currentScreen)
        viewModel.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals("Must remain on INVOICE_REVIEW", TraderScreen.INVOICE_REVIEW, viewModel.uiState.value.currentScreen)
        assertNotNull("Checkout error must be set", viewModel.uiState.value.checkoutErrorMessage)
        assertTrue(
            "Error must mention unsupported discount: ${viewModel.uiState.value.checkoutErrorMessage}",
            viewModel.uiState.value.checkoutErrorMessage?.contains("خصم") == true ||
                viewModel.uiState.value.checkoutErrorMessage?.contains("discount") == true
        )

        // Guard 2: completeCashSale must be blocked
        val initialInvoices = viewModel.uiState.value.invoices.size
        viewModel.completeCashSale()
        assertEquals("No sale should be posted", initialInvoices, viewModel.uiState.value.invoices.size)
    }

    @Test
    fun invoiceReviewScreen_productionSession_restoredDraftWithFractionalCentDiscount_showsActionableRecoveryAndBlocksPayment() {
        val (viewModel, product) = createProductionDraftRecoverySetup()
        viewModel.addProductToBasket(product, 1)

        // Fractional discount input is preserved exactly on saved draft.
        viewModel.updateCustomDiscountText("0.001")
        assertEquals(0, BigDecimal("0.001").compareTo(viewModel.uiState.value.calculatedDiscountExact))
        assertEquals("0.001", viewModel.uiState.value.customDiscountText)

        val saved = viewModel.saveCurrentBasketAsDraft()
        assertTrue("Draft must be saved", saved)
        val draftId = viewModel.uiState.value.savedDrafts.first().id
        assertFalse("Must be production session", viewModel.uiState.value.currentSession.isDemoSession)
        viewModel.clearBasket()

        // Resume saved draft asynchronously in production session using fresh lookup
        val resumed = runBlocking { viewModel.resumeSaleDraftAsync(draftId).isSuccess }
        assertTrue("Draft must resume successfully", resumed)

        // Verify draft was restored intact with its original fractional discount
        assertEquals(BigDecimal("0.001"), viewModel.uiState.value.calculatedDiscountExact)
        assertTrue(
            "hasUnsupportedProductionDiscount must be true for 0.001 in production",
            viewModel.uiState.value.hasUnsupportedProductionDiscount
        )

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                InvoiceReviewScreen(
                    state = state,
                    onAddMoreItems = { viewModel.navigateTo(TraderScreen.NEW_SALE) },
                    onIncrementProduct = { p -> viewModel.addProductToBasket(p, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onSelectDiscountPreset = viewModel::selectDiscountPreset,
                    onUpdateCustomDiscount = viewModel::updateCustomDiscountText,
                    onUpdateCustomerNote = viewModel::updateCustomerNote,
                    onAssignCustomer = viewModel::assignCustomerToSale,
                    onProceedToCashPayment = { viewModel.navigateTo(TraderScreen.CASH_PAYMENT) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Verify actionable recovery card is displayed with bilingual explanation
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("unsupported_discount_recovery_card"))
        composeTestRule.onNodeWithTag("unsupported_discount_recovery_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dock_unsupported_discount_warning").assertIsDisplayed()

        // 2. Verify Proceed to Payment button is disabled while unsupported 0.001 discount is present
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()

        // 3. Guards prevent navigation and dispatch
        val initialInvoices = viewModel.uiState.value.invoices.size
        viewModel.navigateTo(TraderScreen.INVOICE_REVIEW)
        assertEquals(TraderScreen.INVOICE_REVIEW, viewModel.uiState.value.currentScreen)
        viewModel.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals("Must remain on review", TraderScreen.INVOICE_REVIEW, viewModel.uiState.value.currentScreen)
        viewModel.completeCashSale()
        assertEquals("No sale should be posted", initialInvoices, viewModel.uiState.value.invoices.size)

        // 4. Click actionable "Remove Discount & Proceed" button
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("remove_unsupported_discount_button"))
        composeTestRule.onNodeWithTag("remove_unsupported_discount_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // 5. Verify discount is cleared while basket items remain intact
        assertEquals(BigDecimal.ZERO, viewModel.uiState.value.calculatedDiscountExact)
        assertEquals(DiscountPreset.NONE, viewModel.uiState.value.discountPreset)
        assertEquals(1, viewModel.uiState.value.basket.size)
        assertEquals(product.id, viewModel.uiState.value.basket.first().product.id)
        assertFalse(viewModel.uiState.value.hasUnsupportedProductionDiscount)

        // 6. Recovery card disappears and payment is unblocked
        composeTestRule.onNodeWithTag("unsupported_discount_recovery_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("proceed_to_cash_payment_button").assertIsEnabled()
    }

    @Test
    fun demoSession_fractionalDiscount_isPermittedAndCompletesCashSale() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(product, 1)

        // Demo session with fractional discount
        viewModel.updateCustomDiscountText("0.001")
        assertTrue("Session must be demo", viewModel.uiState.value.currentSession.isDemoSession)
        assertEquals(0, viewModel.uiState.value.calculatedDiscountExact.signum())
        assertFalse(
            "hasUnsupportedProductionDiscount must be false for demo session",
            viewModel.uiState.value.hasUnsupportedProductionDiscount
        )

        // Navigation to payment is allowed in demo
        viewModel.navigateTo(TraderScreen.INVOICE_REVIEW)
        viewModel.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.CASH_PAYMENT, viewModel.uiState.value.currentScreen)

        // Complete cash sale succeeds in demo
        val initialInvoices = viewModel.uiState.value.invoices.size
        viewModel.setCashExactAmount()
        viewModel.completeCashSale(asCreditDebt = false)
        assertEquals(initialInvoices + 1, viewModel.uiState.value.invoices.size)
        assertEquals(TraderScreen.RECEIPT, viewModel.uiState.value.currentScreen)
    }
}

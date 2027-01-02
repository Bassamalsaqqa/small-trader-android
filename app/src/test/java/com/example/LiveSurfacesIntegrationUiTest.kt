package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsNotEnabled
import com.example.data.CatalogCreation
import com.example.data.mobile.readclient.BootstrapUnit
import com.example.viewmodel.CatalogForm
import com.example.ui.screens.CreateCatalogProductDialog
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.ui.screens.ProductsCatalogScreen
import androidx.compose.ui.test.assertHasNoClickAction
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.CustomerStatementAging
import com.example.data.mobile.merchantread.CustomerStatementCurrencySummary
import com.example.data.mobile.merchantread.CustomerStatementEntry
import com.example.data.mobile.merchantread.HomeBusinessInfo
import com.example.data.mobile.merchantread.HomeRecentInvoice
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.data.mobile.merchantread.LiveHomeMetrics
import com.example.data.mobile.merchantread.LiveInvoiceRecord
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.data.mobile.merchantread.LiveStockMovementHistory
import com.example.data.mobile.merchantread.LiveTreasurySummary
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.data.mobile.merchantread.SalesInvoiceDetailLine
import com.example.data.mobile.merchantread.StockMovementItem
import com.example.data.mobile.merchantread.ShiftCloseResponse
import com.example.data.mobile.merchantread.TreasuryAccountItem
import com.example.data.mobile.merchantread.TreasuryReportResponse
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.BusinessInfo
import com.example.model.Customer
import com.example.model.InvoicePaymentStatus
import com.example.model.InvoiceRecord
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.ui.screens.CustomerDetailScreen
import com.example.ui.screens.FinancialReportsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InvoicesHistoryScreen
import com.example.ui.screens.ProductDetailScreen
import com.example.ui.screens.ReceiptScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Compose & Robolectric Integration Acceptance Tests for Live Merchant Surfaces.
 *
 * Verifies live screen guarantees against actual production contracts:
 * 1. Authoritative Home Projections: LiveHomeMetrics values override local ledger totals in live mode.
 * 2. Truthful Zero Invention Gate: Null unauthorized financials display dashes ("—"), never fake zeroes.
 * 3. Server Snapshot Receipt Rendering: Empty local basket renders server detail lines and net totals.
 * 4. Paid / Unpaid Settlement Truth: Proper status badge and tender breakdown for full cash vs credit sales.
 * 5. Pending Sync Honesty: Unconfirmed local receipts render honest pending sync badge.
 * 6. History Pagination Gap Banner: Limitation notice appears when server has more records than loaded.
 * 7. Multi-Currency Customer Statement: Separate statement cards per currency without synthetic fake currency.
 * 8. Immediate Selection Clearing: Switching customer/product clears stale statement/history immediately.
 * 9. Fractional Quantity Precision: Product stock history renders exact decimal deltas and balances.
 * 10. Financial Reports Guard: Live mode displays typed read-only data and conceals local shift close.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveSurfacesIntegrationUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun newSaleEmptyCatalogRefreshesOnceRetriesInPlaceAndDoesNotDuplicateOnStockVisit() = verifyCatalogRetry()

    @Test
    fun newSaleEmptyCatalogRetryFitsSmallScreen() = verifyCatalogRetry()

    private fun verifyCatalogRetry() {
        val demo = OfflineDemoTraderRepository(initialProducts = emptyList())
        val productsState = kotlinx.coroutines.flow.MutableStateFlow<List<Product>>(emptyList())
        val loadedProduct = com.example.data.SampleCatalog.initialProducts.first()
        var reads = 0
        val repository = object : com.example.data.TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(
                isDemoSession = false, permissions = setOf("sales.invoice.create", "inventory.stock.view")
            )
            override fun getProducts() = productsState.value
            override val productsFlow = productsState
            override suspend fun refreshProducts(): Result<Unit> {
                reads++
                return if (reads == 1) {
                    Result.failure(IllegalStateException("private diagnostic"))
                } else {
                    productsState.value = listOf(loadedProduct)
                    Result.success(Unit)
                }
            }
        }
        val vm = TraderViewModel(repository)
        composeTestRule.setContent { SmallTraderApp(vm) }
        composeTestRule.waitForIdle()
        assertEquals(0, reads)

        composeTestRule.onNodeWithText("EN").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNode(hasTestTag("hero_new_sale_button") and hasText("New sale")).assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(com.example.model.TraderScreen.NEW_SALE, vm.uiState.value.currentScreen)
        assertEquals(1, reads)
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()
        composeTestRule.onNodeWithText("private diagnostic").assertDoesNotExist()
        composeTestRule.onNodeWithText("No products in this category").assertDoesNotExist()
        composeTestRule.onNodeWithText(loadedProduct.nameEn).assertDoesNotExist()

        composeTestRule.onNodeWithText("Retry").performClick()
        composeTestRule.waitForIdle()

        assertEquals(com.example.model.TraderScreen.NEW_SALE, vm.uiState.value.currentScreen)
        assertEquals(2, reads)
        composeTestRule.onNodeWithText("Retry").assertDoesNotExist()
        composeTestRule.onNodeWithText(loadedProduct.nameEn).assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Stock").performClick()
        composeTestRule.waitForIdle()

        assertEquals(com.example.model.TraderScreen.PRODUCTS_CATALOG, vm.uiState.value.currentScreen)
        assertEquals(2, reads)
        composeTestRule.onNodeWithText("Retry").assertDoesNotExist()
        composeTestRule.onNodeWithText(loadedProduct.nameEn).assertIsDisplayed()
    }

    @Test
    fun customerReadFailureOffersRealRetryBeforeShowingEmptyDirectory() {
        val demo = OfflineDemoTraderRepository()
        var reads = 0
        val repository = object : com.example.data.TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false, permissions = setOf("customers.view"))
            override fun getCustomers() = emptyList<Customer>()
            override val customersFlow = kotlinx.coroutines.flow.MutableStateFlow(emptyList<Customer>())
            override suspend fun refreshCustomers(): Result<Unit> {
                reads++
                return if (reads == 1) Result.failure(IllegalStateException("private diagnostic"))
                else Result.success(Unit)
            }
        }
        val vm = TraderViewModel(repository)
        val screen = com.example.model.TraderScreen.CUSTOMERS
        composeTestRule.setContent {
            val state = vm.uiState.collectAsState().value.copy(language = AppLanguage.EN)
            androidx.compose.runtime.LaunchedEffect(vm) { vm.loadScreen(screen) }
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                com.example.ui.screens.CustomersScreen(
                    state, {}, {}, {}, onRetryRefresh = { vm.loadScreen(screen, retry = true) }
                )
            }
        }
        composeTestRule.onNodeWithText("Couldn’t refresh customers.").assertExists()
        composeTestRule.onNodeWithText("private diagnostic").assertDoesNotExist()
        composeTestRule.onNodeWithText("No customers yet.").assertDoesNotExist()
        composeTestRule.onNodeWithText("Retry").performClick()
        composeTestRule.onNodeWithText("No customers yet.").assertExists()
        composeTestRule.onNodeWithText("Retry").assertDoesNotExist()
        assertEquals(2, reads)
    }

    // -------------------------------------------------------------------------
    // 1. Authoritative Home Metrics vs Local Stats
    // -------------------------------------------------------------------------

    @Test
    fun creatingAProductRetainsAnUnsentEditAndRequiresAnExactPriceAndAnActualUnit() {
        val owner = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("inventory.product.manage"))
        val unit = BootstrapUnit(ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789P"), "kg", "Kilogram", "kg", true, 3)
        val form = CatalogForm()
        var request: CatalogCreation? = null
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent {
            SmallTraderTheme {
                CreateCatalogProductDialog(
                    AppLanguage.AR, owner, "ILS", listOf(unit), false, { null },
                    { request = it }, form, { form.entry = it }, {}
                )
            }
        }
        fun enter(field: String, value: String) {
            composeTestRule.onNodeWithTag("catalog_create_$field").performScrollTo().performTextReplacement(value)
        }
        composeTestRule.onNodeWithTag("catalog_create_cost").assertDoesNotExist()
        enter("name", "زيتون")
        enter("price", "0,005")
        composeTestRule.onNodeWithTag("catalog_create_confirm").performClick()
        composeTestRule.runOnIdle { assertNull(request) }
        enter("price", "١٢٫٥٠")
        enter("barcode", "001234")
        restoration.emulateSavedInstanceStateRestore()
        composeTestRule.onNodeWithTag("catalog_create_name").performScrollTo().assertTextContains("زيتون")
        composeTestRule.onNodeWithTag("catalog_create_confirm").assertIsDisplayed().performClick()
        composeTestRule.runOnIdle {
            assertEquals(CatalogCreation("زيتون", "", "001234", unit.id, BigDecimal("12.50"), null), request)
            assertFalse(form.entry.toString().contains("زيتون"))
        }
    }

    @Test
    fun retryOfAnUnacknowledgedProductUsesTheOriginalUnitEvenAfterRetirement() {
        val owner = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("inventory.product.manage"))
        val original = CatalogCreation("زيتون", "Olives", "00540",
            ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789P"), BigDecimal("17.95"), null)
        val form = CatalogForm()
        var submitted: CatalogCreation? = null
        composeTestRule.setContent {
            SmallTraderTheme {
                CreateCatalogProductDialog(AppLanguage.EN, owner, "ILS", emptyList(), false, { original },
                    { submitted = it }, form, { error("review is read-only") }, {})
            }
        }
        composeTestRule.onNodeWithTag("catalog_create_name").assertIsNotEnabled().assertTextContains("Olives")
        composeTestRule.onNodeWithTag("catalog_create_unit").assertTextContains("Original unit no longer listed")
        composeTestRule.onNodeWithTag("catalog_create_confirm").assertIsDisplayed().performClick()
        composeTestRule.runOnIdle { assertEquals(original, submitted) }
    }

    @Test
    fun aReadOnlyClerkNeverSeesCachedMoneyOrAnUnpostableCustomItem() {
        val session = TraderUiState().currentSession.copy(
            isDemoSession = false, permissions = emptySet(), role = UserRole.CASHIER
        )
        val home = LiveHomeMetrics(
            "2026-12-20", 4, BigDecimal("999.99"), BigDecimal("876.54"), 7,
            BigDecimal("765.43"), BigDecimal("654.32"), emptyList(),
            HomeBusinessInfo("متجر", "Market", "", "", "", "", "USD", 2)
        )
        val state = mutableStateOf(TraderUiState(
            currentSession = session, language = AppLanguage.EN, liveHomeMetrics = home,
            readStatus = mapOf(com.example.model.TraderScreen.HOME to com.example.viewmodel.ReadStatus.READY)
        ))
        composeTestRule.setContent {
            SmallTraderTheme {
                HomeScreen(state.value, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            }
        }
        for (tag in listOf("hero_new_sale_button", "home_reports_button", "hero_scan_barcode_button",
            "home_quick_custom_item_button", "view_all_invoices_button", "home_live_low_stock")) {
            composeTestRule.onNodeWithTag(tag).assertDoesNotExist()
        }
        composeTestRule.runOnIdle {
            state.value = state.value.copy(currentSession = session.copy(permissions = setOf("sales.invoice.create")))
        }
        composeTestRule.onNodeWithTag("hero_new_sale_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hero_scan_barcode_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_quick_custom_item_button").assertDoesNotExist()
        for (value in listOf("999.99", "876.54", "765.43", "654.32")) {
            composeTestRule.onNodeWithText(value, substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun rejectionAfterRotationKeepsValuesAndAllowsSelectingTheOnlyRemainingUnit() {
        val owner = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("inventory.product.manage"))
        val original = CatalogCreation("زيتون", "Olives", "00540",
            ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789P"), BigDecimal("17.95"), null, pendingKey = "original")
        val unit = BootstrapUnit(ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789Q"), "kg", "Kilogram", "kg", true, 3)
        var saved: CatalogCreation? = original
        val submitted = mutableListOf<CatalogCreation>()
        val lang = mutableStateOf(AppLanguage.EN)
        val form = CatalogForm()
        val busy = mutableStateOf(false)
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent {
            SmallTraderTheme(isRtl = lang.value.isRtl) {
                CreateCatalogProductDialog(lang.value, owner, "ILS", listOf(unit), busy.value, { saved },
                    { input ->
                        submitted.add(input)
                        busy.value = true
                    }, form, { form.entry = it }, {})
            }
        }
        composeTestRule.onNodeWithTag("catalog_create_unit").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("catalog_create_confirm").performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeTestRule.onNodeWithTag("catalog_create_name").assertIsNotEnabled().assertTextContains("Olives")
        composeTestRule.runOnIdle {
            saved = null
            form.failed(submitted.single(), rejected = true)
            busy.value = false
        }
        composeTestRule.onNodeWithText("Product wasn’t created", substring = true).assertExists()
        composeTestRule.onNodeWithTag("catalog_create_name").assertTextContains("Olives")
        composeTestRule.runOnIdle { lang.value = AppLanguage.AR }
        composeTestRule.onNodeWithText("لم يُحفظ الصنف", substring = true).assertExists()
        composeTestRule.onNodeWithTag("catalog_create_name").assertTextContains("زيتون")
        composeTestRule.onNodeWithTag("catalog_create_price").assertTextContains("17.95")
        composeTestRule.onNodeWithTag("catalog_create_unit").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Kilogram", substring = true).performClick()
        composeTestRule.onNodeWithTag("catalog_create_barcode").performScrollTo().assertTextContains("00540").performTextReplacement("00541")
        composeTestRule.onNodeWithTag("catalog_create_confirm").performClick()
        composeTestRule.runOnIdle {
            assertEquals(listOf(original, original.copy(unitId = unit.id, barcode = "00541", pendingKey = null)), submitted)
        }
    }

    @Test
    fun homeDistinguishesAnUnavailableCashBalanceFromZeroAndRespectsAccess() {
        val session = TraderUiState().currentSession.copy(isDemoSession = false,
            permissions = setOf("reports.financial.view", "money.cash.view", "customers.view"))
        val home = LiveHomeMetrics("2026-12-20", null, null, null, null, BigDecimal("47.25"), null, emptyList(),
            HomeBusinessInfo("محل", "Shop", "", "", "", "", "USD", 2))
        val state = mutableStateOf(TraderUiState(currentSession = session, liveHomeMetrics = home))
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                HomeScreen(state.value, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            }
        }
        composeTestRule.onNodeWithTag("home_summary_toggle").performClick()
        for (lang in AppLanguage.entries) {
            val unavailable = lang.tr("الرصيد النقدي غير متاح.", "Cash balance unavailable.")
            composeTestRule.runOnIdle {
                state.value = state.value.copy(language = lang, currentSession = session, liveHomeMetrics = home)
            }
            composeTestRule.onNodeWithText(lang.tr("الأرصدة الحالية", "Current balances")).assertExists()
            composeTestRule.onNodeWithText(unavailable).assertExists()
            composeTestRule.onNodeWithText("47.25 USD", substring = true).assertExists()
            composeTestRule.onNodeWithText("0.00 USD", substring = true).assertDoesNotExist()
            composeTestRule.runOnIdle { state.value = state.value.copy(liveHomeMetrics = home.copy(cashInDrawer = BigDecimal.ZERO)) }
            composeTestRule.onNodeWithText(unavailable).assertDoesNotExist()
            composeTestRule.onNodeWithText(lang.tr("الرصيد النقدي", "Cash balance")).assertExists()
            composeTestRule.onNodeWithText("⁦0.00 USD⁩").assertExists()
            composeTestRule.runOnIdle {
                state.value = state.value.copy(currentSession = session.copy(permissions = setOf("reports.financial.view", "customers.view")))
            }
            composeTestRule.onNodeWithText(unavailable).assertDoesNotExist()
            composeTestRule.onNodeWithText("0.00 USD", substring = true).assertDoesNotExist()
        }
        composeTestRule.runOnIdle { state.value = state.value.copy(reportAccessDenied = true) }
        composeTestRule.onNodeWithTag("home_sales_total").assertDoesNotExist()
        composeTestRule.onNodeWithText("47.25 USD", substring = true).assertDoesNotExist()
    }

    @Test
    fun homeScreen_usesAuthoritativeHomeValuesInLive_notLocalStats() {
        val businessInfo = HomeBusinessInfo(
            nameAr = "متجر الزيتون",
            nameEn = "Olive Store",
            cityAr = "نابلس",
            cityEn = "Nablus",
            phone = "0599111222",
            taxNumber = "123456789",
            defaultCurrency = "JOD",
            defaultCurrencyMinorUnits = 2
        )
        val liveMetrics = LiveHomeMetrics(
            today = "2026-11-19",
            salesTodayCount = 28,
            salesTodayTotal = BigDecimal("4500.50"),
            cashInDrawer = BigDecimal("1250.00"),
            lowStockCount = 3,
            totalReceivables = BigDecimal("3200.00"),
            totalPayables = BigDecimal("1100.00"),
            recentInvoices = emptyList(),
            businessInfo = businessInfo
        )

        val session = UserSession(
            id = "usr_mgr_1",
            name = "Manager",
            username = "manager",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            permissions = setOf("reports.financial.view", "sales.invoice.create", "sales.invoice.view",
                "customers.view", "inventory.stock.view", "money.cash.view"),
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            liveHomeMetrics = liveMetrics,
            productsHasMore = true,
            products = listOf(SampleCatalog.initialProducts.first().copy(
                nameEn = "Page one only", stockCount = 0, stockCountExact = BigDecimal.ZERO,
                isStockTracked = true, minStockThresholdExact = BigDecimal.ONE
            )),
            language = AppLanguage.EN
        )

        val displayed = mutableStateOf(state)
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = displayed.value.language == AppLanguage.AR) {
                HomeScreen(
                    state = displayed.value,
                    onStartNewSale = {},
                    onOpenScanner = {},
                    onOpenCustomItem = {},
                    onReviewBasket = {},
                    onOpenInvoice = {},
                    onViewAllInvoices = {},
                    onNavigateToCatalog = {},
                    onNavigateToCustomers = {},
                    onNavigateToSuppliers = {},
                    onNavigateToExpenses = {},
                    onNavigateToReports = {},
                    onNavigateToSettings = {}
                )
            }
        }

        // Authoritative live numbers are displayed in the KPI summary
        composeTestRule.onNodeWithText("\u20664,500.50 JOD\u2069").assertIsDisplayed()
        composeTestRule.onNodeWithText("28 invoices", substring = true).assertIsDisplayed()

        // Expand Bento split cards
        composeTestRule.onNodeWithTag("home_summary_toggle").performClick()

        // Authoritative sales, drawer cash, and receivables appear
        composeTestRule.onNodeWithText("4,500.50 JOD", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("1,250.00 JOD", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("3,200.00 JOD", substring = true).assertIsDisplayed()

        // Local placeholder stats must NOT be displayed
        composeTestRule.onNodeWithText("999.00 ₪").assertDoesNotExist()
        composeTestRule.onNodeWithText("99 invoices").assertDoesNotExist()
        composeTestRule.onNodeWithText("888.00 ₪").assertDoesNotExist()

        assertEquals(1, state.lowStockProducts.size)
        composeTestRule.onNodeWithTag("home_screen_list")
            .performScrollToNode(hasTestTag("home_live_low_stock"))
        composeTestRule.onNodeWithText("Low stock items: 3").assertIsDisplayed().assertHasNoClickAction()
        composeTestRule.onNodeWithText("Page one only", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_catalog_button").assertDoesNotExist()
        composeTestRule.runOnIdle { displayed.value = state.copy(language = AppLanguage.AR) }
        composeTestRule.onNodeWithTag("home_screen_list")
            .performScrollToNode(hasTestTag("home_live_low_stock"))
        composeTestRule.onNodeWithText("عدد الأصناف منخفضة المخزون: 3").assertIsDisplayed().assertHasNoClickAction()
        for (metrics in listOf(liveMetrics.copy(lowStockCount = 0), liveMetrics.copy(lowStockCount = null), null)) {
            composeTestRule.runOnIdle { displayed.value = displayed.value.copy(liveHomeMetrics = metrics) }
            composeTestRule.onNodeWithTag("home_screen_list")
                .performScrollToNode(hasTestTag("view_all_invoices_button"))
            composeTestRule.onNodeWithTag("home_live_low_stock").assertDoesNotExist()
            composeTestRule.onNodeWithTag("home_catalog_button").assertDoesNotExist()
        }
        assertEquals(null, state.copy(isScopeInvalidated = true).liveLowStockCount)
        assertEquals(null, state.copy(liveHomeMetrics = null).liveLowStockCount)
    }

    // -------------------------------------------------------------------------
    // 2. Zero Invention Gate (Null Unknown Dashes)
    // -------------------------------------------------------------------------

    @Test
    fun homeScreen_displaysDashesForUnknownMoney_noZeroInvention() {
        val businessInfo = HomeBusinessInfo(
            nameAr = "متجر الزيتون",
            nameEn = "Olive Store",
            cityAr = "نابلس",
            cityEn = "Nablus",
            phone = "0599111222",
            taxNumber = "123456789",
            defaultCurrency = "JOD",
            defaultCurrencyMinorUnits = 2
        )
        val unauthorizedMetrics = LiveHomeMetrics(
            today = "2026-11-19",
            salesTodayCount = null,
            salesTodayTotal = null,
            cashInDrawer = null,
            lowStockCount = null,
            totalReceivables = null,
            totalPayables = null,
            recentInvoices = emptyList(),
            businessInfo = businessInfo
        )

        val session = UserSession(
            id = "usr_mgr_2",
            name = "Manager 2",
            username = "manager2",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            permissions = setOf("reports.financial.view", "sales.invoice.create", "sales.invoice.view",
                "customers.view", "inventory.stock.view", "money.cash.view"),
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            liveHomeMetrics = unauthorizedMetrics,
            productsHasMore = true,
            products = listOf(SampleCatalog.initialProducts.first().copy(
                nameEn = "Page one only", stockCount = 0, stockCountExact = BigDecimal.ZERO,
                isStockTracked = true, minStockThresholdExact = BigDecimal.ONE
            )),
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                HomeScreen(
                    state = state,
                    onStartNewSale = {},
                    onOpenScanner = {},
                    onOpenCustomItem = {},
                    onReviewBasket = {},
                    onOpenInvoice = {},
                    onViewAllInvoices = {},
                    onNavigateToCatalog = {},
                    onNavigateToCustomers = {},
                    onNavigateToSuppliers = {},
                    onNavigateToExpenses = {},
                    onNavigateToReports = {},
                    onNavigateToSettings = {}
                )
            }
        }

        // Summary must display dash and never invent zero
        composeTestRule.onNodeWithText("—").assertIsDisplayed()
        composeTestRule.onNodeWithText("— invoices").assertDoesNotExist()
        composeTestRule.onNodeWithText("0.00 ₪").assertDoesNotExist()
        composeTestRule.onNodeWithText("0.00 ILS").assertDoesNotExist()
        composeTestRule.onNodeWithText("0.00 JOD").assertDoesNotExist()

        // Expand Bento split cards
        composeTestRule.onNodeWithTag("home_summary_toggle").performClick()

        // Both cash and sales cards must render dashes
        composeTestRule.onNodeWithText("—").assertIsDisplayed()
        assertEquals(1, state.lowStockProducts.size)
        assertEquals(null, state.liveLowStockCount)
        composeTestRule.onNodeWithTag("home_screen_list")
            .performScrollToNode(hasTestTag("view_all_invoices_button"))
        composeTestRule.onNodeWithTag("home_live_low_stock").assertDoesNotExist()
        composeTestRule.onNodeWithTag("home_catalog_button").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun liveCatalog_fractionalStockIsAvailableAndOnlyZeroMatchesOutFilter() {
        val fraction = SampleCatalog.initialProducts.first().copy(
            id = "fraction", isStockTracked = true, stockCount = 0,
            stockCountExact = BigDecimal("0.375"), minStockThreshold = null, minStockThresholdExact = null
        )
        val empty = fraction.copy(id = "empty", stockCountExact = BigDecimal.ZERO)
        val state = TraderUiState(
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false),
            language = AppLanguage.EN,
            products = listOf(fraction, empty)
        )
        var consumed = 0
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ProductsCatalogScreen(state, {}, {}, {}, launchLowStock = true, onLowStockConsumed = { consumed++ })
            }
        }
        composeTestRule.runOnIdle { assertEquals(1, consumed) }
        composeTestRule.onNodeWithText("In stock: 0.375").assertIsDisplayed()
        composeTestRule.onNodeWithTag("catalog_stock_filter_LOW").assertDoesNotExist()
        composeTestRule.onNodeWithTag("catalog_stock_filter_OUT").performClick()
        composeTestRule.onNodeWithText("In stock: 0.375").assertDoesNotExist()
        composeTestRule.onNodeWithText("Out (0)").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun restoredDemoRestockFilterCannotHideLiveCatalogRows() {
        val restoration = StateRestorationTester(composeTestRule)
        val session = SampleCatalog.demoStaff.first()
        val row = SampleCatalog.initialProducts.first().copy(
            isStockTracked = true, stockCount = 1, stockCountExact = BigDecimal.ONE,
            minStockThresholdExact = BigDecimal.TEN
        )
        var demo = true
        restoration.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ProductsCatalogScreen(
                    TraderUiState(currentSession = session.copy(isDemoSession = demo),
                        language = AppLanguage.EN, products = listOf(row)),
                    {}, {}, {}
                )
            }
        }
        composeTestRule.onNodeWithTag("catalog_stock_filter_LOW").performClick().assertIsSelected()
        demo = false
        restoration.emulateSavedInstanceStateRestore()
        composeTestRule.onNodeWithTag("catalog_stock_filter_ALL").assertIsSelected()
        composeTestRule.onNodeWithTag("catalog_stock_filter_LOW").assertDoesNotExist()
        composeTestRule.onNodeWithText("need reorder", substring = true).assertDoesNotExist()
    }

    @Test
    fun unknownMinimumDoesNotImplyEightAndKnownMinimumUsesExactComparison() {
        val six = SampleCatalog.initialProducts.first().copy(
            isStockTracked = true, stockCount = 6, stockCountExact = BigDecimal("6"),
            minStockThreshold = null, minStockThresholdExact = null
        )
        assertTrue(!six.isLowStock && !six.isOutOfStock)
        assertTrue(six.copy(minStockThresholdExact = BigDecimal("6.00")).isLowStock)
        assertTrue(!six.copy(minStockThresholdExact = BigDecimal("5.999")).isLowStock)
        assertTrue(six.copy(minStockThresholdExact = BigDecimal("6.001")).isLowStock)
        val zero = six.copy(stockCount = 0, stockCountExact = BigDecimal.ZERO)
        assertTrue(zero.isOutOfStock && !zero.isLowStock)
        assertTrue(!zero.copy(isStockTracked = false).isOutOfStock)
    }

    // -------------------------------------------------------------------------
    // 3. Receipt Server Snapshot Lines when Local Basket is Empty
    // -------------------------------------------------------------------------

    @Test
    fun receiptScreen_serverHistoryEmptyLocalBasket_rendersActualSnapshotLineAndTotal() =
        checkReviewedReceipt(hasLocalLines = false)

    @Test
    fun historicalReceiptUsesTheSameSnapshotForPreviewCopyAndShare() =
        checkReviewedReceipt(hasLocalLines = true)

    private fun checkReviewedReceipt(hasLocalLines: Boolean) {
        val invoiceUlid = "01ARZ3NDEKTSV4RRFFQ69G5FAV"
        val lineUlid = "01ARZ3NDEKTSV4RRFFQ69G5FB1"
        val customerUlid = "01ARZ3NDEKTSV4RRFFQ69G5FC1"

        val localLines = if (hasLocalLines) {
            listOf(BasketItem(SampleCatalog.initialProducts.first().copy(nameEn = "Local item"), 1))
        } else emptyList()
        val invoice = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = invoiceUlid,
            invoiceNumber = 99,
            timestamp = "2026-11-19 10:30",
            items = localLines,
            subtotalExact = BigDecimal("135.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("135.00"),
            cashReceivedExact = BigDecimal("135.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerId = customerUlid,
            customerNote = "Earlier label",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            serverInvoiceUlid = invoiceUlid,
            serverInvoiceNumber = "INV-2026-0099"
        )

        val detailLine = SalesInvoiceDetailLine(
            id = ServerUlid.parse(lineUlid),
            productId = null,
            productName = "Server Grade Olive Oil 1L",
            unit = "bottle",
            quantity = BigDecimal("3"),
            unitPrice = BigDecimal("45.00"),
            lineTotal = BigDecimal("135.00"),
            taxRate = BigDecimal.ZERO,
            discount = BigDecimal.ZERO
        )

        val liveDetail = LiveInvoiceRecord(
            id = invoiceUlid,
            invoiceNumber = "INV-2026-0099",
            status = "posted",
            paymentStatus = "PAID_CASH",
            customerId = customerUlid,
            customerName = "Al-Quds Mart",
            date = "2026-11-19",
            createdAt = "2026-11-19T10:30:00Z",
            subtotalExact = BigDecimal("135.00"),
            discountExact = BigDecimal.ZERO,
            taxExact = BigDecimal.ZERO,
            totalExact = BigDecimal("135.00"),
            paidExact = BigDecimal("135.00"),
            remainingDebitExact = BigDecimal.ZERO,
            currency = "USD",
            currencyMinorUnits = 2,
            lines = listOf(detailLine),
            serverInvoiceUlid = invoiceUlid
        )

        val session = UserSession(
            id = "usr_cashier_1",
            name = "Cashier",
            username = "cashier",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false, permissions = setOf("sales.invoice.view")
        )

        val state = TraderUiState(
            currentSession = session,
            customers = listOf(Customer(customerUlid, "اسم جديد", "Current directory label")),
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = liveDetail,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    canExportReceipt = { true },
                    verifyReceiptExport = { true },
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // Historical document banner must be shown (no completion celebration)
        composeTestRule.onNodeWithTag("receipt_historical_banner").assertIsDisplayed()

        // Server snapshot line item and quantity
        composeTestRule.onNodeWithText("Server Grade Olive Oil 1L").assertIsDisplayed()
        composeTestRule.onNodeWithText("\u2066× 3\u2069").assertIsDisplayed()

        composeTestRule.onNodeWithText("Customer: Al-Quds Mart").assertExists()
        composeTestRule.onNodeWithText("Local item", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Current directory label", substring = true).assertDoesNotExist()

        // Dominant net total with server currency
        composeTestRule.onAllNodesWithText("135", substring = true)[0].assertIsDisplayed()
        composeTestRule.onAllNodesWithText("USD", substring = true)[0].assertIsDisplayed()

        // A settled server invoice can include several payment methods.
        composeTestRule.onNodeWithText("Paid in Full").assertIsDisplayed()
        composeTestRule.onNodeWithText("Paid Cash", substring = true).assertDoesNotExist()
        if (!hasLocalLines) return
        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.onNodeWithText("1. Server Grade Olive Oil 1L").assertExists()
        composeTestRule.onNodeWithText("Al-Quds Mart").assertExists()
        composeTestRule.onNodeWithText("Earlier label", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val text = app.getSystemService(android.content.ClipboardManager::class.java)!!
            .primaryClip!!.getItemAt(0).text.toString()
        assertTrue(text.contains("Customer: Al-Quds Mart"))
        assertTrue(text.contains("1. Server Grade Olive Oil 1L"))
        assertTrue(text.contains("INV-2026-0099"))
        assertTrue(text.contains("135.00 USD"))
        assertTrue(!text.contains("Local item") && !text.contains("Earlier label"))
        composeTestRule.onNodeWithTag("share_receipt_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val chooser = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        val send = chooser.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!
        assertEquals(text, send.getStringExtra(android.content.Intent.EXTRA_TEXT))
        composeTestRule.onNodeWithText("Document text prepared for sharing (INV-2026-0099)").assertExists()
        composeTestRule.onNodeWithText("Pending Sync").assertDoesNotExist()
        composeTestRule.onNodeWithText("Provisional receipt awaiting sale confirmation").assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_sales_return_preview_button").assertDoesNotExist()
    }

    // -------------------------------------------------------------------------
    // 4. On-Credit Invoice Settlement Truth
    // -------------------------------------------------------------------------

    @Test
    fun receiptScreen_onCreditInvoice_rendersUnpaidStatusAndRemainingDebitTruth() {
        val invoiceUlid = "01ARZ3NDEKTSV4RRFFQ69G5FAV"
        val lineUlid = "01ARZ3NDEKTSV4RRFFQ69G5FB1"
        val customerUlid = "01ARZ3NDEKTSV4RRFFQ69G5FC1"

        val invoice = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = invoiceUlid,
            invoiceNumber = 100,
            timestamp = "2026-11-19 11:00",
            items = emptyList(),
            subtotalExact = BigDecimal("135.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("135.00"),
            cashReceivedExact = BigDecimal.ZERO,
            changeReturnedExact = BigDecimal.ZERO,
            customerId = customerUlid,
            customerNote = "",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = false,
            remainingDebitExact = BigDecimal("135.00"),
            serverInvoiceUlid = invoiceUlid,
            serverInvoiceNumber = "INV-2026-0100"
        )

        val detailLine = SalesInvoiceDetailLine(
            id = ServerUlid.parse(lineUlid),
            productId = null,
            productName = "Raw Pine Nuts 500g",
            unit = "pack",
            quantity = BigDecimal("1"),
            unitPrice = BigDecimal("135.00"),
            lineTotal = BigDecimal("135.00"),
            taxRate = BigDecimal.ZERO,
            discount = BigDecimal.ZERO
        )

        val liveDetail = LiveInvoiceRecord(
            id = invoiceUlid,
            invoiceNumber = "INV-2026-0100",
            status = "posted",
            paymentStatus = "ON_CREDIT",
            customerId = customerUlid,
            customerName = "Al-Quds Mart",
            date = "2026-11-19",
            createdAt = "2026-11-19T11:00:00Z",
            subtotalExact = BigDecimal("135.00"),
            discountExact = BigDecimal.ZERO,
            taxExact = BigDecimal.ZERO,
            totalExact = BigDecimal("135.00"),
            paidExact = BigDecimal.ZERO,
            remainingDebitExact = BigDecimal("135.00"),
            currency = "USD",
            currencyMinorUnits = 2,
            lines = listOf(detailLine),
            serverInvoiceUlid = invoiceUlid
        )

        val session = UserSession(
            id = "usr_cashier_1",
            name = "Cashier",
            username = "cashier",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = liveDetail,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // On Credit badge must be displayed
        composeTestRule.onNodeWithText("On Credit", substring = true).assertIsDisplayed()

        // Debited to Customer breakdown
        composeTestRule.onNodeWithText("Debited to Customer", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Net Invoice Total", substring = true).assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 5. Pending Sync Badge Honesty
    // -------------------------------------------------------------------------

    @Test
    fun receiptScreen_unconfirmedLocalReceipt_rendersPendingSyncBadge() {
        val invoice = InvoiceRecord(
            id = "inv_local_pending_1",
            invoiceNumber = 101,
            timestamp = "2026-11-19 11:30",
            items = emptyList(),
            subtotalExact = BigDecimal("75.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("75.00"),
            cashReceivedExact = BigDecimal("75.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerId = null,
            customerNote = "",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            serverInvoiceUlid = null,
            outboxStatus = null
        )

        val session = UserSession(
            id = "usr_cashier_1",
            name = "Cashier",
            username = "cashier",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // No queue record means delivery is unknown. Never promise a send.
        composeTestRule.onNodeWithText("Provisional receipt awaiting sale confirmation").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sale status unavailable").assertIsDisplayed()
        composeTestRule.onNodeWithText("Paid Cash", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_sales_return_preview_button").assertDoesNotExist()
    }

    // -------------------------------------------------------------------------
    // 6. Invoices History Load More Action & Pagination Honesty
    // -------------------------------------------------------------------------

    @Test
    fun invoicesHistoryScreen_rendersLoadMoreButton_andHandlesClick() {
        val session = UserSession(
            id = "usr_mgr_1",
            name = "Manager",
            username = "manager",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            permissions = setOf("sales.invoice.view"),
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            invoices = emptyList(),
            liveInvoicesHasMore = true,
            readStatus = mapOf(com.example.model.TraderScreen.INVOICES_HISTORY to com.example.viewmodel.ReadStatus.READY),
            language = AppLanguage.EN
        )

        var loadMoreClicked = false

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                InvoicesHistoryScreen(
                    state = state,
                    onOpenInvoice = {},
                    onStartNewSale = {},
                    onLoadMore = { loadMoreClicked = true }
                )
            }
        }

        // Accessible Load More Icon Button must be displayed with 48dp touch target and respond to click
        composeTestRule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0].performScrollToNode(hasTestTag("invoice_history_load_more_button"))
        composeTestRule.onNodeWithTag("invoice_history_load_more_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("invoice_history_load_more_button").performClick()
        assertTrue(loadMoreClicked)
    }

    // -------------------------------------------------------------------------
    // 7. Customer Statement Separate Currencies & Real DTO Fields
    // -------------------------------------------------------------------------

    @Test
    fun customerStatement_rendersSeparateCurrencies_andHonorsRealFields() {
        val customerId = "01ARZ3NDEKTSV4RRFFQ69G5FC1"
        val customer = Customer(
            id = customerId,
            nameAr = "شركة الأمل للتجارة",
            nameEn = "Al-Amal Trading Co",
            phone = "0599000000"
        )

        val usdAging = CustomerStatementAging(
            current = BigDecimal("350.00"),
            days1To30 = BigDecimal.ZERO,
            days31To60 = BigDecimal.ZERO,
            days61To90 = BigDecimal.ZERO,
            days90Plus = BigDecimal.ZERO,
            total = BigDecimal("350.00")
        )

        val usdEntry = CustomerStatementEntry(
            date = "2026-11-18",
            type = "invoice",
            number = "INV-2026-0044",
            reference = "REF-9901",
            description = "Wholesale pantry goods",
            debit = BigDecimal("300.00"),
            credit = BigDecimal.ZERO,
            balance = BigDecimal("350.00")
        )

        val usdSummary = CustomerStatementCurrencySummary(
            currency = "USD",
            openingBalance = BigDecimal("50.00"),
            closingBalance = BigDecimal("350.00"),
            totalDebits = BigDecimal("300.00"),
            totalCredits = BigDecimal.ZERO,
            entries = listOf(usdEntry),
            aging = usdAging
        )

        val jodAging = CustomerStatementAging(
            current = BigDecimal("120.00"),
            days1To30 = BigDecimal.ZERO,
            days31To60 = BigDecimal.ZERO,
            days61To90 = BigDecimal.ZERO,
            days90Plus = BigDecimal.ZERO,
            total = BigDecimal("120.00")
        )

        val jodSummary = CustomerStatementCurrencySummary(
            currency = "JOD",
            openingBalance = BigDecimal.ZERO,
            closingBalance = BigDecimal("120.00"),
            totalDebits = BigDecimal("120.00"),
            totalCredits = BigDecimal.ZERO,
            entries = emptyList(),
            aging = jodAging
        )

        val statement = LiveCustomerStatement(
            customerId = customerId,
            customerName = "Al-Amal Trading Co",
            fromDate = "2026-11-01",
            toDate = "2026-11-19",
            currencies = mapOf("USD" to usdSummary, "JOD" to jodSummary)
        )

        val session = UserSession(
            id = "usr_mgr_1",
            name = "Manager",
            username = "manager",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false,
            permissions = setOf("customers.view", "sales.statement.view")
        )

        val state = TraderUiState(
            currentSession = session,
            customers = listOf(customer),
            selectedCustomerForDetail = customer,
            selectedCustomerStatement = statement,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CustomerDetailScreen(
                    state = state,
                    onBack = {},
                    onOpenPaymentDialog = {},
                    onStartSaleForCustomer = {}
                )
            }
        }

        // Multi-currency: Separate card per currency
        composeTestRule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0].performScrollToNode(hasTestTag("customer_currency_statement_USD"))
        composeTestRule.onNodeWithTag("customer_currency_statement_USD").assertIsDisplayed()
        composeTestRule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0].performScrollToNode(hasTestTag("customer_currency_statement_JOD"))
        composeTestRule.onNodeWithTag("customer_currency_statement_JOD").assertIsDisplayed()

        // Entry number from real DTO field
        composeTestRule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0].performScrollToNode(hasText("INV-2026-0044", substring = true))
        composeTestRule.onNodeWithText("INV-2026-0044", substring = true).assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 8. Stale Customer Selection Clears Immediately and Shows Loading
    // -------------------------------------------------------------------------

    @Test
    fun customerDetailScreen_staleCustomerSelection_clearsStatementImmediatelyAndShowsLoading() {
        val customerA = Customer(id = "01ARZ3NDEKTSV4RRFFQ69G5FC1", nameAr = "عميل أ", nameEn = "Customer A")
        val customerB = Customer(id = "01ARZ3NDEKTSV4RRFFQ69G5FC2", nameAr = "عميل ب", nameEn = "Customer B")

        val aging = CustomerStatementAging(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)
        val staleStatement = LiveCustomerStatement(
            customerId = customerA.id,
            customerName = "Customer A",
            fromDate = null,
            toDate = null,
            currencies = mapOf("USD" to CustomerStatementCurrencySummary("USD", BigDecimal.ZERO, BigDecimal("500.00"), BigDecimal.ZERO, BigDecimal.ZERO, emptyList(), aging))
        )

        val session = UserSession(
            id = "usr_mgr_1",
            name = "Manager",
            username = "manager",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false,
            permissions = setOf("customers.view", "sales.statement.view")
        )

        // Customer B is selected, but statement in state is stale from Customer A
        val state = TraderUiState(
            currentSession = session,
            customers = listOf(customerA, customerB),
            selectedCustomerForDetail = customerB,
            selectedCustomerStatement = staleStatement,
            isLoadingCustomerStatement = true,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CustomerDetailScreen(
                    state = state,
                    onBack = {},
                    onOpenPaymentDialog = {},
                    onStartSaleForCustomer = {}
                )
            }
        }

        // Loading indicator must be displayed; stale USD statement from Customer A must NOT be rendered
        composeTestRule.onNodeWithTag("customer_statement_loading").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customer_currency_statement_USD").assertDoesNotExist()

        // ViewModel test: selectCustomerForDetail resets statement to null immediately
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.selectCustomerForDetail(customerA)
        assertNull("Stale statement must be null on select", vm.uiState.value.selectedCustomerStatement)
        assertEquals(customerA.id, vm.uiState.value.selectedCustomerForDetail?.id)
    }

    // -------------------------------------------------------------------------
    // 9. Product History Fractional Quantities
    // -------------------------------------------------------------------------

    @Test
    fun productHistory_rendersFractionalQuantities() {
        val productId = "01ARZ3NDEKTSV4RRFFQ69G5FD1"
        val movementId = "01ARZ3NDEKTSV4RRFFQ69G5FD2"

        val product = Product(
            id = productId,
            nameAr = "طحين بلدي سائب",
            nameEn = "Bulk Flour",
            category = ProductCategory.PANTRY,
            barcode = "1234567890123",
            priceIls = 15.0,
            costIls = 10.0,
            unitAr = "كغم",
            unitEn = "kg",
            stockCount = 100,
            accentHex = 0xFF4CAF50
        )

        val movement = StockMovementItem(
            id = ServerUlid.parse(movementId),
            movementType = "sale",
            delta = BigDecimal("-2.5"),
            date = "2026-11-19",
            reason = "Customer Retail Sale",
            resultingStock = BigDecimal("97.5")
        )

        val history = LiveStockMovementHistory(
            productId = productId,
            movements = listOf(movement)
        )

        val session = UserSession(
            id = "usr_mgr_1",
            name = "Manager",
            username = "manager",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            products = listOf(product),
            selectedProductForDetail = product,
            selectedProductHistory = history,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ProductDetailScreen(
                    state = state,
                    onBack = {},
                    onUpdatePrice = { _, _, _ -> },
                    onAdjustStock = { _, _, _ -> }
                )
            }
        }

        // Movement item rendered with exact fractional quantities
        composeTestRule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0].performScrollToNode(hasTestTag("stock_movement_$movementId"))
        composeTestRule.onNodeWithTag("stock_movement_$movementId").assertIsDisplayed()
        composeTestRule.onNodeWithText("-2.5", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("97.5", substring = true).assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 10. Stale Product Selection Clears Immediately and Shows Loading
    // -------------------------------------------------------------------------

    @Test
    fun productDetailScreen_staleProductSelection_clearsHistoryImmediatelyAndShowsLoading() {
        val productA = Product(
            id = "01ARZ3NDEKTSV4RRFFQ69G5FD1",
            nameAr = "صنف أ",
            nameEn = "Product A",
            category = ProductCategory.PANTRY,
            barcode = "1111111111111",
            priceIls = 10.0,
            costIls = 6.0,
            unitAr = "قطعة",
            unitEn = "pcs",
            stockCount = 50,
            accentHex = 0xFF4CAF50
        )
        val productB = Product(
            id = "01ARZ3NDEKTSV4RRFFQ69G5FD2",
            nameAr = "صنف ب",
            nameEn = "Product B",
            category = ProductCategory.PANTRY,
            barcode = "2222222222222",
            priceIls = 20.0,
            costIls = 12.0,
            unitAr = "قطعة",
            unitEn = "pcs",
            stockCount = 30,
            accentHex = 0xFF2196F3
        )

        val staleMovement = StockMovementItem(
            id = ServerUlid.parse("01ARZ3NDEKTSV4RRFFQ69G5FD3"),
            movementType = "sale",
            delta = BigDecimal("-1"),
            date = "2026-11-19",
            reason = "Sale",
            resultingStock = BigDecimal("49")
        )
        val staleHistory = LiveStockMovementHistory(
            productId = productA.id,
            movements = listOf(staleMovement)
        )

        val session = UserSession(
            id = "usr_mgr_1",
            name = "Manager",
            username = "manager",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false
        )

        // Product B selected, but history belongs to Product A
        val state = TraderUiState(
            currentSession = session,
            products = listOf(productA, productB),
            selectedProductForDetail = productB,
            selectedProductHistory = staleHistory,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ProductDetailScreen(
                    state = state,
                    onBack = {},
                    onUpdatePrice = { _, _, _ -> },
                    onAdjustStock = { _, _, _ -> }
                )
            }
        }

        // Loading indicator must be displayed; stale movement from Product A must NOT be rendered
        composeTestRule.onAllNodes(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))[0].performScrollToNode(hasTestTag("product_stock_history_loading"))
        composeTestRule.onNodeWithTag("product_stock_history_loading").assertIsDisplayed()
        composeTestRule.onNodeWithTag("stock_movement_01ARZ3NDEKTSV4RRFFQ69G5FD3").assertDoesNotExist()

        // ViewModel test: selectProductForDetail resets history to null immediately
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.selectProductForDetail(productA)
        assertNull("Stale product history must be null on select", vm.uiState.value.selectedProductHistory)
        assertEquals(productA.id, vm.uiState.value.selectedProductForDetail?.id)
    }

    // -------------------------------------------------------------------------
    // 11. Financial Reports Read-Only Mode & Concealed Shift Close
    // -------------------------------------------------------------------------

    @Test
    fun missingSalesOrPayablesAreNeverInferredFromShiftCashOrLocalSampleData() {
        val session = TraderUiState().currentSession.copy(isDemoSession = false,
            permissions = setOf("reports.financial.view", "customers.view"))
        val home = LiveHomeMetrics("2026-12-20", null, null, null, null, BigDecimal("88.75"), null, emptyList(),
            HomeBusinessInfo("محل", "Shop", "", "", "", "", "JOD", 3))
        val state = TraderUiState(language = AppLanguage.EN, currentSession = session,
            liveHomeMetrics = home, liveShiftSummary = null, liveTreasurySummary = null,
            readStatus = mapOf(com.example.model.TraderScreen.FINANCIAL_REPORTS to com.example.viewmodel.ReadStatus.READY))
        composeTestRule.setContent { SmallTraderTheme { FinancialReportsScreen(state) } }
        composeTestRule.onNodeWithTag("reports_customer_receivables").assertTextContains("88.75 JOD", substring = true)
        composeTestRule.onNodeWithTag("reports_net_position").assertDoesNotExist()
        composeTestRule.onNodeWithText("0.00", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("shallow_treasury_reports_card").assertDoesNotExist()
        composeTestRule.onNodeWithText("Shift Status: Open", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w393dp-h1000dp-xxhdpi")
    fun missingDrawerDoesNotInventActivityOrBlockAnExistingCount() {
        val zero = BigDecimal("0.00")
        val missing = LiveShiftSummary("2026-12-20", "USD", 2, null, zero, zero, zero, zero, null, 3)
        val id = ServerUlid.parse("01ARZ3NDEKTSV4RRFFQ69G5FC1")
        val saved = ShiftCloseResponse(id, id, missing.shiftDate, "USD", 2, BigDecimal.TEN, BigDecimal.TEN, zero, "EXACT")
        val initial = TraderUiState(
            currentSession = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("reports.financial.view")),
            readStatus = mapOf(com.example.model.TraderScreen.FINANCIAL_REPORTS to com.example.viewmodel.ReadStatus.READY)
        )
        val state = mutableStateOf(initial)
        var checks = 0
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                FinancialReportsScreen(state.value, onOpenShiftCloseDialog = { if (it) checks++ })
            }
        }
        for (lang in AppLanguage.entries) {
            val unavailable = lang.tr("تعذّر عرض حركة الصندوق", "Cash activity unavailable")
            val check = lang.tr("تحقّق من العدّ", "Check count")
            val base = initial.copy(language = lang, liveShiftSummary = missing)
            for (summary in listOf(null, missing)) {
                composeTestRule.runOnIdle { state.value = base.copy(liveShiftSummary = summary) }
                composeTestRule.onNodeWithText(unavailable, substring = true).assertExists()
                composeTestRule.onNodeWithText("0.00 USD", substring = true).assertDoesNotExist()
                composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertDoesNotExist()
                composeTestRule.runOnIdle { state.value = state.value.copy(isShiftCloseRecovering = true) }
                composeTestRule.onNodeWithText(check).performClick()
            }
            composeTestRule.runOnIdle { state.value = base.copy(shiftCloseSuccessSnapshot = saved) }
            composeTestRule.onNodeWithText("10.00 USD", substring = true).assertExists()
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertDoesNotExist()
            composeTestRule.runOnIdle { state.value = base.copy(shiftCloseSuccessSnapshot = saved, liveShiftSummary = null) }
            composeTestRule.onNodeWithTag("shift_cash_variance_text").assertDoesNotExist()
            composeTestRule.onNodeWithText("10.00 USD", substring = true).assertDoesNotExist()
            for (recovering in listOf(false, true)) {
                composeTestRule.runOnIdle {
                    state.value = base.copy(shiftCloseSuccessSnapshot = saved, isShiftCloseRecovering = recovering,
                        reportAccessDenied = true)
                }
                composeTestRule.onNodeWithText(lang.tr("لا تملك صلاحية عرض تقارير المال.",
                    "You don’t have access to financial reports.")).assertExists()
                composeTestRule.onNodeWithTag("live_shift_close_card").assertDoesNotExist()
                composeTestRule.onNodeWithText(unavailable, substring = true).assertDoesNotExist()
            }
            composeTestRule.runOnIdle { state.value = base.copy(liveShiftSummary = missing.copy(openingFloat = zero, expectedCash = zero)) }
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertDoesNotExist()
            val bound = MerchantReadAdapter.toLiveShiftSummary(
                com.example.data.mobile.merchantread.ShiftSummaryReportResponse.fromStrictJson(
                    com.example.data.mobile.contract.StrictJsonParser.parseObject("""{
                        "company_id":"${id.value}","approved_cash_account_id":"${id.value}","shift_date":"${missing.shiftDate}",
                        "currency":"USD","currency_minor_units":2,"opening_float":"0.00","cash_sales":"0.00",
                        "cash_collections":"0.00","cash_disbursements":"0.00","operating_expenses":"0.00",
                        "expected_cash":"0.00","sales_count":3
                    }""")
                )
            )
            composeTestRule.runOnIdle { state.value = base.copy(liveShiftSummary = bound) }
            composeTestRule.onNodeWithText(unavailable, substring = true).assertDoesNotExist()
            assertEquals(6, composeTestRule.onAllNodesWithText("⁦0.00 USD⁩").fetchSemanticsNodes().size)
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertExists()
            composeTestRule.runOnIdle { state.value = base.copy(liveShiftSummary = missing.copy(cashCollections = BigDecimal("7.25"))) }
            composeTestRule.onNodeWithText(lang.tr("الرصيد الدفتري غير متاح.", "Book balance unavailable.")).assertExists()
            composeTestRule.onNodeWithText("⁦7.25 USD⁩").assertExists()
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertDoesNotExist()
        }
        assertEquals(4, checks)
    }

    @Test
    @Config(qualifiers = "w393dp-h1000dp-xxhdpi")
    fun treasuryShowsOnlyActiveCashAndBankRowsWithBaseTotalsInBothLanguages() {
        fun id(suffix: Char) = ServerUlid.parse("01ARZ3NDEKTSV4RRFFQ69G5FC$suffix")
        val cash = TreasuryAccountItem(id('1'), "Till", "cash", "ILS", "ILS", BigDecimal("100.00"),
            BigDecimal("100.00"), true, true, null)
        val bank = TreasuryAccountItem(id('2'), "Bank", "bank", "USD", "ILS", BigDecimal("37.50"),
            BigDecimal("10.00"), true, true, "Bank")
        val oldCash = cash.copy(publicId = id('3'), name = "Old till", balanceBase = BigDecimal("40.00"), isActive = false)
        val oldBank = bank.copy(publicId = id('4'), name = "Old bank", balanceBase = BigDecimal("55.00"), isActive = false)
        fun summary(active: Boolean) = MerchantReadAdapter.toLiveTreasurySummary(TreasuryReportResponse(id('5'),
            if (active) listOf(oldCash, cash) else listOf(oldCash), if (active) listOf(bank, oldBank) else listOf(oldBank)))
        val mixed = summary(true)
        assertEquals(BigDecimal("100.00"), mixed.totalCashBase)
        assertEquals(BigDecimal("37.50"), mixed.totalBankBase)
        val state = mutableStateOf(TraderUiState(
            currentSession = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("reports.financial.view")),
            liveTreasurySummary = mixed))
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) { FinancialReportsScreen(state.value) }
        }
        for (lang in AppLanguage.entries) {
            val cashTotal = lang.tr("إجمالي الصناديق النشطة", "Active cash accounts total")
            val bankTotal = lang.tr("إجمالي الحسابات البنكية النشطة", "Active bank accounts total")
            composeTestRule.runOnIdle { state.value = state.value.copy(language = lang, liveTreasurySummary = mixed) }
            for (label in listOf(cashTotal, bankTotal, "Till", "Bank", "⁦10.00 USD⁩", "⁦37.50 ₪⁩")) {
                composeTestRule.onNodeWithText(label).assertExists()
            }
            assertEquals(2, composeTestRule.onAllNodesWithText("⁦100.00 ₪⁩").fetchSemanticsNodes().size)
            composeTestRule.onNodeWithText("Old", substring = true).assertDoesNotExist()
            composeTestRule.runOnIdle { state.value = state.value.copy(liveTreasurySummary = summary(false)) }
            composeTestRule.onNodeWithText(lang.tr("لا توجد صناديق أو حسابات بنكية نشطة.", "No active cash or bank accounts.")).assertExists()
            for (label in listOf("Old", cashTotal, bankTotal, "0.00 ₪")) {
                composeTestRule.onNodeWithText(label, substring = true).assertDoesNotExist()
            }
        }
    }

    @Test
    fun financialReports_liveMode_rendersTypedReadOnlyData_andHidesShiftCloseButton() {
        val shiftSummary = LiveShiftSummary(
            shiftDate = "2026-11-19",
            currency = "USD",
            currencyMinorUnits = 2,
            openingFloat = BigDecimal("200.00"),
            cashSales = BigDecimal("1500.00"),
            cashCollections = BigDecimal("350.00"),
            cashDisbursements = BigDecimal("100.00"),
            operatingExpenses = BigDecimal("50.00"),
            expectedCash = BigDecimal("1900.00"),
            salesCount = 14
        )

        val treasurySummary = LiveTreasurySummary(
            cashAccounts = listOf(
                TreasuryAccountItem(
                    publicId = ServerUlid.parse("01ARZ3NDEKTSV4RRFFQ69G5FC1"),
                    name = "Main POS Drawer",
                    accountType = "CASH",
                    currencyCode = "USD",
                    baseCurrencyCode = "USD",
                    balanceBase = BigDecimal("1900.00"),
                    balanceCurrency = BigDecimal("1900.00"),
                    currencyBalanceAvailable = true,
                    isActive = true,
                    bankName = null
                )
            ),
            bankAccounts = emptyList(),
            totalCashBase = BigDecimal("1900.00"),
            totalBankBase = BigDecimal.ZERO
        )

        val session = UserSession(
            id = "usr_owner_1",
            name = "Owner",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false
        )

        val state = TraderUiState(
            currentSession = session,
            liveShiftSummary = shiftSummary,
            liveTreasurySummary = treasurySummary,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                FinancialReportsScreen(
                    state = state,
                    onUpdateOpeningCash = {},
                    onUpdateCountedCashText = {},
                    onToggleShiftClose = {}
                )
            }
        }

        // Live mode must conceal local shift closing action
        composeTestRule.onNodeWithTag("toggle_shift_close_button").assertDoesNotExist()

        // Reports screen rendered
        composeTestRule.onNodeWithTag("financial_reports_screen").assertIsDisplayed()

        // Expected cash displays server amount in typed currency
        composeTestRule.onAllNodesWithText("1,900.00 USD", substring = true)[0].assertIsDisplayed()
    }

    // -------------------------------------------------------------------------
    // 12. Frozen Transaction Currency, Exact 2dp Human Presentation, Print/Share,
    //     and Unavailable Legacy Currency / Unavailable Local Tender Honesty
    // -------------------------------------------------------------------------

    @Test
    fun receiptScreen_pendingJodSale_rendersJodAt2dpWithChangedTenantCurrency_andNeverAssumesShekel() {
        val product = Product(
            id = "01ARZ3NDEKTSV4RRFFQ69G5JE1",
            nameAr = "قهوة أردنية",
            nameEn = "Jordanian Coffee",
            category = ProductCategory.PANTRY,
            barcode = "625100000001",
            priceExact = BigDecimal("9.83"),
            unitAr = "علبة",
            unitEn = "pack",
            stockCount = 20,
            accentHex = 0xFF2E7D32,
            saleCurrencyMinorUnits = 3
        )
        val item = BasketItem(
            product = product,
            quantity = BigDecimal.ONE,
            unitPriceExact = BigDecimal("9.83"),
            taxRateId = null,
            taxRateExact = BigDecimal.ZERO,
            isTaxInclusive = false
        )
        val invoice = InvoiceRecord(
            id = "pending-jod-event-1",
            invoiceNumber = 0,
            timestamp = "2026-11-25T10:15:00Z",
            items = listOf(item),
            subtotalExact = BigDecimal("9.83"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("9.83"),
            cashReceivedExact = BigDecimal("9.83"),
            changeReturnedExact = BigDecimal.ZERO,
            customerId = null,
            customerNote = "Walk-in",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            clientEventId = "pending-jod-event-1",
            outboxStatus = "PENDING",
            hasLocalTenderDetails = true,
            localReceiptNumber = "LOCAL-JOD-1",
            currency = "JOD",
            currencyMinorUnits = 3,
            taxExact = BigDecimal.ZERO
        )
        val session = UserSession(
            id = "usr_cashier_jod",
            name = "Ahmad",
            username = "ahmad",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع",
            branchNameEn = "Main",
            isDemoSession = false
        )
        // Current tenant business currency intentionally differs (ILS) to prove historic receipt uses frozen JOD.
        val state = TraderUiState(
            currentSession = session,
            businessInfo = BusinessInfo(defaultCurrency = "ILS", defaultCurrencyMinorUnits = 2),
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", "unchanged"))
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    canExportReceipt = { true },
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Saved on this device, waiting to send").assertIsDisplayed()
        composeTestRule.onNodeWithText("Provisional receipt awaiting sale confirmation").assertIsDisplayed()
        composeTestRule.onNodeWithText("LOCAL-JOD-1", substring = true).assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("9.83 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("ILS", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("thermal_receipt_paper").performScrollTo().assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("Amount (JOD)", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().isEmpty())

        val preview = com.example.ui.screens.ReviewedReceipt(invoice, null, state.businessInfo, state.language, false).text
        assertTrue(preview.contains("9.83 JOD"))
        assertFalse(preview.contains("₪") || preview.contains("ILS"))
        composeTestRule.onNodeWithTag("copy_receipt_text_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("share_receipt_button").assertIsNotEnabled()
        assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    fun receiptScreen_confirmedJodWithTaxDiscountAndSmallPositiveChange_rendersExact2dpAcrossScreenPrintAndShare() {
        val invoice = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S6789J",
            invoiceNumber = 204,
            timestamp = "2026-11-25 12:00",
            items = emptyList(),
            subtotalExact = BigDecimal("10.000"),
            discountExact = BigDecimal("0.500"),
            netTotalExact = BigDecimal("11.100"),
            cashReceivedExact = BigDecimal("11.110"),
            changeReturnedExact = BigDecimal("0.010"),
            customerId = null,
            customerNote = "Walk-in",
            cashierNameAr = "مالك",
            cashierNameEn = "Owner",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789J",
            serverInvoiceNumber = "INV-JOD-204",
            outboxStatus = "CONFIRMED",
            hasLocalTenderDetails = true,
            currency = "JOD",
            currencyMinorUnits = 3,
            taxExact = BigDecimal("1.600")
        )
        val liveDetail = LiveInvoiceRecord(
            id = "01JCV8X9M2NQW3TYZ4R5S6789J",
            invoiceNumber = "INV-JOD-204",
            status = "posted",
            paymentStatus = "PAID_CASH",
            customerId = "01JMB000000000000000000005",
            customerName = "Walk-in",
            date = "2026-11-25",
            createdAt = "2026-11-25T12:00:00Z",
            subtotalExact = BigDecimal("10.000"),
            discountExact = BigDecimal("0.500"),
            taxExact = BigDecimal("1.600"),
            totalExact = BigDecimal("11.100"),
            paidExact = BigDecimal("11.100"),
            remainingDebitExact = BigDecimal.ZERO,
            currency = "JOD",
            currencyMinorUnits = 3,
            lines = listOf(
                SalesInvoiceDetailLine(
                    id = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B"),
                    productId = ServerUlid.parse("01ARZ3NDEKTSV4RRFFQ69G5JE1"),
                    productName = "Jordanian Coffee",
                    unit = "pack",
                    quantity = BigDecimal("1.000000"),
                    unitPrice = BigDecimal("10.000"),
                    lineTotal = BigDecimal("10.000"),
                    taxRate = BigDecimal("16.00"),
                    discount = BigDecimal.ZERO
                )
            ),
            thermalReceipt = null,
            clientEventId = null,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789J",
            outboxStatus = "CONFIRMED"
        )
        val session = UserSession(
            id = "usr_owner_jod",
            name = "Owner",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الفرع",
            branchNameEn = "Main",
            isDemoSession = false, permissions = setOf("sales.invoice.view")
        )
        val state = TraderUiState(
            currentSession = session,
            businessInfo = BusinessInfo(defaultCurrency = "ILS", defaultCurrencyMinorUnits = 2),
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = liveDetail,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    canExportReceipt = { true },
                    verifyReceiptExport = { true },
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // Header, tax/discount/subtotal, tendered, and small positive 0.01 change all strictly 2dp JOD
        assertTrue(composeTestRule.onAllNodesWithText("11.10 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("1.60 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.50 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("11.11 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.01 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.010", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("thermal_receipt_paper").performScrollTo().assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("Amount (JOD)", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.01 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("10.00 JOD"))
        assertTrue(copied.contains("1.60 JOD"))
        assertTrue(copied.contains("-0.50 JOD"))
        assertTrue(copied.contains("11.10 JOD"))
        assertTrue(copied.contains("11.11 JOD"))
        assertTrue(copied.contains("0.01 JOD"))
        assertFalse(copied.contains("₪"))
        assertFalse(copied.contains("0.010"))
    }

    @Test
    fun receiptScreen_confirmedJodWithoutLocalTenderDetails_showsPaidInJod_andMarksTenderChangeUnavailable() {
        val invoice = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S6789K",
            invoiceNumber = 305,
            timestamp = "2026-11-25 13:15",
            items = emptyList(),
            subtotalExact = BigDecimal("9.83"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("9.83"),
            cashReceivedExact = BigDecimal("10.00"),
            changeReturnedExact = BigDecimal("0.17"),
            customerId = null,
            customerNote = "Walk-in",
            cashierNameAr = "سعيد",
            cashierNameEn = "Saeed",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789K",
            serverInvoiceNumber = "INV-JOD-305",
            outboxStatus = "CONFIRMED",
            hasLocalTenderDetails = false,
            currency = "JOD",
            currencyMinorUnits = 3,
            taxExact = BigDecimal.ZERO
        )
        val liveDetail = LiveInvoiceRecord(
            id = "01JCV8X9M2NQW3TYZ4R5S6789K",
            invoiceNumber = "INV-JOD-305",
            status = "posted",
            paymentStatus = "PAID_CASH",
            customerId = "01JMB000000000000000000005",
            customerName = "Walk-in",
            date = "2026-11-25",
            createdAt = "2026-11-25T13:15:00Z",
            subtotalExact = BigDecimal("9.83"),
            discountExact = BigDecimal.ZERO,
            taxExact = BigDecimal.ZERO,
            totalExact = BigDecimal("9.83"),
            paidExact = BigDecimal("9.83"),
            remainingDebitExact = BigDecimal.ZERO,
            currency = "JOD",
            currencyMinorUnits = 3,
            lines = emptyList(),
            thermalReceipt = null,
            clientEventId = null,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789K",
            outboxStatus = "CONFIRMED"
        )
        val session = UserSession(
            id = "usr_mgr_jod",
            name = "Manager",
            username = "mgr",
            role = UserRole.MANAGER,
            branchNameAr = "الفرع",
            branchNameEn = "Main",
            isDemoSession = false, permissions = setOf("sales.invoice.view")
        )
        val state = TraderUiState(
            currentSession = session,
            businessInfo = BusinessInfo(defaultCurrency = "ILS", defaultCurrencyMinorUnits = 2),
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = liveDetail,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    canExportReceipt = { true },
                    verifyReceiptExport = { true },
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // Settled Paid amount is shown in JOD; unavailable tender (10.00) & change (0.17) must NEVER be fabricated
        assertTrue(composeTestRule.onAllNodesWithText("9.83 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Unavailable", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("10.00", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.17", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("9.83 JOD"))
        assertTrue(copied.contains("Unavailable"))
        assertFalse(copied.contains("10.00"))
        assertFalse(copied.contains("0.17"))
        assertFalse(copied.contains("₪"))
    }

    @Test
    fun receiptScreen_missingLegacyCurrency_surfacesUnavailableCurrencyNeverAssumesShekel() {
        val invoice = InvoiceRecord(
            id = "legacy-missing-curr-1",
            invoiceNumber = 404,
            timestamp = "2026-11-20 09:00",
            items = emptyList(),
            subtotalExact = BigDecimal("75.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("75.00"),
            cashReceivedExact = BigDecimal("75.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Legacy Customer",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            currency = null
        )
        val state = TraderUiState(
            currentSession = UserSession(
                id = "usr_legacy",
                name = "Ahmad",
                username = "ahmad",
                role = UserRole.CASHIER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                isDemoSession = false
            ),
            businessInfo = BusinessInfo(defaultCurrency = "ILS", defaultCurrencyMinorUnits = 2),
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", "unchanged"))
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    canExportReceipt = { true },
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        assertTrue(composeTestRule.onAllNodesWithText("\u206675.00\u2069 (Currency unavailable)", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("ILS", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Amount (Currency unavailable)", substring = true).fetchSemanticsNodes().isNotEmpty())

        val preview = com.example.ui.screens.ReviewedReceipt(invoice, null, state.businessInfo, state.language, false).text
        assertTrue(preview.contains("75.00 (Currency unavailable)"))
        assertFalse(preview.contains("₪") || preview.contains("ILS"))
        composeTestRule.onNodeWithTag("copy_receipt_text_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("share_receipt_button").assertIsNotEnabled()
        assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    fun receiptScreen_ilsSale_rendersShekelAnd2dpAcrossScreenPrintAndShare() {
        val invoice = InvoiceRecord(
            id = "ils-witness-1",
            invoiceNumber = 1042,
            timestamp = "2026-11-25 11:45",
            items = emptyList(),
            subtotalExact = BigDecimal("50.50"),
            discountExact = BigDecimal("0.50"),
            netTotalExact = BigDecimal("50.00"),
            cashReceivedExact = BigDecimal("50.01"),
            changeReturnedExact = BigDecimal("0.01"),
            customerNote = "Walk-in",
            cashierNameAr = "أبو كريم",
            cashierNameEn = "Abu Kareem",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = true,
            currency = "ILS",
            currencyMinorUnits = 2,
            taxExact = BigDecimal.ZERO
        )
        val state = TraderUiState(
            currentSession = UserSession(
                id = "usr_demo",
                name = "Abu Kareem",
                username = "owner",
                role = UserRole.OWNER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                isDemoSession = true
            ),
            businessInfo = BusinessInfo(defaultCurrency = "USD", defaultCurrencyMinorUnits = 2),
            activeReceipt = invoice,
            invoices = listOf(invoice),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        assertTrue(composeTestRule.onAllNodesWithText("50.00 ₪", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("50.01 ₪", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.01 ₪", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("USD", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("50.50 ₪"))
        assertTrue(copied.contains("-0.50 ₪"))
        assertTrue(copied.contains("50.00 ₪"))
        assertTrue(copied.contains("50.01 ₪"))
        assertTrue(copied.contains("0.01 ₪"))
        assertFalse(copied.contains("USD"))
    }

    @Test
    fun viewModel_formatReceiptShareText_usesFrozenCurrencyAndGuardsUnavailableTenderAcrossChangedBusinessCurrency() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        // Default demo businessInfo has defaultCurrency = "ILS", proving formatReceiptShareText freezes receipt currency.
        val jodLocal = InvoiceRecord(
            id = "jod-share-local",
            invoiceNumber = 501,
            timestamp = "2026-11-25 14:00",
            items = emptyList(),
            subtotalExact = BigDecimal("8.470"),
            discountExact = BigDecimal("0.100"),
            netTotalExact = BigDecimal("9.830"),
            cashReceivedExact = BigDecimal("9.840"),
            changeReturnedExact = BigDecimal("0.010"),
            customerNote = "Amman Client",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = true,
            localReceiptNumber = "LOCAL-JOD-501",
            currency = "JOD",
            currencyMinorUnits = 3,
            taxExact = BigDecimal("1.460")
        )
        val jodShare = vm.formatReceiptShareText(jodLocal)
        assertTrue(jodShare.contains("LOCAL-JOD-501"))
        assertTrue(jodShare.contains("8.47 JOD"))
        assertTrue(jodShare.contains("1.46 JOD"))
        assertTrue(jodShare.contains("-0.10 JOD"))
        assertTrue(jodShare.contains("9.83 JOD"))
        assertTrue(jodShare.contains("9.84 JOD"))
        assertTrue(jodShare.contains("0.01 JOD"))
        assertFalse(jodShare.contains("₪"))
        assertFalse(jodShare.contains("ILS"))

        val jodNoLocalTender = jodLocal.copy(hasLocalTenderDetails = false)
        val serverOnlyShare = vm.formatReceiptShareText(jodNoLocalTender)
        assertTrue(serverOnlyShare.contains("9.83 JOD"))
        assertTrue(serverOnlyShare.contains("Unavailable") || serverOnlyShare.contains("غير متاح"))
        assertFalse(serverOnlyShare.contains("9.84"))
        assertFalse(serverOnlyShare.contains("0.01"))
        assertFalse(serverOnlyShare.contains("₪"))
    }

    @Test
    fun receiptScreen_settledNonCashCreditOrigin_rendersPaidInFullAcrossBannerCompactThermalCopyAndShare() {
        val settledCreditOrigin = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "inv-credit-settled-1",
            invoiceNumber = 601,
            timestamp = "2026-11-25 14:15",
            items = listOf(
                BasketItem(
                    product = Product(
                        id = "prod-1",
                        nameAr = "قهوة",
                        nameEn = "Coffee Beans",
                        category = ProductCategory.ALL,
                        barcode = "111",
                        priceExact = BigDecimal("50.00"),
                        unitAr = "كغ",
                        unitEn = "kg",
                        stockCount = 10,
                        accentHex = 0xFF2E7D32
                    ),
                    quantity = BigDecimal.ONE,
                    unitPriceExact = BigDecimal("50.00"),
                    precomputedLineTotalExact = BigDecimal("50.00")
                )
            ),
            subtotalExact = BigDecimal("50.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("50.00"),
            cashReceivedExact = BigDecimal.ZERO,
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "settled credit client",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = false,
            remainingDebitExact = BigDecimal("50.00"),
            hasLocalTenderDetails = true,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789Z",
            serverInvoiceNumber = "INV-601",
            currency = "JOD",
            currencyMinorUnits = 3
        )
        val liveSettled = LiveInvoiceRecord(
            id = "01JCV8X9M2NQW3TYZ4R5S6789Z",
            invoiceNumber = "INV-601",
            status = "posted",
            paymentStatus = "ON_CREDIT",
            customerId = "cust-1",
            customerName = "Amman Client",
            date = "2026-11-25",
            createdAt = "2026-11-25 14:15",
            subtotalExact = BigDecimal("50.00"),
            discountExact = BigDecimal.ZERO,
            taxExact = BigDecimal.ZERO,
            totalExact = BigDecimal("50.00"),
            paidExact = BigDecimal("50.00"),
            remainingDebitExact = BigDecimal.ZERO,
            currency = "JOD",
            currencyMinorUnits = 3,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789Z",
            outboxStatus = "CONFIRMED"
        )
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val state = TraderUiState(
            currentSession = UserSession(
                id = "usr_demo",
                name = "Ahmad",
                username = "owner",
                role = UserRole.OWNER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                isDemoSession = true
            ),
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            activeReceipt = settledCreditOrigin,
            invoices = listOf(settledCreditOrigin),
            selectedInvoiceDetail = liveSettled,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // Historical banner & compact card must render Paid in Full cleanly without Cash Tendered: 0.00
        assertTrue(composeTestRule.onAllNodesWithText("Paid in Full", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("50.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("\u20660.00 JOD\u2069", substring = false).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("On Credit", substring = true).fetchSemanticsNodes().isEmpty())

        // Expand thermal receipt card and verify non-cash Paid Sales Invoice badge + settlement rows
        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Paid Sales Invoice", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Credit Sales Invoice", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Unpaid — On Customer Account", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("\u20660.00 JOD\u2069", substring = false).fetchSemanticsNodes().isEmpty())

        // Copy & share text coherence
        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("Paid Sales Invoice"))
        assertTrue(copied.contains("Paid: 50.00 JOD"))
        assertFalse(copied.contains("Credit Sales Invoice"))
        assertFalse(copied.contains("Cash Tendered: 0.00 JOD"))
        assertFalse(copied.contains("Cash Tendered at Issue:"))
        assertFalse(copied.contains("Change Returned at Issue:"))

        vm.toggleLanguage()
        val share = vm.formatReceiptShareText(settledCreditOrigin, overrideDetail = liveSettled)
        assertTrue(share.contains("Paid Sales Invoice"))
        assertTrue(share.contains("Paid in Full"))
        assertTrue(share.contains("Paid: 50.00 JOD"))
        assertFalse(share.contains("Paid in Full (Cash)"))
        assertFalse(share.contains("Cash Sales Invoice"))
        assertFalse(share.contains("Credit Sales Invoice"))
        assertFalse(share.contains("Unpaid — On Customer Account"))
        assertFalse(share.contains("Cash Tendered: 0.00 JOD"))
        assertFalse(share.contains("Cash Tendered at Issue:"))
        assertFalse(share.contains("Change Returned at Issue:"))
    }

    @Test
    fun receiptScreen_partialPayment_and_unpaidStates_renderCoherentlyAcrossCardsAndShare() {
        val partial = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "inv-partial-602",
            invoiceNumber = 602,
            timestamp = "2026-11-25 14:30",
            items = emptyList(),
            subtotalExact = BigDecimal("50.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("50.00"),
            cashReceivedExact = BigDecimal("20.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Partial Buyer",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = false,
            remainingDebitExact = BigDecimal("30.00"),
            hasLocalTenderDetails = true,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789P",
            serverInvoiceNumber = "INV-602",
            currency = "JOD",
            currencyMinorUnits = 3
        )
        val livePartial = LiveInvoiceRecord(
            id = "01JCV8X9M2NQW3TYZ4R5S6789P",
            invoiceNumber = "INV-602",
            status = "posted",
            paymentStatus = "PARTIAL",
            customerId = "cust-1",
            customerName = "Partial Buyer",
            date = "2026-11-25",
            createdAt = "2026-11-25 14:30",
            subtotalExact = BigDecimal("50.00"),
            discountExact = BigDecimal.ZERO,
            taxExact = BigDecimal.ZERO,
            totalExact = BigDecimal("50.00"),
            paidExact = BigDecimal("20.00"),
            remainingDebitExact = BigDecimal("30.00"),
            currency = "JOD",
            currencyMinorUnits = 3,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789P",
            outboxStatus = "CONFIRMED"
        )
        val state = TraderUiState(
            currentSession = UserSession(
                id = "usr_demo",
                name = "Ahmad",
                username = "owner",
                role = UserRole.OWNER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                isDemoSession = true
            ),
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            activeReceipt = partial,
            invoices = listOf(partial),
            selectedInvoiceDetail = livePartial,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        assertTrue(composeTestRule.onAllNodesWithText("Partial Payment", substring = true).fetchSemanticsNodes().isNotEmpty())
        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Partial Payment & Credit", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("30.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())

        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val partialCopied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(partialCopied.contains("Partial-Payment Sales Invoice"))
        assertTrue(partialCopied.contains("20.00 JOD"))
        assertTrue(partialCopied.contains("30.00 JOD"))

        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.toggleLanguage()
        val partialShare = vm.formatReceiptShareText(partial)
        assertTrue(partialShare.contains("Partial-Payment Sales Invoice"))
        assertTrue(partialShare.contains("20.00 JOD"))
        assertTrue(partialShare.contains("30.00 JOD"))

        val unpaid = partial.copy(
            id = "inv-unpaid-603",
            invoiceNumber = 603,
            cashReceivedExact = BigDecimal.ZERO,
            remainingDebitExact = BigDecimal("50.00"),
            hasLocalTenderDetails = false,
            serverInvoiceNumber = "INV-603"
        )
        val unpaidShare = vm.formatReceiptShareText(unpaid)
        assertTrue(unpaidShare.contains("Credit Sales Invoice (On Account)"))
        assertTrue(unpaidShare.contains("Unpaid — On Customer Account"))
        assertTrue(unpaidShare.contains("50.00 JOD"))
    }

    @Test
    fun receiptScreen_unavailableMinorUnitsWithPrecomputedLineAndPositiveSub2dp_rendersWithoutCrash() {
        val product = Product(
            id = "prod-jod",
            nameAr = "عنصر دقيق",
            nameEn = "Precision Item",
            category = ProductCategory.ALL,
            barcode = "222",
            priceExact = BigDecimal("9.833"),
            unitAr = "قطعة",
            unitEn = "pc",
            stockCount = 10,
            accentHex = 0xFF2E7D32,
            saleCurrencyMinorUnits = null
        )
        val recovered = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "inv-recovered-3dp",
            invoiceNumber = 604,
            timestamp = "2026-11-25 15:00",
            items = listOf(
                BasketItem(
                    product = product,
                    quantity = BigDecimal.ONE,
                    unitPriceExact = BigDecimal("9.833"),
                    precomputedLineTotalExact = BigDecimal("9.833")
                ),
                BasketItem(
                    product = product.copy(id = "prod-tiny", nameEn = "Sub-2dp Micro Line", priceExact = BigDecimal("0.001")),
                    quantity = BigDecimal.ONE,
                    unitPriceExact = BigDecimal("0.001"),
                    precomputedLineTotalExact = BigDecimal("0.001")
                )
            ),
            subtotalExact = BigDecimal("9.834"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("9.834"),
            cashReceivedExact = BigDecimal.ZERO,
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Credit Buyer",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = false,
            remainingDebitExact = BigDecimal("9.834"),
            hasLocalTenderDetails = false,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S6789U",
            serverInvoiceNumber = "INV-604",
            currency = "JOD",
            currencyMinorUnits = null
        )
        val state = TraderUiState(
            currentSession = UserSession(
                id = "usr_demo",
                name = "Ahmad",
                username = "owner",
                role = UserRole.OWNER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                isDemoSession = true
            ),
            businessInfo = BusinessInfo(defaultCurrency = "USD", defaultCurrencyMinorUnits = 2),
            activeReceipt = recovered,
            invoices = listOf(recovered),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = state,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        assertTrue(composeTestRule.onAllNodesWithText("Credit Sales", substring = true).fetchSemanticsNodes().isEmpty())
        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Credit Sales Invoice (On Account)", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("9.83 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("< 0.01 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun zeroTotalDraftFallback_requiresExplicitVoidLifecycle() {
        val draft = InvoiceRecord(
            id = "draft-zero", invoiceNumber = 1, timestamp = "2026-12-03",
            items = emptyList(), subtotalExact = BigDecimal.ZERO,
            discountExact = BigDecimal.ZERO, netTotalExact = BigDecimal.ZERO,
            cashReceivedExact = BigDecimal.ZERO, changeReturnedExact = BigDecimal.ZERO,
            customerNote = "", cashierNameAr = "", cashierNameEn = "",
            serverPaidExact = BigDecimal.ZERO, serverReturnedExact = BigDecimal.ZERO,
            serverPaymentStatus = "ON_CREDIT", serverLifecycleStatus = "draft"
        )
        assertEquals(false, com.example.ui.screens.resolveReceiptAmounts(draft, null).isVoid)
        assertEquals(false, com.example.ui.screens.resolveReceiptAmounts(draft.copy(serverLifecycleStatus = null), null).isVoid)
        assertEquals(true, com.example.ui.screens.resolveReceiptAmounts(draft.copy(serverLifecycleStatus = "void"), null).isVoid)
    }

    @Test
    fun receiptAndHistory_partiallyPaidAndPartiallyReturned_detailUnavailableFallback_rendersAndSharesTruthfully() {
        val partialReturned = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S67801",
            invoiceNumber = 701,
            timestamp = "2026-12-02 10:00",
            items = emptyList(),
            subtotalExact = BigDecimal("100.006000"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("100.006000"),
            cashReceivedExact = BigDecimal("40.004000"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Partial Return Client",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = false,
            remainingDebitExact = BigDecimal("50.000000"),
            hasLocalTenderDetails = false,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67801",
            serverInvoiceNumber = "INV-701",
            currency = "JOD",
            currencyMinorUnits = 3,
            serverPaidExact = BigDecimal("40.004000"),
            serverReturnedExact = BigDecimal("10.002000"),
            serverPaymentStatus = "PARTIAL"
        )
        assertEquals(BigDecimal("40.004000"), partialReturned.settledPaidExact)
        assertEquals(0, BigDecimal("40.00").compareTo(partialReturned.settledPaidExact.setScale(2, java.math.RoundingMode.HALF_UP)))

        val ownerSession = UserSession(
            id = "usr_owner_ret1",
            name = "Ahmad",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الفرع",
            branchNameEn = "Main",
            isDemoSession = false, permissions = setOf("sales.invoice.view")
        )
        val stateEn = TraderUiState(
            currentSession = ownerSession,
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            activeReceipt = partialReturned,
            invoices = listOf(partialReturned),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    canExportReceipt = { true },
                    verifyReceiptExport = { true },
                    state = stateEn,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        // Fallback (liveDetail == null) must show Paid 40.00, Returned 10.00, Remaining 50.00 — NEVER conflated 50.01 paid!
        assertTrue(composeTestRule.onAllNodesWithText("40.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("10.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("50.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("50.01 JOD", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Returned:", substring = true).fetchSemanticsNodes().isNotEmpty())

        composeTestRule.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("Paid: 40.00 JOD"))
        assertTrue(copied.contains("Returned: 10.00 JOD"))
        assertTrue(copied.contains("Balance Due on Account: 50.00 JOD"))
        assertFalse(copied.contains("Paid: 50.01 JOD"))

        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.toggleLanguage() // EN
        val shareEn = vm.formatReceiptShareText(partialReturned)
        assertTrue(shareEn.contains("Paid: 40.00 JOD"))
        assertTrue(shareEn.contains("Returned: 10.00 JOD"))
        assertTrue(shareEn.contains("Balance Due on Account: 50.00 JOD"))
        assertFalse(shareEn.contains("Paid: 50.01 JOD"))

        vm.toggleLanguage() // AR
        val shareAr = vm.formatReceiptShareText(partialReturned)
        assertTrue(shareAr.contains("المدفوع: \u206640.00 JOD\u2069"))
        assertTrue(shareAr.contains("المرتجع: \u206610.00 JOD\u2069"))
        assertTrue(shareAr.contains("المتبقي بالذمة: \u206650.00 JOD\u2069"))
    }

    @Test
    fun receiptAndHistory_fullyReturnedUnpaidSettled_detailUnavailableAndLive_neverInfersPaidOrCash() {
        val fullyReturnedUnpaid = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S67802",
            invoiceNumber = 702,
            timestamp = "2026-12-02 10:30",
            items = emptyList(),
            subtotalExact = BigDecimal("100.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("100.00"),
            cashReceivedExact = BigDecimal.ZERO,
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Full Return Client",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = false,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67802",
            serverInvoiceNumber = "INV-702",
            currency = "JOD",
            currencyMinorUnits = 3,
            serverPaidExact = BigDecimal.ZERO,
            serverReturnedExact = BigDecimal("100.00"),
            serverPaymentStatus = "PAID"
        )
        assertEquals(BigDecimal.ZERO, fullyReturnedUnpaid.settledPaidExact)
        assertEquals(InvoicePaymentStatus.SETTLED, fullyReturnedUnpaid.paymentStatus)
        assertEquals(0, java.math.BigDecimal("0.0").compareTo(fullyReturnedUnpaid.settledPaidExact))

        val liveReturnedDetail = LiveInvoiceRecord(
            id = "01JCV8X9M2NQW3TYZ4R5S67802",
            invoiceNumber = "INV-702",
            status = "posted",
            paymentStatus = "PAID",
            customerId = "01JCV8X9M2NQW3TYZ4R5S6789C",
            customerName = "Full Return Client",
            date = "2026-12-02",
            createdAt = "2026-12-02T10:30:00Z",
            subtotalExact = BigDecimal("100.00"),
            discountExact = BigDecimal.ZERO,
            taxExact = BigDecimal.ZERO,
            totalExact = BigDecimal("100.00"),
            paidExact = BigDecimal.ZERO,
            remainingDebitExact = BigDecimal.ZERO,
            currency = "JOD",
            currencyMinorUnits = 3,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67802",
            outboxStatus = "CONFIRMED",
            returnedExact = BigDecimal("100.00")
        )

        val sessionCashier = UserSession(
            id = "usr_cashier_ret2",
            name = "Ahmad",
            username = "ahmad",
            role = UserRole.CASHIER,
            branchNameAr = "الفرع",
            branchNameEn = "Main",
            isDemoSession = false
        )
        // 1) Detail unavailable fallback (selectedInvoiceDetail = null)
        val fallbackState = TraderUiState(
            currentSession = sessionCashier,
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            activeReceipt = fullyReturnedUnpaid,
            invoices = listOf(fullyReturnedUnpaid),
            selectedInvoiceDetail = null,
            isNewlyCompletedSale = false,
            language = AppLanguage.EN
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceiptScreen(
                    state = fallbackState,
                    onPrintReceipt = {},
                    onStartNewSale = {},
                    onBackToHome = {}
                )
            }
        }

        assertTrue(composeTestRule.onAllNodesWithText("Returned in Full", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("0.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("100.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Paid Cash", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Paid in Full", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Total Net Paid", substring = true).fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(composeTestRule.onAllNodesWithText("Returned in Full (Unpaid)", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Cash Sales Invoice", substring = true).fetchSemanticsNodes().isEmpty())

        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.toggleLanguage() // EN
        val shareFallback = vm.formatReceiptShareText(fullyReturnedUnpaid)
        assertTrue(shareFallback.contains("Returned in Full (Unpaid)"))
        assertTrue(shareFallback.contains("Paid: 0.00 JOD"))
        assertTrue(shareFallback.contains("Returned: 100.00 JOD"))
        assertFalse(shareFallback.contains("Paid: 100.00 JOD"))
        assertFalse(shareFallback.contains("Paid in Full"))

        val shareLive = vm.formatReceiptShareText(fullyReturnedUnpaid, overrideDetail = liveReturnedDetail)
        assertTrue(shareLive.contains("Returned in Full (Unpaid)"))
        assertTrue(shareLive.contains("Paid: 0.00 JOD"))
        assertTrue(shareLive.contains("Returned: 100.00 JOD"))
        assertFalse(shareLive.contains("Paid: 100.00 JOD"))

        vm.toggleLanguage() // AR
        val shareAr = vm.formatReceiptShareText(fullyReturnedUnpaid)
        assertTrue(shareAr.contains("مرتجع بالكامل"))
        assertTrue(shareAr.contains("المدفوع: \u20660.00 JOD\u2069"))
        assertTrue(shareAr.contains("المرتجع: \u2066100.00 JOD\u2069"))
    }

    @Test
    fun historyAndHome_paidNonCashVsPaidCash_intermediateNullReturned_andLocalOverTender() {
        val paidNonCash = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S67803",
            invoiceNumber = 703,
            timestamp = "2026-12-02 11:00",
            items = emptyList(),
            subtotalExact = BigDecimal("80.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("80.00"),
            cashReceivedExact = BigDecimal("80.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Bank Settled",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = false,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67803",
            serverInvoiceNumber = "INV-703",
            currency = "JOD",
            currencyMinorUnits = 3,
            serverPaidExact = BigDecimal("80.00"),
            serverReturnedExact = BigDecimal.ZERO,
            serverPaymentStatus = "PAID"
        )
        val localOverTenderMerged = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S67804",
            invoiceNumber = 704,
            timestamp = "2026-12-02 11:15",
            items = emptyList(),
            subtotalExact = BigDecimal("50.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("50.00"),
            cashReceivedExact = BigDecimal("100.00"),
            changeReturnedExact = BigDecimal("50.00"),
            customerNote = "Cash Over Tender",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = true,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67804",
            serverInvoiceNumber = "INV-704",
            currency = "JOD",
            currencyMinorUnits = 3,
            serverPaidExact = BigDecimal("50.000000"),
            serverReturnedExact = BigDecimal.ZERO,
            serverPaymentStatus = "PAID_CASH"
        )
        val intermediatePartialNoReturn = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S67805",
            invoiceNumber = 705,
            timestamp = "2026-12-02 11:30",
            items = emptyList(),
            subtotalExact = BigDecimal("100.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("100.00"),
            cashReceivedExact = BigDecimal("20.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Intermediate Server",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = false,
            remainingDebitExact = BigDecimal("50.00"),
            hasLocalTenderDetails = false,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67805",
            serverInvoiceNumber = "INV-705",
            currency = "JOD",
            currencyMinorUnits = 3,
            serverPaidExact = BigDecimal("20.00"),
            serverReturnedExact = null,
            serverPaymentStatus = "PARTIAL"
        )
        val fullyReturned = InvoiceRecord(
            serverLifecycleStatus = "posted",
            id = "01JCV8X9M2NQW3TYZ4R5S67806",
            invoiceNumber = 706,
            timestamp = "2026-12-02 11:45",
            items = emptyList(),
            subtotalExact = BigDecimal("100.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("100.00"),
            cashReceivedExact = BigDecimal.ZERO,
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Full Return",
            cashierNameAr = "أحمد",
            cashierNameEn = "Ahmad",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO,
            hasLocalTenderDetails = false,
            serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67806",
            serverInvoiceNumber = "INV-706",
            currency = "JOD",
            currencyMinorUnits = 3,
            serverPaidExact = BigDecimal.ZERO,
            serverReturnedExact = BigDecimal("100.00"),
            serverPaymentStatus = "PAID"
        )

        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.toggleLanguage() // EN
        // Fallback share for PAID (non-cash) must NOT claim Paid Cash / Cash Tendered
        val paidNonCashShare = vm.formatReceiptShareText(paidNonCash)
        assertTrue(paidNonCashShare.contains("Paid Sales Invoice"))
        assertTrue(paidNonCashShare.contains("Paid in Full"))
        assertFalse(paidNonCashShare.contains("Paid in Full (Cash)"))
        assertFalse(paidNonCashShare.contains("Cash Sales Invoice"))

        // Local tender and change describe issuance separately from the current settlement.
        val overTenderShare = vm.formatReceiptShareText(localOverTenderMerged)
        assertTrue(overTenderShare.contains("Cash Tendered at Issue: 100.00 JOD"))
        assertTrue(overTenderShare.contains("Change Returned at Issue: 50.00 JOD"))
        assertEquals(0, java.math.BigDecimal("50.00").compareTo(localOverTenderMerged.settledPaidExact))

        // Intermediate server with returned == null preserves Paid: 20.00 and Remaining: 50.00 without inventing 30.00 or 0.00 return
        val intermediateShare = vm.formatReceiptShareText(intermediatePartialNoReturn)
        assertTrue(intermediateShare.contains("Paid: 20.00 JOD"))
        assertTrue(intermediateShare.contains("Balance Due on Account: 50.00 JOD"))
        assertFalse(intermediateShare.contains("Returned:"))

        // Home summaries preserve money but cannot establish invoice lifecycle or issue evidence.
        val homeSettledNoPay = HomeRecentInvoice(
            id = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S67807"),
            invoiceNumber = "INV-707",
            customerName = "Home Settled",
            date = "2026-12-02",
            total = BigDecimal("100.00"),
            paid = BigDecimal("0.00"),
            remaining = BigDecimal("0.00"),
            currency = "JOD",
            paymentStatus = "PAID"
        )
        val homeDomain = MerchantReadAdapter.toDomainInvoiceRecord(homeSettledNoPay)
        val homeShare = vm.formatReceiptShareText(homeDomain)
        assertEquals("", homeShare)
        assertFalse(com.example.ui.screens.resolveReceiptAmounts(homeDomain, null).isVoid)

        // InvoicesHistoryScreen totals & filters
        val historyState = TraderUiState(
            currentSession = UserSession(
                id = "usr_cashier_hist",
                name = "Ahmad",
                username = "ahmad",
                role = UserRole.CASHIER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                permissions = setOf("sales.invoice.view"),
                isDemoSession = false
            ),
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            invoices = listOf(paidNonCash, localOverTenderMerged, intermediatePartialNoReturn, fullyReturned),
            readStatus = mapOf(com.example.model.TraderScreen.INVOICES_HISTORY to com.example.viewmodel.ReadStatus.READY),
            language = AppLanguage.EN
        )
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                InvoicesHistoryScreen(
                    state = historyState,
                    onOpenInvoice = {},
                    onStartNewSale = {}
                )
            }
        }
        // Paid in View = 80 + 50 + 20 + 0 = 150.00 JOD (NOT 80 + 100 + 50 + 100 = 330.00!)
        assertTrue(composeTestRule.onAllNodesWithText("Paid in View:", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("150.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Unpaid in View:", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("50.00 JOD", substring = true).fetchSemanticsNodes().isNotEmpty())
        // Because intermediatePartialNoReturn has serverReturnedExact == null, Returned in View MUST NOT fabricate 0 for unknown
        assertTrue(composeTestRule.onAllNodesWithText("Returned in View:", substring = true).fetchSemanticsNodes().isEmpty())
        composeTestRule.onNodeWithTag("invoice_filter_PAID").assertExists()
        composeTestRule.onNodeWithTag("invoice_filter_SETTLED").assertExists()
    }
}

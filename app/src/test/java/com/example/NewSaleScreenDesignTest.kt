package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.DiscountPreset
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.TraderScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
class NewSaleScreenDesignTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun mixedUnitsGiveAnUnnamedDraftANeutralTitle() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val products = vm.uiState.value.products
        vm.addProductToBasket(products.first { it.id == "p_olive_oil" }, 2)
        vm.addProductToBasket(products.first { it.id == "p_zaatar_jenin" }, 3)
        assertTrue(vm.saveCurrentBasketAsDraft())
        val draft = vm.uiState.value.savedDrafts.first()
        assertEquals("مسودة بيع", draft.titleAr)
        assertEquals("Sale Draft", draft.titleEn)
        assertEquals(listOf("2", "3"), draft.items.map { it.quantity.stripTrailingZeros().toPlainString() })
    }

    @Test
    fun exactSkuEnterAndImeSubmitOnceInArabic() = checkSearchDispatch(AppLanguage.AR)

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w393dp-h852dp-xxhdpi")
    fun exactSkuEnterAndImeSubmitOnceInEnglish() = checkSearchDispatch(AppLanguage.EN)

    @OptIn(ExperimentalTestApi::class)
    private fun checkSearchDispatch(language: AppLanguage) {
        val initial = fractionalBasketUiState(language)
        val sku = "PAIRED-001"
        val product = initial.products.single().copy(sku = sku)
        val states = MutableStateFlow(initial.copy(products = listOf(product), basket = emptyList()))
        val added = mutableListOf<Product>()
        var escapedKeys = 0
        composeTestRule.setContent {
            val state by states.collectAsState()
            SmallTraderTheme(isRtl = language.isRtl) {
                Box(Modifier.onKeyEvent {
                    escapedKeys++
                    false
                }) {
                    NewSaleScreen(
                        state = state,
                        onSearchQueryChange = { states.value = state.copy(searchQuery = it) },
                        onSelectCategory = {},
                        onAddProduct = { added.add(it) },
                        onDecrementProduct = {},
                        onRemoveProduct = {},
                        onClearBasket = {},
                        onOpenScanner = {},
                        onOpenCustomItem = {},
                        onProceedToInvoiceReview = {}
                    )
                }
            }
        }

        val search = composeTestRule.onNodeWithTag("product_search_input")
        search.performClick().performTextInput(sku)
        for ((index, key) in listOf(Key.Enter, Key.NumPadEnter).withIndex()) {
            search.performClick().performKeyInput { keyDown(key) }
            search.performKeyInput { keyUp(key) }
            composeTestRule.runOnIdle {
                assertEquals(List(index + 1) { product }, added)
                assertEquals(0, escapedKeys)
            }
        }
        search.performClick().performImeAction()
        composeTestRule.runOnIdle { assertEquals(List(3) { product }, added) }
    }

    @Test
    fun newSaleScreen_rendersNormalSearchActiveBasketFilledAndCheckoutReadyStates_inLightAndDarkThemes() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.navigateTo(TraderScreen.NEW_SALE)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(
                darkTheme = state.isDarkTheme,
                isRtl = state.language.isRtl
            ) {
                NewSaleScreen(
                    state = state,
                    onSearchQueryChange = viewModel::updateSearchQuery,
                    onSelectCategory = viewModel::selectCategory,
                    onAddProduct = { product -> viewModel.addProductToBasket(product, 1) },
                    onDecrementProduct = viewModel::decrementProductInBasket,
                    onRemoveProduct = viewModel::removeProductFromBasket,
                    onClearBasket = viewModel::clearBasket,
                    onOpenScanner = { viewModel.setScannerSheetOpen(true) },
                    onOpenCustomItem = { viewModel.openCustomItemDialog(true) },
                    onProceedToInvoiceReview = { viewModel.navigateTo(TraderScreen.INVOICE_REVIEW) }
                )
            }
        }

        composeTestRule.waitForIdle()

        // =====================================================================
        // 1. NORMAL STATE (Empty basket, unified search + scanner, exception-based stock)
        // =====================================================================
        composeTestRule.onNodeWithTag("new_sale_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_search_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sale_scan_barcode_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sale_custom_item_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("category_chip_ALL").assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_catalog_list").assertIsDisplayed()

        // Quiet empty-basket status bar shows 0.00 ₪
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertTextContains("0.00 ₪", substring = true)

        // =====================================================================
        // 2. SEARCH-ACTIVE STATE (Query filter, clear button, zero-result recovery)
        // =====================================================================
        viewModel.updateSearchQuery("زيت")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("clear_search_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_card_p_olive_oil").assertIsDisplayed()

        // Switch to Beverages while searching "زيت" -> Zero-result state with cross-category recovery
        viewModel.selectCategory(ProductCategory.BEVERAGES)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("zero_result_search_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_all_categories_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("zero_result_clear_button").assertIsDisplayed()

        // Tap "Show in All" recovery button -> returns to ALL categories with matching items
        composeTestRule.onNodeWithTag("search_all_categories_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ProductCategory.ALL, viewModel.uiState.value.selectedCategory)

        // Clear search query
        composeTestRule.onNodeWithTag("clear_search_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("", viewModel.uiState.value.searchQuery)

        // =====================================================================
        // 3. BASKET-FILLED STATE (Inline line math, tactile stepper, active checkout dock)
        // =====================================================================
        composeTestRule.onNodeWithTag("product_card_p_olive_oil").performClick()
        composeTestRule.waitForIdle()

        // First tap adds 1 unit (38.00 ₪) and reveals inline stepper (- 1 +)
        composeTestRule.onNodeWithTag("qty_product_p_olive_oil", useUnmergedTree = true)
            .assertTextContains("1")
        composeTestRule.onNodeWithTag("inc_product_p_olive_oil").performClick()
        composeTestRule.waitForIdle()

        // Second tap increments to 2 units; the catalog shows their actual selected total.
        composeTestRule.onNodeWithTag("qty_product_p_olive_oil", useUnmergedTree = true)
            .assertTextContains("2")
        composeTestRule.onNodeWithTag("product_basket_total_p_olive_oil", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("76.00", substring = true)

        // Add Jenin Za'atar (16.50 ₪) -> total 92.50 ₪ (3 units across 2 lines)
        composeTestRule.onNodeWithTag("add_product_p_zaatar_jenin").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertTextContains("92.50 ₪", substring = true)
        composeTestRule.onNodeWithTag("review_invoice_button").assertIsDisplayed().assertIsEnabled()

        // =====================================================================
        // 4. CHECKOUT-READY STATE (Expanded basket drawer, customer/discount, proceed to Review)
        // =====================================================================
        val abuTareq = viewModel.uiState.value.customers.first { it.id == "cust_01" }
        viewModel.assignCustomerToSale(abuTareq)
        viewModel.selectDiscountPreset(DiscountPreset.ROUND_DOWN) // 92.50 -> 90.00 (-2.50 discount)

        // Expand quick basket drawer from checkout dock
        composeTestRule.onNodeWithTag("toggle_basket_drawer_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("clear_basket_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("basket_inc_p_zaatar_jenin").assertIsDisplayed()
        composeTestRule.onNodeWithTag("basket_dec_p_olive_oil").assertIsDisplayed()
        composeTestRule.onNodeWithTag("basket_remove_p_zaatar_jenin").assertIsDisplayed()
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertTextContains("90.00 ₪", substring = true)

        // Verify coherent Dark theme presentation on the checkout-ready state
        viewModel.toggleTheme()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.uiState.value.isDarkTheme)
        composeTestRule.onNodeWithTag("new_sale_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("review_invoice_button").assertIsDisplayed()

        val collapse = composeTestRule.onNodeWithTag("toggle_basket_drawer_button")
        collapse.performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_sale_options_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true).assertIsDisplayed()
        collapse.performClick()
        composeTestRule.onNodeWithTag("clear_basket_button").assertDoesNotExist()

        // Switch back to Light theme and proceed to Invoice Review
        viewModel.toggleTheme()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("review_invoice_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(TraderScreen.INVOICE_REVIEW, viewModel.uiState.value.currentScreen)
    }

    private fun fractionalBasketUiState(language: AppLanguage): TraderUiState {
        val weightedProduct = Product(
            id = "p_weighted_cheese",
            nameAr = "جبنة بلدية",
            nameEn = "Local Cheese",
            category = ProductCategory.PANTRY,
            barcode = "62500001",
            priceExact = BigDecimal("20.00"),
            unitAr = "كغم",
            unitEn = "KG",
            stockCount = 5,
            accentHex = 0xFF1D4E89,
            isStockTracked = true,
            stockCountExact = BigDecimal("5.00"),
            conversionToBaseExact = BigDecimal.ONE
        )
        return TraderUiState(
            currentSession = SampleCatalog.demoStaff.first(),
            products = listOf(weightedProduct),
            basket = listOf(BasketItem(weightedProduct, BigDecimal("0.75"))),
            language = language
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp-mdpi")
    fun smallPhoneKeepsCatalogUsableWithFeedback() = checkShortCatalog(1f)

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun largeTypeLandscapeKeepsCatalogUsableWithFeedback() = checkShortCatalog(2f)

    @Test
    @Config(qualifiers = "w320dp-h470dp-mdpi")
    fun largeTypeSmallPhoneKeepsCatalogUsableWithFeedback() = checkShortCatalog(2f)

    private fun checkShortCatalog(scale: Float) {
        val language = MutableStateFlow(AppLanguage.AR)
        val bottomInset = MutableStateFlow(0.dp)
        var additions = 0
        lateinit var focus: androidx.compose.ui.focus.FocusManager
        composeTestRule.setContent {
            focus = androidx.compose.ui.platform.LocalFocusManager.current
            val lang by language.collectAsState()
            val inset by bottomInset.collectAsState()
            val state = fractionalBasketUiState(lang).copy(
                lastScannedBannerAr = "تمت إضافة جبنة بلدية إلى السلة",
                lastScannedBannerEn = "Local Cheese added to the basket"
            )
            SmallTraderTheme(isRtl = lang.isRtl) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    Box(Modifier.padding(bottom = inset)) {
                        NewSaleScreen(
                            state = state, onSearchQueryChange = {}, onSelectCategory = {},
                            onAddProduct = { additions++ }, onDecrementProduct = {}, onRemoveProduct = {},
                            onClearBasket = {}, onOpenScanner = {}, onOpenCustomItem = {}, onProceedToInvoiceReview = {}
                        )
                    }
                }
            }
        }
        fun checkDock() {
            val button = composeTestRule.onNodeWithTag("review_invoice_button")
                .assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
            assertEquals(button.getUnclippedBoundsInRoot(), button.getBoundsInRoot())
            composeTestRule.onNodeWithTag("product_catalog_list").assertIsDisplayed()
        }
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
            composeTestRule.runOnIdle { language.value = lang }
            checkDock()
            composeTestRule.onNodeWithTag("sale_feedback_banner").assertIsDisplayed()
            composeTestRule.onNodeWithTag("product_catalog_list").assertIsDisplayed().assertHeightIsAtLeast(80.dp)
            composeTestRule.onNodeWithTag("inc_product_p_weighted_cheese").performScrollTo()
                .assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            val search = composeTestRule.onNodeWithTag("product_search_input")
            search.performScrollTo().assertIsDisplayed().performClick().assertIsFocused()
            checkDock()
            composeTestRule.runOnIdle { bottomInset.value = 48.dp }
            search.assertIsFocused().assertIsDisplayed()
            checkDock()
            composeTestRule.runOnIdle {
                bottomInset.value = 0.dp
                focus.clearFocus()
            }
            checkDock()
        }
        composeTestRule.runOnIdle { assertEquals(2, additions) }
    }

    private fun assertCollapsedDockShows075NotZero(stateHolder: MutableStateFlow<TraderUiState>) {
        composeTestRule.setContent {
            val state by stateHolder.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                NewSaleScreen(
                    state = state,
                    onSearchQueryChange = {},
                    onSelectCategory = {},
                    onAddProduct = {},
                    onDecrementProduct = {},
                    onRemoveProduct = {},
                    onClearBasket = {},
                    onOpenScanner = {},
                    onOpenCustomItem = {},
                    onProceedToInvoiceReview = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("toggle_basket_drawer_button")
            .assertIsDisplayed()
            .assertTextContains("0.75")
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("\u206615.00 ₪\u2069")
        composeTestRule.onNodeWithText("0.75 كغم في السلة").assertIsDisplayed()
        composeTestRule.onNodeWithText("0").assertDoesNotExist()
        composeTestRule.onNodeWithText("0 كغم في السلة").assertDoesNotExist()

        stateHolder.value = stateHolder.value.copy(language = AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_basket_drawer_button")
            .assertIsDisplayed()
            .assertTextContains("0.75")
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("\u206615.00 ₪\u2069")
        composeTestRule.onNodeWithText("0.75 KG in basket").assertIsDisplayed()
        composeTestRule.onNodeWithText("0").assertDoesNotExist()
        composeTestRule.onNodeWithText("0 KG in basket").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun newSaleScreen_compactCollapsedDock_fractionalBasketQuantity_displays075NotZero() {
        assertCollapsedDockShows075NotZero(MutableStateFlow(fractionalBasketUiState(AppLanguage.AR)))
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun newSaleScreen_standardCollapsedDock_fractionalBasketQuantity_displays075NotZero() {
        assertCollapsedDockShows075NotZero(MutableStateFlow(fractionalBasketUiState(AppLanguage.AR)))
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w960dp-h720dp-mdpi")
    fun newSaleScreen_wideCartHeader_fractionalBasketQuantity_displays075NotZero() {
        val stateHolder = MutableStateFlow(fractionalBasketUiState(AppLanguage.EN))
        composeTestRule.setContent {
            val state by stateHolder.collectAsState()
            SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                NewSaleScreen(
                    state = state,
                    onSearchQueryChange = {},
                    onSelectCategory = {},
                    onAddProduct = {},
                    onDecrementProduct = {},
                    onRemoveProduct = {},
                    onClearBasket = {},
                    onOpenScanner = {},
                    onOpenCustomItem = {},
                    onProceedToInvoiceReview = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Active Cart (0.75 KG)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Active Cart (0 KG)").assertDoesNotExist()
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("\u206615.00 ₪\u2069")

        stateHolder.value = stateHolder.value.copy(language = AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("سلة البيع (0.75 كغم)").assertIsDisplayed()
        composeTestRule.onNodeWithText("سلة البيع (0 كغم)").assertDoesNotExist()
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("\u206615.00 ₪\u2069")

        val kg = stateHolder.value.products.single()
        val pc = kg.copy(id = "other", unitAr = "قطعة", unitEn = "pc")
        stateHolder.value = stateHolder.value.copy(basket = listOf(BasketItem(kg, 2), BasketItem(pc, 3)))
        composeTestRule.onNodeWithText("سلة البيع (سطران)").assertIsDisplayed()
        stateHolder.value = stateHolder.value.copy(language = AppLanguage.EN)
        composeTestRule.onNodeWithText("Active Cart (2 lines)").assertIsDisplayed()
    }
}

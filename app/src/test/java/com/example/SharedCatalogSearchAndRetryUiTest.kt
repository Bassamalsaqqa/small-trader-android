package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.TraderRepository
import com.example.model.AppLanguage
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.TraderScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.ProductsCatalogScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedCatalogSearchAndRetryUiTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun catalogOf35PantryItems(): List<Product> {
        val base = SampleCatalog.initialProducts.first { it.category == ProductCategory.PANTRY }
        return (1..35).map { idx ->
            base.copy(
                id = "p_pantry_$idx",
                nameAr = "زيت بكر رقم $idx",
                nameEn = "Olive Oil #$idx",
                category = ProductCategory.PANTRY,
                barcode = "62900010%03d".format(idx)
            )
        }
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun newSale_compact_enAndAr_categoryCounts_andInvalidationHidesCounts() {
        val catalog = catalogOf35PantryItems()
        val stateHolder = MutableStateFlow(
            TraderUiState(
                currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false),
                products = catalog,
                selectedCategory = ProductCategory.BEVERAGES, // unmapped in catalog -> falls back to ALL
                language = AppLanguage.EN,
                readStatus = mapOf(TraderScreen.PRODUCTS_CATALOG to ReadStatus.READY)
            )
        )

        composeTestRule.setContent {
            val state by stateHolder.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = state.language.isRtl) {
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
        composeTestRule.onNodeWithText("Showing 30 of 35").assertIsDisplayed()

        // Switch to Arabic RTL
        stateHolder.value = stateHolder.value.copy(language = AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("عرض 30 من أصل 35").assertIsDisplayed()

        // Scope invalidation must win over catalog list and show 0 items (never "Showing 0 of 35")
        stateHolder.value = stateHolder.value.copy(isScopeInvalidated = true)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("0 صنفاً").assertIsDisplayed()
        composeTestRule.onNodeWithText("عرض 0 من أصل 35").assertDoesNotExist()
        composeTestRule.onNodeWithText("انتهت صلاحية الجلسة أو تغير نطاق الشركة").assertIsDisplayed()

        // Also check English invalidation message
        stateHolder.value = stateHolder.value.copy(language = AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("0 items").assertIsDisplayed()
        composeTestRule.onNodeWithText("Session expired or company scope changed").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w960dp-h720dp-mdpi")
    fun newSale_wideTablet_enAndAr_searchErrorRetryAndScopeInvalidation() {
        val catalog = catalogOf35PantryItems()
        var retriedQuery: String? = null
        val stateHolder = MutableStateFlow(
            TraderUiState(
                currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false),
                products = catalog,
                searchQuery = "olive",
                productSearchQuery = "olive",
                productSearchResults = emptyList(),
                productSearchError = "503",
                language = AppLanguage.EN,
                readStatus = mapOf(TraderScreen.PRODUCTS_CATALOG to ReadStatus.READY)
            )
        )

        composeTestRule.setContent {
            val state by stateHolder.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = state.language.isRtl) {
                NewSaleScreen(
                    state = state,
                    onSearchQueryChange = { retriedQuery = it },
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
        composeTestRule.onNodeWithText("New Sale (POS)").assertIsDisplayed()
        composeTestRule.onNodeWithText("0 items").assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_search_retry_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_search_retry_button").performClick()
        assertEquals("olive", retriedQuery)

        // Switch to Arabic RTL wide layout
        stateHolder.value = stateHolder.value.copy(language = AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("نقطة البيع (بيع جديد)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_search_retry_button").assertTextContains("إعادة المحاولة").assertIsDisplayed()

        // 1. Visible cached matches + inline spinner (debouncing/searching while local matches are displayed)
        stateHolder.value = stateHolder.value.copy(
            productSearchError = null,
            isSearchingProducts = true,
            productSearchResults = null
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("product_search_progress").assertIsDisplayed()
        composeTestRule.onNodeWithText("زيت بكر رقم 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("جاري البحث في الأصناف...").assertDoesNotExist()

        // 2. Unmatched no-results searching state (full searching guard replaces empty results)
        stateHolder.value = stateHolder.value.copy(
            searchQuery = "zzznomatch",
            productSearchQuery = "",
            isSearchingProducts = true,
            productSearchResults = null
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("product_search_progress").assertIsDisplayed()
        composeTestRule.onNodeWithText("جاري البحث في الأصناف...").assertIsDisplayed()
        composeTestRule.onNodeWithTag("zero_result_search_state").assertDoesNotExist()

        // Scope invalidation wins in wide layout
        stateHolder.value = stateHolder.value.copy(isScopeInvalidated = true)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("انتهت صلاحية الجلسة أو تغير نطاق الشركة").assertIsDisplayed()
        composeTestRule.onNodeWithTag("product_search_progress").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun stockAndNewSale_liveSearchRetryAndDemoSearchRetry_viaViewModel() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val demo = OfflineDemoTraderRepository()
            val remoteHit = SampleCatalog.initialProducts.first().copy(
                id = "remote_saffron_1",
                nameAr = "زعفران فاخر",
                nameEn = "Premium Saffron",
                barcode = "6299990001"
            )
            var searchAttempts = 0
            val liveRepo = object : TraderRepository by demo {
                override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)
                override suspend fun refreshProducts(): Result<Unit> = Result.success(Unit)
                override suspend fun searchProductsOnServer(query: String, limit: Int): Result<List<Product>> {
                    searchAttempts++
                    return if (searchAttempts == 1) {
                        Result.failure(IllegalStateException("Gateway timeout"))
                    } else {
                        Result.success(listOf(remoteHit))
                    }
                }
            }

            val vm = TraderViewModel(liveRepo)
            advanceUntilIdle()
            vm.setLanguage(AppLanguage.EN)
            vm.navigateTo(TraderScreen.PRODUCTS_CATALOG)
            advanceUntilIdle()

            composeTestRule.setContent {
                val state by vm.uiState.collectAsState()
                SmallTraderTheme(darkTheme = false, isRtl = state.language.isRtl) {
                    if (state.currentScreen == TraderScreen.PRODUCTS_CATALOG) {
                        ProductsCatalogScreen(
                            state = state,
                            onSearchChange = vm::updateSearchQuery,
                            onCategorySelect = vm::selectCategory,
                            onProductClick = {},
                            onRetryRefresh = { vm.loadScreen(TraderScreen.PRODUCTS_CATALOG, retry = true) }
                        )
                    } else {
                        NewSaleScreen(
                            state = state,
                            onSearchQueryChange = vm::updateSearchQuery,
                            onSelectCategory = vm::selectCategory,
                            onAddProduct = {},
                            onDecrementProduct = {},
                            onRemoveProduct = {},
                            onClearBasket = {},
                            onOpenScanner = {},
                            onOpenCustomItem = {},
                            onProceedToInvoiceReview = {},
                            onRetryCatalog = { vm.loadScreen(TraderScreen.PRODUCTS_CATALOG, retry = true) }
                        )
                    }
                }
            }

            // 1. Live Stock search fails -> Retry button shown -> Retry succeeds
            composeTestRule.onNodeWithTag("catalog_search_input").performTextInput("Saffron")
            advanceTimeBy(300)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            assertEquals(1, searchAttempts)
            assertEquals("Gateway timeout", vm.uiState.value.productSearchError)
            composeTestRule.onNodeWithTag("product_search_retry_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("product_search_retry_button").performClick()

            advanceTimeBy(300)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            assertEquals(2, searchAttempts)
            assertNull(vm.uiState.value.productSearchError)
            composeTestRule.onNodeWithText("Premium Saffron").assertIsDisplayed()

            // Clear search on Stock via clear button
            composeTestRule.onNodeWithTag("catalog_clear_search_button").performClick()
            advanceUntilIdle()
            composeTestRule.waitForIdle()
            assertEquals("", vm.uiState.value.searchQuery)

            // 2. Demo retry path: clear stale search error via updateSearchQuery in demo session
            val demoVm = TraderViewModel(OfflineDemoTraderRepository())
            advanceUntilIdle()
            @Suppress("UNCHECKED_CAST")
            val stateField = TraderViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
            val demoFlow = stateField.get(demoVm) as MutableStateFlow<TraderUiState>
            demoFlow.value = demoFlow.value.copy(
                currentScreen = TraderScreen.NEW_SALE,
                searchQuery = "Olive",
                productSearchError = "Transient demo error",
                language = AppLanguage.AR
            )
            assertFalse(demoFlow.value.isDebouncingOrSearchingProducts)
            demoVm.updateSearchQuery("Olive")
            advanceUntilIdle()
            assertNull(demoVm.uiState.value.productSearchError)
            assertTrue(demoVm.uiState.value.filteredProducts.any { it.nameEn.contains("Olive", ignoreCase = true) })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun stockScreen_shortViewport_enAndAr_searchZeroResultDoesNotShowCatalogLoadFailure() {
        val catalog = catalogOf35PantryItems()
        val stateHolder = MutableStateFlow(
            TraderUiState(
                currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false),
                products = emptyList(),
                searchQuery = "nonexistent",
                productSearchQuery = "nonexistent",
                productSearchResults = emptyList(),
                productSearchError = null,
                language = AppLanguage.EN,
                readStatus = mapOf(TraderScreen.PRODUCTS_CATALOG to ReadStatus.FAILED)
            )
        )

        composeTestRule.setContent {
            val state by stateHolder.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = state.language.isRtl) {
                ProductsCatalogScreen(
                    state = state,
                    onSearchChange = {},
                    onCategorySelect = {},
                    onProductClick = {},
                    onRetryRefresh = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Empty search results must show search empty message, not "Could not load products"
        composeTestRule.onNodeWithText("No products match the current search or filter").assertIsDisplayed()
        composeTestRule.onNodeWithText("Could not load products").assertDoesNotExist()

        // Blank search with FAILED & empty products shows CatalogLoadStatus Retry in EN and AR
        stateHolder.value = stateHolder.value.copy(searchQuery = "", productSearchQuery = "", productSearchResults = null)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Could not load products").assertIsDisplayed()
        composeTestRule.onNodeWithText("Retry").assertIsDisplayed()

        stateHolder.value = stateHolder.value.copy(language = AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("تعذر تحديث الأصناف").assertIsDisplayed()
        composeTestRule.onNodeWithText("إعادة المحاولة").assertIsDisplayed()

        // Category count header on 35 pantry items with hasMore=true
        stateHolder.value = stateHolder.value.copy(
            products = catalog,
            productsHasMore = true,
            selectedCategory = ProductCategory.BEVERAGES, // unmapped -> ALL
            readStatus = mapOf(TraderScreen.PRODUCTS_CATALOG to ReadStatus.READY)
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("عرض 30 من أصل 35+").assertIsDisplayed()

        stateHolder.value = stateHolder.value.copy(language = AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Showing 30 of 35+").assertIsDisplayed()

        // Limited banner reachable via scrolling on short viewport
        composeTestRule.onNodeWithTag("catalog_limited_banner").performScrollTo().assertIsDisplayed()

        // Visible cached matches + inline spinner on Stock screen
        stateHolder.value = stateHolder.value.copy(
            searchQuery = "Olive",
            productSearchQuery = "",
            isSearchingProducts = true,
            productSearchResults = null
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("product_search_progress").assertIsDisplayed()
        composeTestRule.onNodeWithText("Olive Oil #1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Searching products...").assertDoesNotExist()

        // Unmatched no-results searching state on Stock screen (EN and AR)
        stateHolder.value = stateHolder.value.copy(
            searchQuery = "zzznomatch",
            productSearchQuery = "",
            isSearchingProducts = true,
            productSearchResults = null
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("product_search_progress").assertIsDisplayed()
        composeTestRule.onNodeWithText("Searching products...").assertIsDisplayed()
        composeTestRule.onNodeWithText("No products match the current search or filter").assertDoesNotExist()

        stateHolder.value = stateHolder.value.copy(language = AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("جاري البحث في الأصناف...").assertIsDisplayed()

        // Scope invalidation hides limited banner and must not leak 35+ or 0+ counts
        stateHolder.value = stateHolder.value.copy(
            searchQuery = "",
            productSearchQuery = "",
            isSearchingProducts = false,
            isScopeInvalidated = true,
            language = AppLanguage.EN
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Session expired or company scope changed").assertIsDisplayed()
        composeTestRule.onNodeWithTag("catalog_limited_banner").assertDoesNotExist()
        composeTestRule.onNodeWithText("35+ registered", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("0+ registered", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("0 registered — stock full").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("0 items").assertIsDisplayed()
    }
}

package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.TraderRepository
import com.example.model.*
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.ProductsCatalogScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import java.io.File
import java.math.BigDecimal
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h860dp-port-mdpi")
class CatalogSaleJourneyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun field(tag: String) = rule.onNodeWithTag(tag)
    private fun leaf(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true)
    private fun SemanticsNodeInteraction.whole() = apply {
        assertIsDisplayed()
        assertEquals(getUnclippedBoundsInRoot(), getBoundsInRoot())
    }
    private fun SemanticsNodeInteraction.tap() = apply {
        whole().assertIsEnabled().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            .performTouchInput { click() }
    }
    private fun reveal(tag: String): SemanticsNodeInteraction {
        val node = leaf(tag)
        if (node.getBoundsInRoot() != node.getUnclippedBoundsInRoot()) {
            val container = rule.onAllNodes(
                hasAnyDescendant(hasTestTag(tag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                useUnmergedTree = true
            ).onLast()
            val axis = container.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val offset = node.fetchSemanticsNode().positionInRoot.y - container.fetchSemanticsNode().boundsInRoot.top
            container.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, if (axis.reverseScrolling) -offset else offset) }
        }
        return node.whole()
    }

    private fun capture(name: String) {
        val root = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return
        val bitmap = rule.runOnIdle {
            val view = rule.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            File(root).mkdirs()
            File(root, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }
    private val paper = SampleCatalog.initialProducts.first().copy(
        id = "ST-301", sku = "ST-301", nameEn = "A4 copy paper", nameAr = "ورق تصوير A4",
        priceExact = BigDecimal("25.00"), unitEn = "piece", unitAr = "قطعة", barcode = "00123",
        taxRateId = null, taxRateExact = BigDecimal.ZERO, isTaxInclusive = false, saleCurrencyMinorUnits = 2,
        isStockTracked = true, conversionToBaseExact = BigDecimal.ONE, stockCount = 2, stockCountExact = BigDecimal("2")
    )

    @Test fun repeatEnglish() = sameLine(AppLanguage.EN)
    @Test fun repeatArabic() = sameLine(AppLanguage.AR)
    private fun sameLine(lang: AppLanguage) {
        val repo = OfflineDemoTraderRepository(listOf(paper))
        val vm = TraderViewModel(repo, lang)
        vm.navigateTo(TraderScreen.NEW_SALE)
        rule.setContent { SmallTraderApp(vm) }
        val search = field("product_search_input")
        val card = hasAnyAncestor(hasTestTag("product_card_ST-301"))
        fun text(value: String) = rule.onNode(card and hasText(value), useUnmergedTree = true)
        search.performClick().performTextReplacement("ST-301")
        assertEquals(paper.id, vm.uiState.value.filteredProducts.single().id)
        text("• 00123").readable()
        text(lang.tr("متبقي 2", "Only 2 left")).readable()
        capture("j05-$lang-code")
        reveal("add_product_ST-301").tap()
        val first = vm.uiState.value.basket.single()
        assertEquals(0, first.quantity.compareTo(BigDecimal.ONE))
        assertEquals("00123", first.product.barcode)
        search.performTextReplacement("ورق تصوير")
        search.assertTextContains("ورق تصوير")
        assertEquals(paper.id, vm.uiState.value.filteredProducts.single().id)
        reveal("qty_product_ST-301").assertTextEquals("1").readable()
        val selected = rule.onAllNodes(card and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text }
        println("J05 $lang selected at one=$selected")
        text(lang.tr("متبقي 1","Only 1 left")).readable()
        capture("j05-$lang-one")
        reveal("inc_product_ST-301").tap()
        reveal("qty_product_ST-301").assertTextEquals("2").readable()
        reveal("inc_product_ST-301").assertIsNotEnabled()
        text(lang.tr("الحد الأقصى (2)", "Max (2)")).readable()
        val current = vm.uiState.value.basket.single()
        assertEquals(first.lineId, current.lineId)
        assertEquals(first.product, current.product)
        assertEquals(0, BigDecimal("2").compareTo(current.quantity))
        assertEquals(BigDecimal("25.00"), current.unitPriceExact)
        assertEquals(0, BigDecimal("50.00").compareTo(vm.uiState.value.basketNetTotalExact))
        assertEquals(BigDecimal("2"), repo.getProducts().single().stockCountExact)
        capture("j05-$lang-two")
        search.performTextReplacement("00123")
        search.assertTextContains("00123")
        assertEquals("00123", vm.uiState.value.filteredProducts.single().barcode)
        capture("j05-$lang-barcode")
        assertTrue("Low stock disappeared after adding one unit: $selected",
            selected.any { text -> listOf("left", "stock", "available", "متبقي", "المتاح", "مخزون", "يبقى").any {
                text.contains(it, ignoreCase = true)
            } })
    }

    @Test @Config(qualifiers = "w320dp-h820dp-port-mdpi")
    fun fractionEnglish() = quantity(AppLanguage.EN, false)
    @Test @Config(qualifiers = "w320dp-h820dp-port-mdpi")
    fun fractionArabic() = quantity(AppLanguage.AR, false)
    @Test fun partialCapacityEnglish() = quantity(AppLanguage.EN, true)
    @Test fun partialCapacityArabic() = quantity(AppLanguage.AR, true)
    private fun quantity(lang: AppLanguage, near: Boolean) {
        val max = if (near) BigDecimal("1.25") else BigDecimal("5")
        val grain = paper.copy(id = "grain", nameEn = "Rice", nameAr = "أرز", unitAr = "كغم", unitEn = "KG",
            priceExact = BigDecimal("10.00"), stockCount = max.toInt(), stockCountExact = max)
        val repo = OfflineDemoTraderRepository(listOf(grain))
        val vm = TraderViewModel(repo, lang)
        vm.navigateTo(TraderScreen.NEW_SALE)
        vm.addProductToBasket(grain, 1)
        val line = vm.uiState.value.basket.single().lineId
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, if (near) 1f else 2f)) {
                SmallTraderApp(vm)
            }
        }
        rule.onNode(hasScrollToKeyAction()).performScrollToKey(line)
        reveal("qty_line_$line").performTouchInput { click() }
        val input = field("edit_line_quantity_input")
        val amount = if (near) "0.75" else "1.25"
        input.performClick().performTextReplacement(amount)
        reveal("confirm_line_quantity_button").tap()
        field("edit_line_quantity_dialog").assertDoesNotExist()
        assertEquals(BigDecimal(amount), vm.uiState.value.basket.single().quantity)
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        field("new_sale_screen").assertIsDisplayed()
        if (near) {
            reveal("inc_product_grain").assertIsNotEnabled()
            val maxDescription = lang.tr("الحد الأقصى (1.25)", "Max (1.25)")
            val claimedMax = rule.onAllNodesWithText(maxDescription, useUnmergedTree = true).fetchSemanticsNodes().size
            rule.onNodeWithText(lang.tr("متبقي 0.5","Only 0.5 left"),useUnmergedTree=true).readable()
            capture("j07-$lang-partial")
            rule.runOnIdle { assertTrue(vm.updateBasketLineQuantity(line, BigDecimal("1.25"))) }
            assertEquals(max, vm.uiState.value.basket.single().quantity)
            rule.onNodeWithText(maxDescription, useUnmergedTree = true).assertIsDisplayed()
            capture("j07-$lang-maximum")
            assertEquals("Max label appeared while 0.5 KG was still available", 0, claimedMax)
            return
        }
        fun checkLine(step: String, count: String, total: String) {
            val current = vm.uiState.value.basket.single()
            assertEquals(line, current.lineId)
            assertEquals(BigDecimal(count), current.quantity)
            assertEquals(BigDecimal("10.00"), current.unitPriceExact)
            assertEquals(0, BigDecimal(total).compareTo(current.lineTotalExact))
            assertEquals(0, BigDecimal(total).compareTo(vm.uiState.value.basketNetTotalExact))
            assertEquals(max, repo.getProducts().single().stockCountExact)
            for ((tag, value) in listOf("qty_product_grain" to count, "product_unit_price_grain" to "10.00",
                "product_basket_total_grain" to total)) {
                val layout = reveal(tag).assertTextContains(value, substring = true).readable()
                assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
                if (tag != "qty_product_grain") {
                    val text = layout.layoutInput.text.text
                    assertTrue(text.contains("₪"))
                    assertEquals("Separated currency in $text",
                        layout.getLineForOffset(text.indexOf(value)),layout.getLineForOffset(text.indexOf("₪")))
                }
                val remaining = (max - current.quantity).stripTrailingZeros().toPlainString()
                rule.onNodeWithText(lang.tr("متبقي $remaining", "Only $remaining left"), useUnmergedTree = true).readable()
                leaf("inc_product_grain").whole().assertIsEnabled().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                leaf("dec_product_grain").whole().assertIsEnabled().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                capture("j07-$lang-$step-$tag")
            }
        }
        checkLine("typed", "1.25", "12.50")
        reveal("inc_product_grain").tap()
        checkLine("plus", "2.25", "22.50")
        reveal("dec_product_grain").tap()
        checkLine("minus", "1.25", "12.50")
    }

    @Test fun lateSearchEnglish() = retry(AppLanguage.EN)
    @Test fun lateSearchArabic() = retry(AppLanguage.AR)
    private fun retry(lang: AppLanguage) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val demo = OfflineDemoTraderRepository()
            val initial = lang.tr("زعفران", "Saffron")
            val lastQuery = lang.tr("هيل", "Cardamom")
            val old = paper.copy(id = "old", nameAr = "زعفران", nameEn = "Saffron")
            val latest = paper.copy(id = "latest", nameEn = "Cardamom", nameAr = "هيل")
            val calls = mutableListOf<String>()
            val deliveries = mutableListOf<String>()
            lateinit var late: Continuation<Result<List<Product>>>
            val repo = object : TraderRepository by demo {
                override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)
                override suspend fun refreshProducts() = Result.success(Unit)
                override suspend fun searchProductsOnServer(query: String, limit: Int): Result<List<Product>> {
                    calls += query
                    val response = when (calls.size) {
                        // Deliberately deliver a stale result even after cancellation.
                        1 -> suspendCoroutine<Result<List<Product>>> { late = it }
                        2 -> Result.failure(IllegalStateException("Try again"))
                        else -> Result.success(listOf(latest))
                    }
                    deliveries += query
                    return response
                }
            }
            val vm = TraderViewModel(repo, lang)
            advanceUntilIdle()
            vm.navigateTo(TraderScreen.PRODUCTS_CATALOG)
            advanceUntilIdle()
            rule.setContent {
                val state by vm.uiState.collectAsState()
                SmallTraderTheme(isRtl = lang.isRtl) {
                    if (state.currentScreen == TraderScreen.PRODUCTS_CATALOG) {
                        ProductsCatalogScreen(state, vm::updateSearchQuery, vm::selectCategory, {},
                            onRetryRefresh = { vm.loadScreen(TraderScreen.PRODUCTS_CATALOG, retry = true) })
                    } else {
                        NewSaleScreen(state, vm::updateSearchQuery, vm::selectCategory, {}, {}, {}, {}, {}, {}, {},
                            onRetryCatalog = { vm.loadScreen(TraderScreen.PRODUCTS_CATALOG, retry = true) })
                    }
                }
            }
            field("catalog_search_input").performTextReplacement(initial)
            advanceTimeBy(251)
            runCurrent()
            assertEquals(listOf(initial), calls)
            assertTrue(vm.uiState.value.isSearchingProducts)
            vm.navigateTo(TraderScreen.NEW_SALE)
            runCurrent()
            rule.waitForIdle()
            val query = field("product_search_input")
            query.performClick().performTextReplacement(lastQuery.take(1))
            advanceTimeBy(100)
            query.performTextReplacement(lastQuery)
            advanceTimeBy(249)
            runCurrent()
            assertEquals(listOf(initial), calls)
            advanceTimeBy(2)
            runCurrent()
            rule.waitForIdle()
            assertEquals("Try again", vm.uiState.value.productSearchError)
            val retry = field("product_search_retry_button")
            retry.performScrollTo().assertIsDisplayed()
            capture("j39-$lang-retry")
            retry.performClick()
            advanceTimeBy(251)
            runCurrent()
            rule.waitForIdle()
            assertEquals(listOf(initial, lastQuery, lastQuery), calls)
            assertEquals(listOf(lastQuery, lastQuery), deliveries)
            fun checkResult() {
                query.assertTextContains(lastQuery).assertIsEnabled()
                val current = vm.uiState.value
                assertEquals(TraderScreen.NEW_SALE, current.currentScreen)
                assertEquals(lastQuery, current.searchQuery)
                assertEquals(lastQuery, current.productSearchQuery)
                assertEquals(listOf("latest"), current.filteredProducts.map { it.id })
                assertNull(current.productSearchError)
                assertFalse(current.isSearchingProducts)
                retry.assertDoesNotExist()
                field("product_card_old").assertDoesNotExist()
                field("product_card_latest").assertIsDisplayed()
            }
            checkResult()
            late.resume(Result.success(listOf(old)))
            advanceUntilIdle()
            rule.waitForIdle()
            assertEquals(listOf(lastQuery, lastQuery, initial), deliveries)
            checkResult()
            capture("j39-$lang-late")
            query.performClick().performTextReplacement("")
            query.assertTextContains("")
            advanceUntilIdle()
            assertEquals("", vm.uiState.value.searchQuery)
            assertNull(vm.uiState.value.productSearchResults)
            assertFalse(vm.uiState.value.isSearchingProducts)
            println("J39 $lang calls=$calls delivered=$deliveries retained=latest cleared=true")
        } finally {
            Dispatchers.resetMain()
        }
    }
}

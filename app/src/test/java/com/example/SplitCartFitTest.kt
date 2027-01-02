package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.model.AppLanguage
import com.example.model.TraderScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import java.io.File
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h720dp-land-mdpi")
class SplitCartFitTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun action(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).apply {
        assertIsEnabled().assertIsDisplayed().assertHasClickAction()
        assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        assertEquals(getUnclippedBoundsInRoot(), getBoundsInRoot())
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

    @Test fun regularEnglish() = checkFit(AppLanguage.EN, 1f)
    @Test fun regularArabic() = checkFit(AppLanguage.AR, 1f)
    @Test fun largeEnglish() = checkFit(AppLanguage.EN, 2f)
    @Test fun largeArabic() = checkFit(AppLanguage.AR, 2f)
    @Test fun wrappedEnglish() = checkFit(AppLanguage.EN, 2f, wrapped = true)
    @Test fun wrappedArabic() = checkFit(AppLanguage.AR, 2f, wrapped = true)

    @Test @Config(qualifiers = "w3900dp-h900dp-land-mdpi")
    fun fractionalPixelThresholdsPreserveFullEditorAndOneCheckout() {
        val density = Density(430f / 160f, 1f)
        val item = SampleCatalog.initialProducts.first().copy(
            id = "grain", unitAr = "كغم", unitEn = "KG", priceExact = BigDecimal("1.00"))
        val vm = TraderViewModel(OfflineDemoTraderRepository(listOf(item)), AppLanguage.EN)
        vm.navigateTo(TraderScreen.NEW_SALE)
        vm.addProductToBasket(item, 1)
        var lang by mutableStateOf(AppLanguage.EN)
        var px by mutableStateOf(2930)
        var height by mutableStateOf(312)
        var reviews = 0
        rule.setContent {
            val state by vm.uiState.collectAsState()
            CompositionLocalProvider(LocalDensity provides density) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    Box(Modifier.width(with(density) { px.toDp() }).height(height.dp)) {
                        NewSaleScreen(state.copy(language = lang), vm::updateSearchQuery, vm::selectCategory,
                            {}, {}, {}, {}, {}, {}, { reviews++ })
                    }
                }
            }
        }
        val search = rule.onNodeWithTag("product_search_input")
        val tag = "basket_inc_grain"
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language; px = 2930; height = 312 }
            search.performClick().performTextReplacement(item.barcode)
            action("toggle_basket_drawer_button").performTouchInput { click() }
            for (width in listOf(2930, 2932, 3850)) {
                for (h in listOf(137, 170, 312)) {
                    rule.runOnIdle { px = width; height = h }
                    search.assertIsFocused().assertTextContains(item.barcode)
                    val total = rule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
                    total.assertTextContains("1.00", substring = true).readable()
                    action("toggle_basket_drawer_button")
                    action("open_sale_options_button")
                    action("review_invoice_button")
                    val review = rule.onNodeWithTag("review_invoice_button")
                    if (h == 137 || (width == 2930 && h == 170)) {
                        review.assertTextEquals(language.tr("مراجعة", "Review"))
                    }
                    if (h == 312 || (width == 3850 && h == 170)) {
                        review.assertTextEquals(language.tr("مراجعة السلة", "Review Basket"))
                    }
                    val scroll = rule.onAllNodes(hasAnyDescendant(hasTestTag(tag)) and
                        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true).onLast()
                    val viewport = scroll.fetchSemanticsNode().boundsInRoot
                    println("430dpi $lang $width × $h editor=$viewport")
                    assertTrue(viewport.height >= with(density) { 48.dp.roundToPx() })
                    val last = rule.onNodeWithTag(tag, useUnmergedTree = true)
                    val offset = last.fetchSemanticsNode().positionInRoot.y - viewport.top
                    scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, offset) }
                    action(tag)
                    if (h == 170) capture("split-430-$lang-$width-$h")
                }
            }
            action("review_invoice_button").performTouchInput { click() }
            action("toggle_basket_drawer_button").performTouchInput { click() }
        }
        assertEquals(2, reviews)
        assertEquals(BigDecimal.ONE, vm.uiState.value.basket.single().quantity)
    }

    private fun checkFit(lang: AppLanguage, font: Float, wrapped: Boolean = false) {
        val oil = SampleCatalog.initialProducts.first()
        val products = if (wrapped) listOf(oil.copy(
            id = "wrap", priceExact = BigDecimal("25000000.25"),
            unitEn = "Carton of sealed bottles", unitAr = "صندوق زجاجات مغلقة"
        )) else List(12) { index ->
            val price = when (index) { 0 -> "1234.56"; 1 -> "1010.11"; else -> "1010.10" }
            oil.copy(id = "oil$index", barcode = if (index == 0) oil.barcode else "demo-$index", priceExact = BigDecimal(price))
        }
        val vm = TraderViewModel(OfflineDemoTraderRepository(products,
            SampleCatalog.defaultBusiness.copy(defaultCurrency = "USD")), lang)
        vm.navigateTo(TraderScreen.NEW_SALE)
        products.forEach { vm.addProductToBasket(it, 1) }
        val before = vm.uiState.value.basket
        assertEquals(products.size, before.size)
        var height by mutableStateOf(312.dp)
        var reviews = 0
        rule.setContent {
            val state by vm.uiState.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(1f,font)) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    Box(Modifier.width(840.dp).height(height)) {
                        NewSaleScreen(state, vm::updateSearchQuery, vm::selectCategory, {}, {}, {}, {}, {}, {},
                            { reviews++ }, onIncrementLine = { vm.incrementBasketLine(it) })
                    }
                }
            }
        }
        val prefix = "split-fit-$lang-" + if (wrapped) "wrap" else (100 * font).toInt().toString()
        val search = rule.onNodeWithTag("product_search_input")
        search.performClick().performTextReplacement(oil.barcode)
        fun exactTotal(beforeEdit: Boolean) {
            val decimal = if (wrapped) {
                if (beforeEdit) "25,000,000.25" else "50,000,000.50"
            } else {
                if (beforeEdit) "12,345.67" else "13,355.77"
            }
            assertEquals(0, BigDecimal(decimal.replace(",", "")).compareTo(vm.uiState.value.basketNetTotalExact))
            val amount = rule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
                .assertTextEquals("\u2066$decimal USD\u2069").assertIsDisplayed().readable()
            assertEquals(1, amount.lineCount)
            assertTrue(amount.getBoundingBox(1).left < amount.getBoundingBox(amount.layoutInput.text.text.indexOf("USD")).left)
            action("open_sale_options_button")
            action("toggle_basket_drawer_button")
            action("review_invoice_button")
            search.assertIsFocused().assertTextContains(oil.barcode)
        }
        // Exercise an intermediate collapsed height where the complete measured summary fits.
        val collapsed = if (wrapped) 312 else if (font == 2f) 200 else 160
        rule.runOnIdle { height = collapsed.dp }
        exactTotal(true)
        capture("$prefix-collapsed-$collapsed")
        val caption = lang.tr("مراجعة السلة","Review Basket")
        val full = hasTestTag("review_invoice_button") and hasText(caption)
        val collapsedFits = rule.onAllNodes(full).fetchSemanticsNodes().size == 1
        if (wrapped) {
            val unit = lang.tr("صندوق زجاجات مغلقة", "Carton of sealed bottles")
            rule.onNode(hasText(unit, substring = true) and hasAnyAncestor(hasTestTag("toggle_basket_drawer_button")),
                useUnmergedTree = true).readable()
        }
        action("toggle_basket_drawer_button").performTouchInput { click() }
        val expanded = if (wrapped) 270 else collapsed + 54
        rule.runOnIdle { height = expanded.dp }
        exactTotal(true)
        val expandedFits = rule.onAllNodes(full).fetchSemanticsNodes().size == 1
        val tag = "basket_inc_" + products.last().id
        val last = rule.onNodeWithTag(tag, useUnmergedTree = true)
        val scroll = rule.onAllNodes(hasAnyDescendant(hasTestTag(tag)) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true).onLast()
        val viewport = scroll.getBoundsInRoot()
        val offset = last.fetchSemanticsNode().positionInRoot.y - scroll.fetchSemanticsNode().boundsInRoot.top
        scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f,offset) }
        capture("$prefix-expanded-$expanded")
        println("$prefix collapsed=$collapsed full=$collapsedFits expanded=$expanded full=$expandedFits viewport=$viewport")
        assertTrue("Missing 48dp editor in $viewport", viewport.bottom - viewport.top >= 48.dp)
        action(tag).performTouchInput { click() }
        rule.waitForIdle()
        val after = vm.uiState.value.basket
        assertEquals(before.map { it.lineId }, after.map { it.lineId })
        assertEquals(before.dropLast(1), after.dropLast(1))
        assertEquals(0, BigDecimal("2").compareTo(after.last().quantity))
        exactTotal(false)
        capture("$prefix-updated")
        action("review_invoice_button").performTouchInput { click() }
        rule.runOnIdle { assertEquals(1, reviews) }
        assertTrue("Full summary hidden at $collapsed dp", collapsedFits)
        if (!wrapped) {
            assertTrue("Full summary hidden at $expanded dp with 54dp reserved", expandedFits)
        }
    }
}

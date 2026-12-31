package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.ResolvedTextDirection
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.Product
import com.example.model.TraderScreen
import com.example.ui.components.StitchPrimaryButton
import com.example.ui.components.TraderDialog
import com.example.ui.screens.NewSaleScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import java.io.File
import java.math.BigDecimal
import java.time.Duration
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowSystemClock

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-port-mdpi")
class ShortWindowLayoutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun whole(tag: String) = rule.onNodeWithTag(tag, useUnmergedTree = true).apply {
        assertIsDisplayed()
        assertEquals(tag, getUnclippedBoundsInRoot(), getBoundsInRoot())
    }

    private fun action(tag: String) = whole(tag).assertIsEnabled().assertHasClickAction()
        .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)

    // Move the nearest viewport by the measured offset, then require the complete target.
    private fun reveal(tag: String): SemanticsNodeInteraction {
        val node = rule.onNodeWithTag(tag, useUnmergedTree = true)
        val target = node.getUnclippedBoundsInRoot()
        if (target != node.getBoundsInRoot()) {
            val scroll = rule.onAllNodes(
                hasAnyDescendant(hasTestTag(tag)) and
                    SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                useUnmergedTree = true
            ).onLast()
            val axis = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val pixels = node.fetchSemanticsNode().positionInRoot.y - scroll.fetchSemanticsNode().boundsInRoot.top
            scroll.performSemanticsAction(SemanticsActions.ScrollBy) {
                it(0f, if (axis.reverseScrolling) -pixels else pixels)
            }
        }
        return whole(tag)
    }

    private fun SemanticsNodeInteraction.readable(scale: Float = 2f): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        assertTrue("Minimum readable size", text.layoutInput.style.fontSize >= 12.sp)
        assertEquals(scale, text.layoutInput.density.fontScale, 0f)
        assertFalse("Overflow at " + text.layoutInput.style.fontSize + " / " + text.size +
            " (" + text.multiParagraph.width + " x " + text.multiParagraph.height + "): " + text.layoutInput.text.text,
            text.hasVisualOverflow)
        for (line in 0 until text.lineCount) {
            assertFalse(text.isLineEllipsized(line))
            assertTrue(text.getLineLeft(line) >= -1 && text.getLineRight(line) <= text.size.width + 1)
        }
        return text
    }

    private fun capture(name: String, dialog: Boolean = false) {
        val output = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return
        val bitmap = rule.runOnIdle {
            val window = if (dialog) requireNotNull(ShadowDialog.getLatestDialog().window) else rule.activity.window
            val view = window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            val dir = File(output, "short").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun reviewWithKeyboard(inputMode: InputModeManager) {
        val toggle = action("toggle_basket_drawer_button")
        rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        toggle.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
        toggle.performKeyInput { keyDown(Key.Tab); keyUp(Key.Tab) }
        action("review_invoice_button").assertIsFocused().performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
    }

    private fun longBasket(oil: Product) = List(12) { index ->
        val price = when (index) {
            0 -> "1234.56"
            1 -> "1010.11"
            else -> "1010.10"
        }
        val barcode = if (index == 0) oil.barcode else "demo-$index"
        BasketItem(oil.copy(id = "oil$index", priceExact = BigDecimal(price), barcode = barcode), 1)
    }

    @Test fun focusedCatalogAndExpandedBasketKeepExactTotalAndReviewAtDoubleText() {
        val initial = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val oil = initial.products.first { it.id == "p_olive_oil" }
        val lines = longBasket(oil)
        var state by mutableStateOf(initial.copy(products = lines.map { it.product }, basket = lines,
            searchQuery = oil.barcode, businessInfo = initial.businessInfo.copy(defaultCurrency = "USD")))
        assertEquals("oil0", state.filteredProducts.single().id)
        assertEquals(12, state.basket.size)
        var height by mutableStateOf(320.dp)
        var reviews = 0
        var edited = ""
        lateinit var inputMode: InputModeManager
        rule.setContent {
            inputMode = LocalInputModeManager.current
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                SmallTraderTheme(isRtl = state.language.isRtl) {
                    Box(Modifier.height(height)) {
                        NewSaleScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, { reviews++ },
                            onIncrementLine = { edited = it })
                    }
                }
            }
        }
        fun dock() {
            action("toggle_basket_drawer_button")
            action("open_sale_options_button")
            action("review_invoice_button")
            whole("basket_subtotal_text").assertTextContains("12,345.67 USD", substring = true).readable()
        }
        for (lang in AppLanguage.entries) {
            rule.runOnIdle { state = state.copy(language = lang) }
            val search = rule.onNodeWithTag("product_search_input").performClick()
            for (dp in listOf(137, 138, 209, 210, 211, 359, 360, 361)) {
                rule.runOnIdle { height = dp.dp }
                search.assertIsFocused().assertIsDisplayed().assertTextContains(oil.barcode)
                dock()
                if (dp in listOf(137, 210, 359, 360)) capture("dock-$dp-" + lang.code)
                action("review_invoice_button").performTouchInput { click() }
            }
            rule.runOnIdle {
                height = 137.dp
                state = state.copy(businessInfo = state.businessInfo.copy(defaultCurrency = "ILS"))
            }
            search.assertIsFocused()
            whole("basket_subtotal_text").assertTextEquals("\u206612,345.67 ₪\u2069").readable()
            action("review_invoice_button")
            capture("ils-137-" + lang.code)
            rule.runOnIdle {
                state = state.copy(businessInfo = state.businessInfo.copy(defaultCurrency = "USD"))
                height = 320.dp
            }
            rule.onNodeWithTag("product_catalog_list").performScrollToIndex(0)
            reveal("catalog_name_oil0").assertTextEquals(oil.name(lang)).readable()
            search.assertIsFocused()
            capture("selected-name-" + lang.code)
            for (tag in listOf("product_unit_price_oil0", "product_basket_total_oil0")) {
                reveal(tag).assertTextContains("1,234.56", substring = true)
                    .assertTextContains("USD", substring = true).readable()
                search.assertIsFocused()
                capture(tag + "-" + lang.code)
            }
            // Distinguish the editable transaction price from the extended line amount.
            val pair = lines.first().copy(unitPriceExact = BigDecimal("38.00"), quantity = BigDecimal("2"))
            rule.runOnIdle { state = state.copy(basket = listOf(pair) + lines.drop(1)) }
            val prices = listOf(
                "product_unit_price_oil0" to lang.tr("سعر الوحدة", "Unit price") + " \u206638.00\u00A0USD\u2069",
                "product_basket_total_oil0" to lang.tr("مجموع السطر", "Line total") + " \u206676.00\u00A0USD\u2069"
            )
            for ((tag, value) in prices) {
                reveal(tag).assertTextEquals(value).readable()
                search.assertIsFocused()
                capture("two-" + tag + "-" + lang.code)
            }
            rule.runOnIdle { state = state.copy(basket = lines) }
            action("toggle_basket_drawer_button").performTouchInput { click() }
            action("basket_return_to_products")
            dock()
            for (dp in listOf(137, 138, 209, 210, 211)) {
                rule.runOnIdle { height = dp.dp }
                dock()
                action("clear_basket_button")
                val summary = whole("basket_drawer_summary").assertTextContains("12", substring = true).readable()
                assertEquals(1, summary.lineCount)
                action("review_invoice_button").performTouchInput { click() }
                if (dp == 137 || dp == 210) capture("expanded-$dp-" + lang.code)
            }
            for (dp in listOf(137, 320)) {
                rule.runOnIdle { height = dp.dp }
                reveal("basket_inc_oil11")
                action("basket_inc_oil11").performTouchInput { click() }
                rule.runOnIdle {
                    assertEquals(lines.last().lineId, edited)
                    edited = ""
                }
                dock()
                capture((if (dp == 137) "last-line-137-" else "last-line-") + lang.code)
            }
            action("review_invoice_button").performTouchInput { click() }
            reviewWithKeyboard(inputMode)
            action("toggle_basket_drawer_button").performTouchInput { click() }
            rule.onNodeWithTag("product_search_input").assertIsDisplayed()
        }
        assertEquals(30, reviews)
    }

    @Test
    @Config(qualifiers = "w960dp-h720dp-land-mdpi")
    fun independentCartUsesItsOwnHeightAndKeepsFocusedSearchAcrossResizes() {
        val base = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val oil = base.products.first { it.id == "p_olive_oil" }
        val lines = longBasket(oil)
        var state by mutableStateOf(base.copy(products = lines.map { it.product }, basket = lines,
            businessInfo = base.businessInfo.copy(defaultCurrency = "USD")))
        var width by mutableStateOf(839.dp)
        var height by mutableStateOf(540.dp)
        var scale by mutableStateOf(1f)
        var reviews = 0
        var lastEdit = ""
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, scale)) {
                SmallTraderTheme(isRtl = state.language.isRtl) {
                    Box(Modifier.width(width).height(height)) {
                        NewSaleScreen(state, { state = state.copy(searchQuery = it) }, {}, {}, {}, {}, {}, {}, {},
                            { reviews++ }, onIncrementLine = { lastEdit = it })
                    }
                }
            }
        }
        val search = rule.onNodeWithTag("product_search_input")
        for (lang in AppLanguage.entries) for (factor in listOf(1f, 2f)) for (dp in listOf(839, 840, 960)) {
            rule.runOnIdle {
                width = dp.dp
                height = 540.dp
                scale = factor
                state = state.copy(language = lang, searchQuery = "")
            }
            search.performClick().performTextReplacement(oil.barcode)
            fun focused() = search.assertIsDisplayed().assertIsFocused().assertTextContains(oil.barcode)
            fun dock(full: Boolean) {
                action("toggle_basket_drawer_button")
                action("open_sale_options_button")
                val title = if (full) lang.tr("مراجعة السلة", "Review Basket") else lang.tr("مراجعة", "Review")
                action("review_invoice_button")
                rule.onNodeWithTag("review_invoice_button").assertTextContains(title)
                whole("basket_subtotal_text").assertTextEquals("\u206612,345.67 USD\u2069").readable(scale)
                val summary = rule.onNode(hasText(lang.tr("في السلة", "in basket"), substring = true) and
                    hasAnyAncestor(hasTestTag("toggle_basket_drawer_button")), useUnmergedTree = true)
                if (full) {
                    summary.assertIsDisplayed().assertTextContains("12", substring = true)
                    assertEquals(summary.getUnclippedBoundsInRoot(), summary.getBoundsInRoot())
                } else summary.assertDoesNotExist()
            }
            focused()
            // The full-height split view swaps its cart while the catalog stays mounted.
            if (dp >= 840) {
                rule.runOnIdle { state = state.copy(basket = emptyList()) }
                focused()
                rule.runOnIdle { state = state.copy(basket = lines) }
                focused()
            }
            val frame = "split-" + dp + "-" + (scale * 100).toInt() + "-"
            for ((step, remaining) in listOf(312, 137, 312).withIndex()) {
                rule.runOnIdle { height = remaining.dp }
                focused()
                dock(dp >= 840 && remaining == 312)
                if (step < 2) capture(frame + remaining + "-" + lang.code)
            }
            if (dp < 840) continue
            action("toggle_basket_drawer_button").performTouchInput { click() }
            for (remaining in listOf(312, 137)) {
                rule.runOnIdle { height = remaining.dp }
                focused()
                dock(remaining == 312)
                reveal("basket_inc_oil11")
                action("basket_inc_oil11").performTouchInput { click() }
                rule.runOnIdle {
                    assertEquals(lines.last().lineId, lastEdit)
                    lastEdit = ""
                }
                dock(remaining == 312)
                capture(frame + "last-" + remaining + "-" + lang.code)
                action("review_invoice_button").performTouchInput { click() }
            }
            action("toggle_basket_drawer_button").performTouchInput { click() }
            rule.runOnIdle { height = 540.dp }
            focused()
        }
        assertEquals(16, reviews)
    }


    // Intersect actual character bounds with the visible scrolled viewport.
    private fun visibleAmountGlyphs(node: SemanticsNodeInteraction, layout: TextLayoutResult): Set<Int> {
        val viewport = node.fetchSemanticsNode().boundsInRoot
        val origin = node.getUnclippedBoundsInRoot()
        val dx = with(layout.layoutInput.density) { origin.left.toPx() }
        val dy = with(layout.layoutInput.density) { origin.top.toPx() }
        return layout.layoutInput.text.text.indices.filterTo(mutableSetOf()) { i ->
            val glyph = layout.getBoundingBox(i)
            glyph.width > 0f && dx + glyph.left >= viewport.left - 1f &&
                dx + glyph.right <= viewport.right + 1f && dy + glyph.top >= viewport.top - 1f &&
                dy + glyph.bottom <= viewport.bottom + 1f
        }
    }

    @Test fun pendingAndLargeAmountsStayReadableAtBothDockHeights() {
        val base = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val product = base.products.first().copy(saleCurrencyMinorUnits = 2)
        val pricePending = BasketItem(product.copy(priceExact = null), 1)
        val taxPending = BasketItem(product.copy(priceExact = BigDecimal("12.34")), 1)
            .copy(taxRateId = null, taxRateExact = null)
        val large = BasketItem(product, 1).copy(precomputedLineTotalExact = BigDecimal("123456789012.34"))
        var line by mutableStateOf(pricePending)
        var height by mutableStateOf(359.dp)
        var lang by mutableStateOf(AppLanguage.EN)
        rule.setContent {
            val state = base.copy(language = lang, products = listOf(line.product), basket = listOf(line),
                businessInfo = base.businessInfo.copy(defaultCurrency = "USD"))
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    Box(Modifier.height(height)) { NewSaleScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}) }
                }
            }
        }
        for (language in AppLanguage.entries) for (dp in listOf(137, 359, 360)) {
            val cases = listOf(
                pricePending to language.tr("السعر قيد التحديد", "Price pending"),
                taxPending to language.tr("تقديري \u206612.34 USD\u2069", "Est. \u206612.34 USD\u2069"),
                large to "\u2066123,456,789,012.34 USD\u2069"
            )
            for ((index, pair) in cases.withIndex()) {
                rule.runOnIdle { lang = language; height = dp.dp; line = pair.first }
                val text = rule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
                text.assertTextEquals(pair.second).assertIsDisplayed()
                capture("amount-$index-$dp-" + lang.code)
                val layout = text.readable()
                if (index < 2) {
                    assertEquals(if (lang.isRtl) ResolvedTextDirection.Rtl else ResolvedTextDirection.Ltr,
                        layout.getParagraphDirection(0))
                }
                val position = pair.second.indexOfFirst { it.isDigit() }
                if (position >= 0) assertEquals(ResolvedTextDirection.Ltr, layout.getBidiRunDirection(position))
                action("review_invoice_button")
                val visibleWidth = text.fetchSemanticsNode().boundsInRoot.width
                val scrolls = layout.size.width > visibleWidth + 0.5f
                val first = visibleAmountGlyphs(text, layout)
                val toggle = hasTestTag("toggle_basket_drawer_button")
                rule.onNode(hasText(pair.second) and (toggle or hasAnyAncestor(toggle))).assertIsDisplayed()
                val click = rule.onNode(toggle).fetchSemanticsNode().config[SemanticsActions.OnClick]
                assertEquals(lang.tr("عرض السلة", "Show basket"), click.label)
                if (index < 2) {
                    whole("basket_subtotal_text")
                    val token = pair.second
                    val needed = token.indices.filter { token[it].isDigit() || token[it] in "USD." }
                    assertTrue("The initial estimate must include every digit and USD", first.containsAll(needed))
                }
                if (scrolls) {
                    val tag = hasTestTag("basket_subtotal_text")
                    val scroll = rule.onNode((tag or hasAnyDescendant(tag)) and
                        SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange), useUnmergedTree = true)
                    val axis = scroll.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
                    assertTrue(axis.maxValue() > 0)
                    scroll.performSemanticsAction(SemanticsActions.ScrollBy) { it(axis.maxValue(), 0f) }
                    rule.waitForIdle()
                    assertEquals(axis.maxValue(), axis.value(), 1f)
                    capture("amount-end-$index-$dp-" + lang.code)
                }
                if (index == 2) {
                    val last = visibleAmountGlyphs(text, layout)
                    val token = pair.second
                    val required = token.indices.filter { token[it].isDigit() || token[it] in "USD,." }
                    val tail = required.takeLast(5)
                    assertTrue("Both languages start with the high-order digits", position in first)
                    assertTrue("The currency and both fractional digits must be visible at the end", last.containsAll(tail))
                    assertTrue("Every character must be readable across the two endpoints",
                        (first + last).containsAll(required))
                    println("DOCK_BOUNDS " + listOf(lang.code, dp, layout.size.width, visibleWidth,
                        layout.layoutInput.style.fontSize.value, scrolls, position in first,
                        first.containsAll(tail), position in last, last.containsAll(tail)).joinToString(","))
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w960dp-h720dp-land-mdpi")
    fun heldQueryAndLastLineSurviveResizingAndSavedStateRestoration() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val product = vm.uiState.value.products.first { it.id == "p_olive_oil" }
        vm.addProductToBasket(product, 1)
        val last = vm.uiState.value.products.first { it.id == "p_zaatar_jenin" }
        vm.addProductToBasket(last, 2)
        val lineId = vm.uiState.value.basket.last().lineId
        var wide by mutableStateOf(false)
        var reviews = 0
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(isRtl = st.language.isRtl) {
                Box(Modifier.width(if (wide) 960.dp else 320.dp).height(if (wide) 540.dp else 640.dp)) {
                    NewSaleScreen(st, vm::updateSearchQuery, {}, {}, {}, {}, {}, {}, {}, { reviews++ },
                        onIncrementLine = vm::incrementBasketLine)
                }
            }
        }
        for (lang in AppLanguage.entries) {
            rule.runOnIdle { vm.setLanguage(lang) }
            val query = last.name(lang)
            rule.onNodeWithTag("product_search_input").performTextReplacement(query)
            action("toggle_basket_drawer_button").performTouchInput { click() }
            val increment = "basket_inc_" + last.id
            reveal(increment)
            val before = vm.uiState.value.basket.last().quantity
            action(increment).performTouchInput { click() }
            capture("held-before-" + lang.code)
            restoration.emulateSavedInstanceStateRestore()
            action("basket_return_to_products")
            action("review_invoice_button")
            capture("held-restored-" + lang.code)
            for (landscape in listOf(true, false)) {
                rule.runOnIdle { wide = landscape }
                reveal(increment)
                action(increment)
                capture((if (wide) "held-wide-" else "held-phone-") + lang.code)
                action("review_invoice_button").performTouchInput { click() }
                rule.runOnIdle {
                    val line = vm.uiState.value.basket.last()
                    assertEquals(lineId, line.lineId)
                    assertEquals(0, line.quantity.compareTo(before + BigDecimal.ONE))
                    assertEquals(query, vm.uiState.value.searchQuery)
                }
            }
            action("basket_return_to_products").performTouchInput { click() }
            rule.onNodeWithTag("product_search_input").assertTextContains(query)
        }
        assertEquals(4, reviews)
    }

    @Test
    @Config(qualifiers = "w320dp-h1600dp-port-mdpi")
    fun quantityEditorAppliesFromFocusedInputWithShortDisplayInBothDirections() {
        alignFrameClocks()
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.addProductToBasket(vm.uiState.value.products.first { it.id == "p_olive_oil" }, 1)
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        val item = vm.uiState.value.basket.single()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                SmallTraderApp(traderViewModel = vm)
            }
        }
        var quantity = 1
        for (lang in AppLanguage.entries) for (dp in listOf(120, 136, 137, 138)) {
            rule.runOnIdle { vm.setLanguage(lang) }
            rule.onNode(hasScrollToKeyAction()).performScrollToKey(item.lineId)
            val quantityTag = "qty_line_" + item.lineId
            reveal(quantityTag).assertIsEnabled().performTouchInput { click() }
            whole("edit_line_quantity_dialog")
            val input = rule.onNodeWithTag("edit_line_quantity_input").performClick()
            input.assertIsFocused()
            withRemainingHeight(dp) {
                input.assertIsFocused().performTextReplacement((++quantity).toString())
                input.assertTextContains(quantity.toString())
                capture("apply-$dp-" + lang.code, dialog = true)
                input.assertIsFocused().assertIsDisplayed()
                // The label may scroll away, but the editable bottom of the field must fit.
                val field = input.getBoundsInRoot()
                assertEquals(input.getUnclippedBoundsInRoot().bottom, field.bottom)
                assertTrue("Expected a full editable row, got $field", field.bottom - field.top >= 48.dp)
                val bounds = whole("edit_line_quantity_dialog").getBoundsInRoot()
                assertTrue("Expected $dp dp available, got $bounds", bounds.bottom <= dp.dp)
                val apply = action("confirm_line_quantity_button")
                assertTrue(apply.getBoundsInRoot().bottom <= bounds.bottom)
                apply.performTouchInput { click() }
            }
            rule.onNodeWithTag("edit_line_quantity_dialog").assertDoesNotExist()
            assertEquals(0, vm.uiState.value.basket.single().quantity.compareTo(quantity.toBigDecimal()))
        }
    }

    // Compose 1.7 measures its platform dialog against the dialog context's screenHeightDp.
    // Supply a short display to this window only. A device IME is not running in Robolectric.
    @Suppress("DEPRECATION")
    private fun withRemainingHeight(dp: Int, check: () -> Unit) {
        val host = rule.runOnIdle {
            val decor = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
            decor.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        }
        val resources = host.resources
        val original = android.content.res.Configuration(resources.configuration)
        fun resize(height: Int) = rule.runOnIdle {
            val next = android.content.res.Configuration(original).apply { screenHeightDp = height }
            resources.updateConfiguration(next, resources.displayMetrics)
            host.requestLayout()
        }
        try {
            resize(dp)
            rule.waitForIdle()
            check()
        } finally {
            resize(original.screenHeightDp)
        }
    }

    // Android's frame clock is synthetic here, while Compose prefetch uses JVM nanoTime.
    // Start them together so a lazy list can prefetch on the next frame as it would on device.
    private fun alignFrameClocks() {
        val offset = System.nanoTime() - SystemClock.elapsedRealtimeNanos()
        if (offset > 0) ShadowSystemClock.advanceBy(Duration.ofNanos(offset))
    }

    @Test fun wrappedDialogActionsRemainReachableAtDoubleText() {
        var lang by mutableStateOf(AppLanguage.EN)
        val clicks = mutableListOf<String>()
        lateinit var inputMode: InputModeManager
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    TraderDialog(
                        onDismissRequest = {},
                        modifier = Modifier.testTag("wrapped_dialog"),
                        title = { Text(lang.tr("الكمية", "Quantity"), Modifier.testTag("wrapped_title")) },
                        text = { Text(lang.tr("قطعة واحدة", "One unit"), Modifier.testTag("wrapped_body")) },
                        dismissButton = {
                            TextButton({ clicks.add("cancel") }, Modifier.fillMaxWidth().testTag("wrapped_cancel")) {
                                Text(lang.tr("إلغاء", "Cancel"))
                            }
                        },
                        confirmButton = {
                            inputMode = LocalInputModeManager.current
                            StitchPrimaryButton({ clicks.add("apply") }, Modifier.fillMaxWidth().testTag("wrapped_apply")) {
                                Text(lang.tr("تطبيق", "Apply"))
                            }
                        }
                    )
                }
            }
        }
        for (language in AppLanguage.entries) for (dp in listOf(120, 136)) {
            rule.runOnIdle { lang = language; clicks.clear() }
            withRemainingHeight(dp) {
                capture("wrapped-$dp-" + lang.code, dialog = true)
                val bounds = whole("wrapped_dialog").getBoundsInRoot()
                assertTrue("Expected $dp dp available, got $bounds", bounds.bottom <= dp.dp)
                action("wrapped_apply")
                whole("wrapped_body")
                reveal("wrapped_title")
                reveal("wrapped_body")
                for (name in listOf("cancel", "apply")) {
                    val tag = "wrapped_$name"
                    reveal(tag)
                    action(tag).performTouchInput { click() }
                }
                rule.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
                val cancel = reveal("wrapped_cancel")
                cancel.performSemanticsAction(SemanticsActions.RequestFocus).assertIsFocused()
                cancel.performKeyInput { keyDown(Key.Tab); keyUp(Key.Tab) }
                action("wrapped_apply").assertIsFocused().performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
            }
            rule.runOnIdle { assertEquals(listOf("cancel", "apply", "apply"), clicks) }
        }
    }

    @Test fun swipeToAnotherMatchWithShortKeyboardInArabic() = swipeToAnotherMatch(AppLanguage.AR)

    @Test fun swipeToAnotherMatchWithShortKeyboardInEnglish() = swipeToAnotherMatch(AppLanguage.EN)

    private fun swipeToAnotherMatch(lang: AppLanguage) {
        alignFrameClocks()
        val catalog = SampleCatalog.initialProducts
        val oil = catalog.first { it.id == "p_olive_oil" }
        val first = oil.copy(
            id = "citrus-garden", barcode = "T-011",
            nameAr = "حمضيات من البساتين الجبلية بأوراق الشاي وزهور الليمون البرية",
            nameEn = "Citrus garden tea with hand-picked mountain leaves and wild lemon flowers"
        )
        val target = oil.copy(
            id = "citrus-mint", barcode = "T-012", priceExact = BigDecimal("12.50"),
            nameAr = "نعناع حمضيات", nameEn = "Mint Citrus"
        )
        val query = lang.tr("حمضيات", "Citrus")
        val vm = TraderViewModel(OfflineDemoTraderRepository(catalog + first + target), lang)
        vm.navigateTo(TraderScreen.NEW_SALE)
        vm.addProductToBasket(oil, 1)
        var height by mutableStateOf(640.dp)
        rule.setContent {
            val state by vm.uiState.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    Box(Modifier.height(height)) {
                        NewSaleScreen(state, vm::updateSearchQuery, {}, { vm.addProductToBasket(it, 1) },
                            {}, {}, {}, {}, {}, {})
                    }
                }
            }
        }
        val search = rule.onNodeWithTag("product_search_input")
        search.performClick().performTextReplacement(query)
        rule.runOnIdle {
            assertEquals(listOf(first.id, target.id), vm.uiState.value.filteredProducts.map { it.id })
            height = 270.dp
        }
        search.assertIsFocused().assertTextContains(query)
        val addTag = "add_product_" + target.id
        val list = rule.onNodeWithTag("product_catalog_list")
        action("add_product_" + first.id)
        rule.onNodeWithTag(addTag, useUnmergedTree = true).assertIsNotDisplayed()
        capture("matches-start-" + lang.code)

        for (attempt in 1..4) {
            list.performTouchInput { swipeUp() }
            rule.mainClock.advanceTimeBy(400)
            rule.waitForIdle()
            val result = rule.onNodeWithTag(addTag, useUnmergedTree = true)
            if (result.isDisplayed() && result.getBoundsInRoot() == result.getUnclippedBoundsInRoot()) break
        }
        search.assertIsFocused().assertTextContains(query)
        whole("catalog_name_" + target.id).assertTextEquals(target.name(lang)).readable()
        val add = action(addTag)
        capture("matches-visible-" + lang.code)
        add.performTouchInput { click() }
        rule.runOnIdle {
            val state = vm.uiState.value
            assertEquals(query, state.searchQuery)
            assertEquals(listOf(oil.id, target.id), state.basket.map { it.product.id })
            assertEquals(0, state.basket.last().quantity.compareTo(BigDecimal.ONE))
            assertEquals(0, state.basket.last().unitPriceExact.compareTo(BigDecimal("12.50")))
        }
        search.assertIsFocused().assertTextContains(query)
        whole("basket_subtotal_text").assertTextEquals("\u206650.50 ₪\u2069").readable()
        action("review_invoice_button")
        capture("matches-added-" + lang.code)
    }
}

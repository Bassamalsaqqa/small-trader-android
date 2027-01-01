package com.example

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.click

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsDisplayed

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import androidx.compose.ui.unit.dp
import com.example.model.TraderScreen

import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.CustomersScreen
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.data.mobile.merchantread.LiveTreasurySummary
import com.example.data.mobile.merchantread.TreasuryAccountItem
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.LiveHomeMetrics
import com.example.data.mobile.merchantread.HomeBusinessInfo
import com.example.data.mobile.merchantread.HomeRecentInvoice
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.PeopleHubScreen
import com.example.ui.screens.SuppliersScreen
import com.example.ui.screens.PaySupplierDialog
import com.example.ui.screens.PhysicalGoodsReceiptDialog
import com.example.ui.screens.ReceivePurchaseBillDialog
import com.example.ui.components.SmallTraderBottomBar
import com.example.model.Supplier
import com.example.model.PurchaseBill
import com.example.model.PurchaseLineItem
import com.example.model.StockMovement
import com.example.model.SupplierPayment
import com.example.viewmodel.TraderUiState
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal

internal fun postedHomeSample(lang: AppLanguage): LiveHomeMetrics {
    val today = "2026-01-02"
    fun invoice(number: Int, name: String, total: String, paid: String): HomeRecentInvoice {
        val due = BigDecimal(total) - BigDecimal(paid)
        return HomeRecentInvoice(
            ServerUlid("01JMB00000000000000000$number"), "INV-$number", name, today,
            BigDecimal(total), BigDecimal(paid), due, "USD", if (due.signum() == 0) "PAID" else "PARTIAL"
        )
    }
    val rows = listOf(
        invoice(1048, lang.tr("أمل", "Amal"), "85.00", "50.00"),
        invoice(1047, lang.tr("فارس", "Faris"), "45.00", "8.00"),
        invoice(1046, lang.tr("سمر", "Samar"), "42.00", "42.00")
    )
    return LiveHomeMetrics(today, rows.size, rows.sumOf { it.total }, rows.sumOf { it.paid }, null,
        rows.sumOf { it.remaining }, BigDecimal("43.10"), rows,
        HomeBusinessInfo("محل", "Shop", "", "", "", "", "USD", 2))
}

/**
 * Genuine Native Compose-Rendered Visual Evidence Test Suite.
 *
 * Uses Robolectric Native Graphics (RNG) with Skia native drawing path
 * to produce genuine PNG screenshots directly from the Android View hierarchy and Compose render tree.
 *
 * Captures:
 * 1. Home Screen (~393dp AR Light)
 * 2. Populated Catalog / POS Screen (~393dp AR Light)
 * 3. Cash Payment Screen (~393dp AR and EN Light)
 * 4. People / Customer Flow Screen (~393dp AR Light)
 * 5. Compact 360dp Font 1.5x Stress Test
 * 6. English Dark Theme Screen (~393dp EN Dark)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeVisualEvidenceTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val outputDir: File
        get() {
            val configured = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return File("build/native-renders")
            val direct = File(configured)
            return if (direct.isAbsolute) direct
            else if (File("..", "round2").exists()) File("..", configured)
            else direct
        }

    private fun captureViewToPng(fileName: String, expectedWidth: Int? = null, expectedHeight: Int? = null): File {
        composeTestRule.waitForIdle()
        try {
            composeTestRule.mainClock.advanceTimeBy(300)
            composeTestRule.waitForIdle()
        } catch (_: Throwable) {}
        val activity = composeTestRule.activity
        val view = activity.window.decorView
        val width = if (view.width > 0) view.width else (expectedWidth ?: 1179)
        val height = if (view.height > 0) view.height else (expectedHeight ?: 2556)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)

        outputDir.mkdirs()
        val outFile = File(outputDir, fileName)
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }

        println("EVIDENCE_RENDER: $fileName -> ${bitmap.width}x${bitmap.height} (${outFile.length()} bytes)")
        assertTrue("Rendered PNG must be non-empty", outFile.length() > 1000)
        return outFile
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_01_homeScreen_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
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
        }

        val results = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag("home_sales_total", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        val value = layout.layoutInput.text.text
        assertTrue(layout.getBoundingBox(value.indexOfFirst { it.isDigit() }).left < layout.getBoundingBox(value.indexOf('₪')).left)
        captureViewToPng("01_home_screen_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_02_populatedCatalog_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        // Populate basket with real items to reveal tactile stepper and sticky review dock
        val p1 = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        val p2 = viewModel.uiState.value.products.first { it.id == "p_zaatar_jenin" }
        viewModel.addProductToBasket(p1, 2)
        viewModel.addProductToBasket(p2, 1)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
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
        }

        captureViewToPng("02_populated_catalog_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_03_cashPayment_ar_light_393dp() = checkCashPayment(AppLanguage.AR)

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w393dp-h852dp-xxhdpi")
    fun capture_03_cashPayment_en_light_393dp() = checkCashPayment(AppLanguage.EN)

    private fun renderCashPayment(lang: AppLanguage, scale: Float = 1f): TraderViewModel {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.setLanguage(lang)

        val p1 = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(p1, 2) // 76.00 ILS

        // Select debtor customer to exercise financial safety indicators
        val customer = viewModel.uiState.value.customers.first { it.balanceIls > 0 }
        viewModel.assignCustomerToSale(customer)
        viewModel.updateCashInputText("100.00") // 24.00 ILS change

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale)) {
                SmallTraderTheme(darkTheme = false, isRtl = lang.isRtl) {
                    androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                        CashPaymentScreen(
                            state = state,
                            onSetExactAmount = viewModel::setCashExactAmount,
                            onSelectDenomination = viewModel::setCashQuickDenomination,
                            onUpdateCashText = viewModel::updateCashInputText,
                            onKeypadPress = viewModel::onCashKeypadPress,
                            onAssignCustomer = viewModel::assignCustomerToSale,
                            onCompleteSale = { viewModel.completeCashSale(asCreditDebt = false) },
                            onCompleteCreditSale = { viewModel.completeCashSale(asCreditDebt = true) }
                        )
                    }
                }
            }
        }
        return viewModel
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h800dp-xxhdpi")
    fun creditLabel_ar_scale1_5() = checkCreditLabel(AppLanguage.AR, 1.5f)

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h800dp-xxhdpi")
    fun creditLabel_ar_scale2_0() = checkCreditLabel(AppLanguage.AR, 2.0f)

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
    fun creditLabel_en_scale1_5() = checkCreditLabel(AppLanguage.EN, 1.5f)

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
    fun creditLabel_en_scale2_0() = checkCreditLabel(AppLanguage.EN, 2.0f)

    private fun checkCreditLabel(lang: AppLanguage, scale: Float) {
        val viewModel = renderCashPayment(lang, scale)
        val label = composeTestRule.onNode(
            hasAnyAncestor(hasTestTag("convert_to_credit_sale_button")) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
            useUnmergedTree = true
        ).performScrollTo().assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertFalse(layout.hasVisualOverflow)
        assertFalse(layout.isLineEllipsized(layout.lineCount - 1))
        assertEquals(label.getUnclippedBoundsInRoot(), label.getBoundsInRoot())

        checkExactAmount("76.00")
        composeTestRule.runOnIdle {
            val item = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
            viewModel.clearBasket()
            viewModel.addProductToBasket(item.copy(id = "large_total", priceExact = BigDecimal("12345.67")))
        }
        checkExactAmount("12,345.67")
    }

    private fun checkExactAmount(amount: String) {
        val expected = "\u2066$amount ₪\u2069"
        val exact = composeTestRule.onNode(
            hasAnyAncestor(hasTestTag("cash_exact_button")) and hasText(expected),
            useUnmergedTree = true
        ).performScrollTo().assertIsDisplayed()
        val amounts = mutableListOf<TextLayoutResult>()
        exact.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(amounts) }
        val total = amounts.single()
        assertEquals("Keep the exact amount and currency together", 1, total.lineCount)
        assertFalse(total.didOverflowHeight)
        val width = total.size.width
        val first = total.getBoundingBox(expected.indexOfFirst { it.isDigit() })
        val currency = total.getBoundingBox(expected.indexOf('₪'))
        assertTrue("Line starts outside $amount", total.getLineLeft(0) >= -1f)
        assertTrue("Line ends outside $amount", total.getLineRight(0) <= width + 1f)
        for (glyph in listOf(first, currency)) {
            assertTrue("$amount glyph $glyph outside $width px", glyph.width > 0f &&
                glyph.left >= -1f && glyph.right <= width + 1f)
        }
        assertFalse(total.isLineEllipsized(0))
        assertEquals(exact.getUnclippedBoundsInRoot(), exact.getBoundsInRoot())
    }

    private fun checkCashPayment(lang: AppLanguage) {
        val viewModel = renderCashPayment(lang)
        captureViewToPng("03_cash_payment_${lang.code}_light_393dp.png")

        val credit = composeTestRule.onNodeWithTag("convert_to_credit_sale_button").assertIsDisplayed()
        assertEquals(credit.getUnclippedBoundsInRoot(), credit.getBoundsInRoot())
        val received = "\u2066100.00 ₪\u2069"
        val due = "\u206676.00 ₪\u2069"
        val formula = "$received - $due"
        val node = composeTestRule.onNode(hasText(formula)).performScrollTo().assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertEquals(1, layout.lineCount)
        val minus = layout.getBoundingBox(formula.indexOf('-'))
        assertTrue("Tender must precede minus", layout.getBoundingBox(formula.indexOf("100.00")).right <= minus.left)
        assertTrue("Due must follow minus", minus.right <= layout.getBoundingBox(formula.indexOf("76.00")).left)
        // Compose reports the full row width for the paragraph, even when the line fits its node.
        assertTrue("Cash formula must fit", layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width)
        assertFalse(layout.didOverflowHeight)
        assertFalse(layout.isLineEllipsized(0))
        assertEquals(node.getUnclippedBoundsInRoot(), node.getBoundsInRoot())
        assertEquals(
            listOf(lang.tr(
                "المبلغ المقبوض $received ناقص المبلغ المطلوب $due",
                "Cash received $received minus amount due $due"
            )),
            node.fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        )
        val amount = composeTestRule.onNodeWithTag("payment_change_due_text")
        amount.assertTextContains("\u206624.00 ₪\u2069")

        composeTestRule.runOnIdle { viewModel.updateCashInputText("50.00") }
        composeTestRule.onNode(hasText("\u2069 - \u2066", substring = true)).assertDoesNotExist()
        composeTestRule.onNode(hasText(lang.tr("ناقص", "Short"))).assertExists()
        amount.assertTextContains("\u206626.00 ₪\u2069")
        composeTestRule.onNodeWithTag("complete_sale_button").assertIsNotEnabled()
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_04_peopleCustomerFlow_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                PeopleHubScreen(
                    state = state,
                    customers = {
                        CustomersScreen(
                            state = state,
                            onCustomerClick = {},
                            onOpenAddCustomerDialog = {},
                            onStartSaleForCustomer = {},
                            onQuickCollectPayment = {},
                            onDismissFeedback = {}
                        )
                    },
                    suppliers = {
                        SuppliersScreen(
                            state = state,
                            onSupplierClick = {},
                            onOpenReceivePurchaseDialog = {}
                        )
                    }
                )
            
                }
}
        }

        captureViewToPng("04_people_customer_flow_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun capture_05_compact360_fontScale1_5_stress() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        val p1 = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(p1, 1)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            val currentDensity = LocalDensity.current
            // Inject 1.5x font scale stress testing typography layout guards
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = 1.5f
                )
            ) {
                SmallTraderTheme(darkTheme = false, isRtl = true) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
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
            }
        }

        captureViewToPng("05_compact_catalog_360dp_font1_5_stress.png")

        val names = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag("catalog_name_p_olive_oil", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(names) }
        assertFalse("Show the complete product name", names.single().hasVisualOverflow)

        // 1. CTA bounds assertion: CTA button must be strictly within viewport [0, 780dp]
        val ctaBounds = composeTestRule.onNodeWithTag("review_invoice_button").getBoundsInRoot()
        assertTrue("1.5x font: CTA top must be within viewport", ctaBounds.top >= 0.dp)
        assertTrue("1.5x font: CTA bottom must be within viewport (<= 780dp)", ctaBounds.bottom <= 780.dp)

        // 2. Search bounds assertion: search bar must expand cleanly and remain within viewport
        val searchBounds = composeTestRule.onNodeWithTag("product_search_input").getBoundsInRoot()
        assertTrue("1.5x font: search top must be within viewport", searchBounds.top >= 0.dp)
        assertTrue("1.5x font: search height must be at least 36dp", (searchBounds.bottom - searchBounds.top) >= 36.dp)

        // 3. Currency atomic non-overflow assertion via SemanticsActions.GetTextLayoutResult
        val subtotalResults = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(subtotalResults) }
        assertTrue("1.5x font: Subtotal text layout must be available", subtotalResults.isNotEmpty())
        val subtotalLayout = subtotalResults.first()
        assertTrue("1.5x font: subtotal must not overflow", !subtotalLayout.hasVisualOverflow)
        assertTrue("1.5x font: subtotal must remain single-line (atomic nowrap currency)", subtotalLayout.lineCount == 1)

    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun capture_07_compact360_fontScale2_stress() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        val p1 = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(p1, 1)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            val currentDensity = LocalDensity.current
            // Exercise the compact header and product row at twice the default text scale.
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = 2.0f
                )
            ) {
                SmallTraderTheme(darkTheme = false, isRtl = true) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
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
            }
        }

        captureViewToPng("07_compact_catalog_360dp_font2_stress.png")

        val caption = composeTestRule.onNodeWithTag("sale_search_label", useUnmergedTree = true)
        caption.readable()
        val bounds = caption.getBoundsInRoot()
        assertTrue("Keep the search label inside both margins: $bounds", bounds.left >= 12.dp && bounds.right <= 348.dp)

        val names = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag("catalog_name_p_olive_oil", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(names) }
        assertFalse("Show the complete product name", names.single().hasVisualOverflow)

        // 1. CTA bounds assertion: CTA button must be strictly within viewport [0, 780dp]
        val ctaBounds = composeTestRule.onNodeWithTag("review_invoice_button").getBoundsInRoot()
        assertTrue("2.0x font: CTA top must be within viewport", ctaBounds.top >= 0.dp)
        assertTrue("2.0x font: CTA bottom must be within viewport (<= 780dp)", ctaBounds.bottom <= 780.dp)

        // 2. Search bounds assertion: search bar must expand cleanly and remain within viewport
        val searchBounds = composeTestRule.onNodeWithTag("product_search_input").getBoundsInRoot()
        assertTrue("2.0x font: search top must be within viewport", searchBounds.top >= 0.dp)
        assertTrue("2.0x font: search height must be at least 36dp", (searchBounds.bottom - searchBounds.top) >= 36.dp)

        // 3. Currency atomic non-overflow assertion via SemanticsActions.GetTextLayoutResult
        val subtotalResults = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(subtotalResults) }
        assertTrue("2.0x font: Subtotal text layout must be available", subtotalResults.isNotEmpty())
        val subtotalLayout = subtotalResults.first()
        assertTrue("2.0x font: subtotal must not overflow", !subtotalLayout.hasVisualOverflow)
        assertTrue("2.0x font: subtotal must remain single-line (atomic nowrap currency)", subtotalLayout.lineCount == 1)

    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w393dp-h852dp-xxhdpi")
    fun capture_06_en_dark_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.setLanguage(AppLanguage.EN)

        val p1 = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(p1, 1)

        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = true, isRtl = false) {
                androidx.compose.material3.Surface(modifier = androidx.compose.ui.Modifier.fillMaxSize()) {
                HomeScreen(
                    state = state.copy(isDarkTheme = true, language = AppLanguage.EN),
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
        }

        captureViewToPng("06_home_screen_en_dark_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_08_appShell_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        val homeNodes = composeTestRule.onAllNodesWithTag("home_screen_list").fetchSemanticsNodes()
        val topBarNodes = composeTestRule.onAllNodesWithTag("small_trader_top_bar").fetchSemanticsNodes()

        composeTestRule.onNodeWithTag("hero_new_sale_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_home_tab").assertIsDisplayed()
        captureViewToPng("08_app_shell_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun capture_09_fullApp_360dp_font2_stress() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        val p1 = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.addProductToBasket(p1, 1)
        viewModel.navigateTo(TraderScreen.NEW_SALE)

        composeTestRule.setContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = 2.0f
                )
            ) {
                SmallTraderApp(traderViewModel = viewModel)
            }
        }

        composeTestRule.onNode(hasText("بيع جديد"), useUnmergedTree = true).assertIsDisplayed()
        captureViewToPng("09_full_app_360dp_font2_stress.png")

        val ctaBounds = composeTestRule.onNodeWithTag("review_invoice_button").getBoundsInRoot()
        assertTrue("Full App 2.0x font: CTA top must be within viewport", ctaBounds.top >= 0.dp)
        assertTrue("Full App 2.0x font: CTA bottom must be within viewport (<= 780dp)", ctaBounds.bottom <= 780.dp)
    }


    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_10_invoicesHistory_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.navigateTo(TraderScreen.INVOICES_HISTORY)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        composeTestRule.onNodeWithTag("invoices_history_screen").assertIsDisplayed()
        captureViewToPng("10_invoices_history_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_11_inventoryCatalog_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.navigateTo(TraderScreen.PRODUCTS_CATALOG)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        composeTestRule.onNodeWithTag("products_catalog_screen").assertIsDisplayed()
        captureViewToPng("11_inventory_catalog_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_12_productDetail_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        val product = viewModel.uiState.value.products.first { it.id == "p_olive_oil" }
        viewModel.selectProductForDetail(product)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        composeTestRule.onNodeWithTag("product_detail_screen").assertIsDisplayed()
        captureViewToPng("12_product_detail_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_13_peopleHubPager_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.navigateTo(TraderScreen.PEOPLE)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        composeTestRule.onNodeWithTag("people_hub_segmented_control").assertIsDisplayed()
        captureViewToPng("13_people_hub_pager_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_14_settings_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.navigateTo(TraderScreen.BUSINESS_SETTINGS)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        composeTestRule.onNodeWithTag("business_settings_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_phone_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_tax_id_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_theme_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_language_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_open_printer_button").assertIsDisplayed()
        captureViewToPng("14_settings_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_15_profile_ar_light_393dp() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.navigateTo(TraderScreen.USER_PROFILE)

        composeTestRule.setContent {
            SmallTraderApp(traderViewModel = viewModel)
        }

        composeTestRule.onNodeWithTag("user_profile_screen").assertIsDisplayed()
        captureViewToPng("15_profile_ar_light_393dp.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun capture_16_fullApp_home_360dp_font2_stress() {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        composeTestRule.setContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = 2.0f
                )
            ) {
                SmallTraderApp(traderViewModel = viewModel)
            }
        }

        captureViewToPng("16_full_app_home_360dp_font2_stress.png")
        composeTestRule.onNodeWithTag("hero_new_sale_button").assertIsDisplayed()

        val home = composeTestRule.onNodeWithTag("home_screen_list")
        home.performScrollToKey("today")
        val viewport = home.getBoundsInRoot()

        fun assertFullyVisible(name: String, node: SemanticsNodeInteraction) {
            node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertEquals("$name is clipped", bounds, node.getBoundsInRoot())
            assertTrue(
                "$name must fit inside Home $viewport and the 360 × 780dp screen, got $bounds",
                bounds.left >= viewport.left && bounds.top >= viewport.top &&
                    bounds.right <= viewport.right && bounds.bottom <= viewport.bottom &&
                    bounds.left >= 0.dp && bounds.top >= 0.dp &&
                    bounds.right <= 360.dp && bounds.bottom <= 780.dp
            )
        }

        fun assertFullText(name: String, node: SemanticsNodeInteraction, expected: String) {
            assertFullyVisible(name, node)
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            assertEquals("$name must expose its text layout", 1, results.size)
            val layout = results.single()
            assertEquals(name, expected, layout.layoutInput.text.text)
            assertEquals("$name font scale", 2f, layout.layoutInput.density.fontScale, 0f)
            assertFalse(
                "$name overflows at ${layout.size}, " +
                    "paragraph ${layout.multiParagraph.width} × ${layout.multiParagraph.height}, " +
                    "lines ${layout.lineCount}, constraints ${layout.layoutInput.constraints}, " +
                    "width ${layout.didOverflowWidth}, height ${layout.didOverflowHeight}",
                layout.hasVisualOverflow
            )
            assertFalse("$name is truncated", (0 until layout.lineCount).any { layout.isLineEllipsized(it) })
        }

        val heading = composeTestRule.onNode(
            hasText("اليوم") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                hasAnyAncestor(hasTestTag("home_screen_list")),
            useUnmergedTree = true
        )
        assertFullText("Today heading", heading, "اليوم")
        val date = composeTestRule.onNodeWithTag("home_date_text", useUnmergedTree = true)
        assertFullText("Home date", date, "\u2066${viewModel.uiState.value.todayDate}\u2069")

        // The sales summary can put the action below the fold at 2×.
        val reports = composeTestRule.onNodeWithTag("home_reports_button")
        reports.performScrollTo().assertIsEnabled().assertHasClickAction()
        assertFullyVisible("Reports button", reports)
        val label = composeTestRule.onNode(
            hasText("التقارير") and hasAnyAncestor(hasTestTag("home_reports_button")),
            useUnmergedTree = true
        )
        assertFullText("Reports label", label, "التقارير")
        reports.performClick()
        composeTestRule.onNodeWithTag("financial_reports_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("reports_today_sales_total").assertIsDisplayed()
    }

    // =========================================================================
    // 17. Navigation Bar Multi-Scale & Density Verification (17, 18, 19, Matrix)
    // =========================================================================

    private fun verifyNavigationBarBottomScaffold(
        scenario: String,
        fontScale: Float,
        language: AppLanguage,
        isDark: Boolean,
        screenWidthDp: Int,
        screenHeightDp: Int,
        saveFileName: String? = null
    ) {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)
        viewModel.setLanguage(language)
        if (isDark) {
            viewModel.toggleTheme()
        }

        val navTags = listOf("nav_home_tab", "nav_invoices_tab", "nav_quick_add", "nav_inventory_tab", "nav_people_tab")
        val labelTags = listOf("nav_home_label", "nav_invoices_label", "nav_inventory_label", "nav_people_label")

        composeTestRule.setContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = fontScale
                )
            ) {
                SmallTraderTheme(darkTheme = isDark, isRtl = language.isRtl) {
                    androidx.compose.material3.Scaffold(
                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                        bottomBar = {
                            SmallTraderBottomBar(
                                state = viewModel.uiState.value,
                                onSelectScreen = {},
                                onOpenQuickActions = {}
                            )
                        }
                    ) { _ ->
                        androidx.compose.foundation.layout.Box(
                            modifier = androidx.compose.ui.Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        // 1. Minimum touch bounds >= 48dp and positioned cleanly within bottom scaffold shell
        val boundsList = mutableListOf<androidx.compose.ui.unit.DpRect>()
        for (tag in navTags) {
            val node = composeTestRule.onNodeWithTag(tag)
            node.assertExists()
            node.assertIsDisplayed()
            val bounds = node.getBoundsInRoot()
            boundsList.add(bounds)
            val w = bounds.right - bounds.left
            val h = bounds.bottom - bounds.top
            assertTrue("[$scenario $tag scale=$fontScale] height ($h) must be >= 48.dp", h >= 48.dp)
            assertTrue("[$scenario $tag scale=$fontScale] width ($w) must be >= 48.dp", w >= 48.dp)
            assertTrue("[$scenario $tag scale=$fontScale] bottom must be within screen height ($screenHeightDp dp)", bounds.bottom <= screenHeightDp.dp + 2.dp)
            assertTrue("[$scenario $tag scale=$fontScale] top must not clip top of screen (at bottom scaffold)", bounds.top >= 0.dp)
        }

        // 2. No overlaps between adjacent navigation items
        val sortedByLeft = boundsList.sortedBy { it.left.value }
        for (i in 0 until sortedByLeft.size - 1) {
            val current = sortedByLeft[i]
            val next = sortedByLeft[i + 1]
            assertTrue(
                "[$scenario scale=$fontScale] Navigation items must not overlap: right (${current.right}) <= next left (${next.left})",
                current.right <= next.left + 1.dp
            )
        }

        // 3. Label TextLayoutResult: No visual overflow AND no mid-word break (strictly 1 line)
        val fontSizes = mutableSetOf<androidx.compose.ui.unit.TextUnit>()
        for (labelTag in labelTags) {
            val results = mutableListOf<TextLayoutResult>()
            composeTestRule.onNodeWithTag(labelTag, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            assertTrue("[$scenario $labelTag scale=$fontScale] TextLayoutResult must be available", results.isNotEmpty())
            val layout = results.first()
            fontSizes.add(layout.layoutInput.style.fontSize)
            println("DEBUG_LAYOUT: tag=$labelTag hasOverflow=${layout.hasVisualOverflow} lineCount=${layout.lineCount} size=${layout.size} multiH=${layout.multiParagraph.height} multiW=${layout.multiParagraph.width}")
            assertFalse(
                "[$scenario $labelTag scale=$fontScale] Label must NOT have visual overflow (size=${layout.size}, multiW=${layout.multiParagraph.width}, multiH=${layout.multiParagraph.height})",
                layout.hasVisualOverflow
            )
            assertEquals(
                "[$scenario $labelTag scale=$fontScale] Label must remain on a single line (no midword break)",
                1,
                layout.lineCount
            )
        }

        assertEquals(1, fontSizes.size)
        if (saveFileName != null) {
            captureViewToPng(saveFileName)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun capture_17_nav_360dp_font2_ar_stress() {
        verifyNavigationBarBottomScaffold(
            scenario = "17_nav_360dp_font2_ar_stress",
            fontScale = 2.0f,
            language = AppLanguage.AR,
            isDark = false,
            screenWidthDp = 360,
            screenHeightDp = 780,
            saveFileName = "17_nav_360dp_font2_ar_stress.png"
        )
    }

    @Test @Config(sdk = [35], qualifiers = "en-rUS-w360dp-h780dp-mdpi")
    fun navEnglishDoubleSize() {
        verifyNavigationBarBottomScaffold("nav-en-360dp-200", 2f, AppLanguage.EN, false, 360, 780,
            "nav-en-360dp-200.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w393dp-h852dp-xxhdpi")
    fun capture_18_nav_393dp_font1_5_en() {
        verifyNavigationBarBottomScaffold(
            scenario = "18_nav_393dp_font1_5_en",
            fontScale = 1.5f,
            language = AppLanguage.EN,
            isDark = false,
            screenWidthDp = 393,
            screenHeightDp = 852,
            saveFileName = "18_nav_393dp_font1_5_en.png"
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h852dp-xxhdpi")
    fun capture_19_nav_393dp_font1_ar() {
        verifyNavigationBarBottomScaffold(
            scenario = "19_nav_393dp_font1_ar",
            fontScale = 1.0f,
            language = AppLanguage.AR,
            isDark = false,
            screenWidthDp = 393,
            screenHeightDp = 852,
            saveFileName = "19_nav_393dp_font1_ar.png"
        )
    }

    private fun runDynamicMatrixTest(
        scenarioPrefix: String,
        screenWidthDp: Int,
        screenHeightDp: Int
    ) {
        val repo = OfflineDemoTraderRepository()
        val viewModel = TraderViewModel(repo)

        val navTags = listOf("nav_home_tab", "nav_invoices_tab", "nav_quick_add", "nav_inventory_tab", "nav_people_tab")
        val labelTags = listOf("nav_home_label", "nav_invoices_label", "nav_inventory_label", "nav_people_label")

        val currentFontScale = androidx.compose.runtime.mutableStateOf(1.0f)
        val currentLang = androidx.compose.runtime.mutableStateOf(AppLanguage.AR)
        val currentIsDark = androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            val currentDensity = LocalDensity.current
            val state by viewModel.uiState.collectAsState()
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = currentDensity.density,
                    fontScale = currentFontScale.value
                )
            ) {
                SmallTraderTheme(darkTheme = currentIsDark.value, isRtl = currentLang.value.isRtl) {
                    androidx.compose.material3.Scaffold(
                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                        bottomBar = {
                            SmallTraderBottomBar(
                                state = state,
                                onSelectScreen = {},
                                onOpenQuickActions = {}
                            )
                        }
                    ) { _ ->
                        androidx.compose.foundation.layout.Box(
                            modifier = androidx.compose.ui.Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
            for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
                for (isDark in listOf(false, true)) {
                    val scenario = "${scenarioPrefix}_${lang.name.lowercase()}_scale${fontScale}_dark$isDark"
                    composeTestRule.runOnIdle {
                        currentFontScale.value = fontScale
                        currentLang.value = lang
                        currentIsDark.value = isDark
                        viewModel.setLanguage(lang)
                        if (viewModel.uiState.value.isDarkTheme != isDark) {
                            viewModel.toggleTheme()
                        }
                    }
                    composeTestRule.waitForIdle()

                    // 1. Minimum touch bounds >= 48dp and within bottom shell viewport
                    val boundsList = mutableListOf<androidx.compose.ui.unit.DpRect>()
                    for (tag in navTags) {
                        val node = composeTestRule.onNodeWithTag(tag)
                        node.assertExists()
                        node.assertIsDisplayed()
                        val bounds = node.getBoundsInRoot()
                        boundsList.add(bounds)
                        val w = bounds.right - bounds.left
                        val h = bounds.bottom - bounds.top
                        assertTrue("[$scenario $tag scale=$fontScale] height ($h) must be >= 48.dp", h >= 48.dp)
                        assertTrue("[$scenario $tag scale=$fontScale] width ($w) must be >= 48.dp", w >= 48.dp)
                        assertTrue("[$scenario $tag scale=$fontScale] bottom must be within screen height ($screenHeightDp dp)", bounds.bottom <= screenHeightDp.dp + 2.dp)
                        assertTrue("[$scenario $tag scale=$fontScale] top must not clip top of screen", bounds.top >= 0.dp)
                    }

                    // 2. No overlaps between adjacent navigation items
                    val sortedByLeft = boundsList.sortedBy { it.left.value }
                    for (i in 0 until sortedByLeft.size - 1) {
                        val current = sortedByLeft[i]
                        val next = sortedByLeft[i + 1]
                        assertTrue(
                            "[$scenario scale=$fontScale] Navigation items must not overlap: right (${current.right}) <= next left (${next.left})",
                            current.right <= next.left + 1.dp
                        )
                    }

                    // 3. Label TextLayoutResult: No visual overflow AND no mid-word break (strictly 1 line)
                    for (labelTag in labelTags) {
                        val results = mutableListOf<TextLayoutResult>()
                        composeTestRule.onNodeWithTag(labelTag, useUnmergedTree = true)
                            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                        assertTrue("[$scenario $labelTag scale=$fontScale] TextLayoutResult must be available", results.isNotEmpty())
                        val layout = results.first()
                        assertFalse(
                            "[$scenario $labelTag scale=$fontScale] Label must NOT have visual overflow (size=${layout.size}, multiW=${layout.multiParagraph.width}, multiH=${layout.multiParagraph.height})",
                            layout.hasVisualOverflow
                        )
                        assertEquals(
                            "[$scenario $labelTag scale=$fontScale] Label must remain on a single line (no midword break)",
                            1,
                            layout.lineCount
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w360dp-h780dp-xhdpi")
    fun matrix_20_nav_360dp_full_matrix_stress() {
        runDynamicMatrixTest("matrix_360dp", 360, 780)
    }

    @Test
    @Config(sdk = [35], qualifiers = "en-rUS-w393dp-h852dp-xxhdpi")
    fun matrix_21_nav_393dp_full_matrix_stress() {
        runDynamicMatrixTest("matrix_393dp", 393, 852)
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
    fun statementInvoiceKeepsItsNameAndCode() {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        model.selectCustomerForDetail(model.uiState.value.customers.first { !it.isWalkIn })
        val settings = androidx.compose.runtime.mutableStateOf(Triple(AppLanguage.AR, false, 1f))
        composeTestRule.setContent {
            val (lang, dark, scale) = settings.value
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                SmallTraderTheme(darkTheme = dark, isRtl = lang.isRtl) {
                    com.example.ui.screens.CustomerDetailScreen(
                        model.uiState.value.copy(language = lang), onBack = null,
                        onOpenPaymentDialog = {}, onStartSaleForCustomer = {}, onOpenInvoice = {}
                    )
                }
            }
        }
        for (lang in AppLanguage.entries) for (dark in listOf(false, true)) for (scale in listOf(1f, 1.5f, 2f)) {
            composeTestRule.runOnIdle { settings.value = Triple(lang, dark, scale) }
            composeTestRule.onNode(hasScrollToIndexAction()).performScrollToKey("transaction_history_heading")
            assertHeading(lang.tr("سجل الفواتير والحركات", "Transaction History"))
            val tag = "balance_invoice_link"
            val state = model.uiState.value
            val tx = state.customerTransactions.first { entry ->
                entry.customerId == state.selectedCustomerForDetail?.id &&
                    state.invoices.any { it.invoiceNumber == entry.invoiceNumber }
            }
            composeTestRule.onNode(hasScrollToIndexAction()).performScrollToKey(tx.id)
            val label = tx.type(lang)
            val reference = "#INV-${tx.invoiceNumber}"
            assertTrue(label.contains(reference))
            composeTestRule.onNode(hasText(label.replace(reference, "\u2066$reference\u2069")),
                useUnmergedTree = true).assertExists()
            val date = mutableListOf<TextLayoutResult>()
            composeTestRule.onNode(hasText(tx.date) and hasAnyAncestor(hasTestTag("customer_tx_${tx.id}")),
                useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(date) }
            assertEquals(androidx.compose.ui.text.style.ResolvedTextDirection.Ltr, date.single().getParagraphDirection(0))
            val link = composeTestRule.onAllNodesWithTag(tag)[0].performScrollTo()
                .assertHasClickAction().assertHeightIsAtLeast(48.dp).assertIsDisplayed()
            assertEquals(link.getUnclippedBoundsInRoot(), link.getBoundsInRoot())
            val result = mutableListOf<TextLayoutResult>()
            val word = lang.tr("فاتورة", "Invoice")
            composeTestRule.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and hasText(word, substring = true),
                useUnmergedTree = true)[0].performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
            val layout = result.single()
            val text = layout.layoutInput.text.text
            assertTrue(text.startsWith("$word \u2066INV-") && text.endsWith("\u2069"))
            // Intrinsic measurements can report overflow for an RTL paragraph.
            // Inspect each painted line, including the isolated invoice code.
            assertFalse("$lang $scale $text", layout.didOverflowHeight)
            for (line in 0 until layout.lineCount) {
                assertFalse(layout.isLineEllipsized(line))
                assertTrue("$lang $scale $text", layout.getLineLeft(line) >= -1f)
                assertTrue("$lang $scale $text", layout.getLineRight(line) <= layout.size.width + 1f)
            }
            assertEquals(layout.getLineForOffset(0), layout.getLineForOffset(word.lastIndex))
            assertEquals(layout.getLineForOffset(text.indexOf("INV-")), layout.getLineForOffset(text.length - 2))
            if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                captureViewToPng("statement-${lang.code}-${if (dark) "dark" else "light"}-320dp-${(scale * 100).toInt()}.png")
            }
            assertRunningBalance(tx.id, lang.tr(
                "الرصيد بعدها: عليه \u2066185.00 ₪\u2069",
                "Balance after: Owes \u2066185.00 ₪\u2069"
            ))
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w280dp-h640dp-port-mdpi")
    fun narrowStatementKeepsLongBalancesAndCreditReadableAtDoubleText() {
        // Align the Robolectric frame clock with Compose lazy-list prefetch before the touch gestures.
        val offset = System.nanoTime() - android.os.SystemClock.elapsedRealtimeNanos()
        if (offset > 0) org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofNanos(offset))
        val model = TraderViewModel(OfflineDemoTraderRepository())
        model.selectCustomerForDetail(model.uiState.value.customers.first { !it.isWalkIn })
        val state = model.uiState.value
        val tx = state.customerTransactions.first { it.customerId == state.selectedCustomerForDetail?.id }
        val settings = androidx.compose.runtime.mutableStateOf(Triple(AppLanguage.EN, false, tx))
        composeTestRule.setContent {
            val (lang, dark, entry) = settings.value
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(darkTheme = dark, isRtl = lang.isRtl) {
                    com.example.ui.screens.CustomerDetailScreen(
                        state.copy(language = lang, customerTransactions = listOf(entry)), onBack = null,
                        onOpenPaymentDialog = {}, onStartSaleForCustomer = {}, onOpenInvoice = {}
                    )
                }
            }
        }
        for (lang in AppLanguage.entries) for (dark in listOf(false, true)) {
            fun check(amount: String?, currency: String, label: String, long: Boolean = false) {
                val entry = tx.copy(runningBalanceExact = amount?.toBigDecimal(), currency = currency)
                composeTestRule.runOnIdle { settings.value = Triple(lang, dark, entry) }
                composeTestRule.onNode(hasScrollToIndexAction()).performScrollToKey(entry.id)
                if (long) {
                    val theme = if (dark) "dark" else "light"
                    assertLongBalance(entry.id, label, "statement-long-${lang.code}-$theme-280dp-200-$currency")
                } else {
                    assertRunningBalance(entry.id, label)
                }
            }
            check(null, "ILS", lang.tr("الرصيد بعدها: غير متاح", "Balance after: Unavailable"))
            check("0", "ILS", lang.tr("الرصيد بعدها: خالص (\u20660.00 ₪\u2069)", "Balance after: Settled (\u20660.00 ₪\u2069)"))
            check("-0.001", "JOD", lang.tr("الرصيد بعدها: له \u2066< 0.01 JOD\u2069", "Balance after: In credit \u2066< 0.01 JOD\u2069"))
            check("-1234.50", "USD", lang.tr(
                "الرصيد بعدها: له \u20661,234.50 USD\u2069",
                "Balance after: In credit \u20661,234.50 USD\u2069"
            ))
            check("1234567890123.45", "ILS", lang.tr(
                "الرصيد بعدها: عليه \u20661,234,567,890,123.45 ₪\u2069",
                "Balance after: Owes \u20661,234,567,890,123.45 ₪\u2069"
            ), long = true)
            check("-1234567890123.45", "USD", lang.tr(
                "الرصيد بعدها: له \u20661,234,567,890,123.45 USD\u2069",
                "Balance after: In credit \u20661,234,567,890,123.45 USD\u2069"
            ), long = true)
        }
    }

    private fun assertRunningBalance(id: String, expected: String) {
        val layout = composeTestRule.onNode(
            hasAnyAncestor(hasTestTag("customer_tx_$id")) and hasText(expected), useUnmergedTree = true
        ).performScrollTo().assertTextEquals(expected).readable()
        val drawn = layout.layoutInput.text.text
        assertEquals(expected, drawn.replace('\u00a0', ' '))
        val first = expected.indexOf('\u2066') + 1
        if (first == 0) return
        val last = expected.indexOf('\u2069') - 1
        assertEquals(expected, layout.getLineForOffset(first), layout.getLineForOffset(last))
        for (index in first..last) {
            if (expected[index] == ' ') continue
            val box = layout.getBoundingBox(index)
            assertTrue("$expected at $index", box.width > 0 && box.height > 0)
            assertTrue("$expected at $index", box.left >= -1f && box.right <= layout.multiParagraph.width + 1f)
            assertTrue("$expected at $index", box.top >= -1f && box.bottom <= layout.size.height + 1f)
            if (index > first && layout.getLineForOffset(index) == layout.getLineForOffset(index - 1)) {
                assertTrue("$expected at $index", layout.getBoundingBox(index - 1).left < box.left)
            }
        }
    }

    private fun assertLongBalance(id: String, expected: String, name: String) {
        val row = hasAnyAncestor(hasTestTag("customer_tx_$id"))
        val text = composeTestRule.onNode(row and hasText(expected), useUnmergedTree = true)
            .assertIsDisplayed().assertTextEquals(expected)
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        assertEquals(expected, 1, layout.lineCount)
        assertFalse(layout.isLineEllipsized(0))
        val amount = expected.substring(expected.indexOf('\u2066'))
        assertEquals(amount, layout.layoutInput.text.text.replace('\u00a0', ' '))
        val scroller = composeTestRule.onNode(
            row and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange),
            useUnmergedTree = true
        ).assertHeightIsAtLeast(48.dp)
        val axis = scroller.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange]
        assertTrue(axis.maxValue() > 0)
        val positions = amount.indices.filter { amount[it] !in "\u2066\u2069 " }
        for ((a, b) in positions.zipWithNext()) {
            assertTrue(amount, layout.getBoundingBox(a).left < layout.getBoundingBox(b).left)
        }
        fun visible(): Set<Int> {
            val node = text.fetchSemanticsNode()
            val view = node.boundsInRoot
            return positions.filterTo(mutableSetOf()) {
                val glyph = layout.getBoundingBox(it).translate(node.positionInRoot)
                glyph.width > 0 && glyph.height > 0 && glyph.left >= view.left - 1 && glyph.right <= view.right + 1 &&
                    glyph.top >= view.top - 1 && glyph.bottom <= view.bottom + 1
            }
        }
        fun capture(edge: String) {
            if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) captureViewToPng("$name-$edge.png")
        }
        assertEquals(0f, axis.value(), 1f)
        val first = visible()
        assertTrue(expected, first.containsAll(positions.take(5)))
        capture("start")
        scroller.performTouchInput { swipeLeft() }
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()
        assertEquals(axis.maxValue(), axis.value(), 1f)
        val last = visible()
        assertTrue(expected, last.containsAll(positions.filter { it >= amount.indexOf('.') }))
        assertTrue(expected, (first + last).containsAll(positions))
        text.assertTextEquals(expected)
        capture("end")
        scroller.performTouchInput { swipeRight() }
        composeTestRule.mainClock.advanceTimeBy(500)
        composeTestRule.waitForIdle()
        assertEquals(0f, axis.value(), 1f)
        assertEquals(first, visible())
    }

    @Test @Config(sdk = [35], qualifiers = "w360dp-h800dp-port-mdpi")
    fun expandedHomeSeparatesCurrentBalancesFromToday() {
        val session = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf(
            "reports.financial.view", "customers.view", "money.cash.view", "vendors.view",
            "purchasing.cost.view", "vendors.statement.view", "sales.invoice.view"
        ))
        val settings = androidx.compose.runtime.mutableStateOf(AppLanguage.AR to false)
        composeTestRule.setContent {
            val (lang, dark) = settings.value
            SmallTraderTheme(darkTheme = dark, isRtl = lang.isRtl) {
                androidx.compose.material3.Surface(
                    androidx.compose.ui.Modifier.fillMaxSize(),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.background
                ) {
                    HomeScreen(TraderUiState(language = lang, currentSession = session, liveHomeMetrics = postedHomeSample(lang)),
                        {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        composeTestRule.onNodeWithTag("home_summary_toggle").performClick()
        for (lang in AppLanguage.entries) for (dark in listOf(false, true)) {
            composeTestRule.runOnIdle { settings.value = lang to dark }
            composeTestRule.onNode(hasText(lang.tr("الأرصدة الحالية", "Current balances"))).assertIsDisplayed()
            composeTestRule.onNodeWithTag("recent_invoice_1048").assertIsDisplayed()
            for (amount in listOf("72.00", "43.10", "100.00")) {
                composeTestRule.onNode(hasText("\u2066$amount USD\u2069")).assertIsDisplayed()
            }
            if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                captureViewToPng("balances-${lang.code}-${if (dark) "dark" else "light"}-360dp.png")
            }
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h470dp-port-mdpi")
    fun shortBasketPhone() = shortBasket(320)

    @Test @Config(sdk = [35], qualifiers = "w640dp-h320dp-land-mdpi")
    fun shortBasketLandscape() = shortBasket(640)

    private fun shortBasket(width: Int) {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        model.addProductToBasket(model.uiState.value.products.first { it.id == "p_olive_oil" }, 1)
        val settings = androidx.compose.runtime.mutableStateOf(AppLanguage.AR to false)
        val inset = androidx.compose.runtime.mutableStateOf(0.dp)
        var reviews = 0
        composeTestRule.setContent {
            val (lang, dark) = settings.value
            androidx.compose.runtime.key(lang, dark) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    SmallTraderTheme(darkTheme = dark, isRtl = lang.isRtl) {
                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(bottom = inset.value)) {
                            NewSaleScreen(model.uiState.value.copy(language = lang), {}, {}, {}, {}, {}, {}, {}, {}, { reviews++ })
                        }
                    }
                }
            }
        }
        for (lang in AppLanguage.entries) for (dark in listOf(false, true)) {
            composeTestRule.runOnIdle { settings.value = lang to dark }
            val review = composeTestRule.onNodeWithTag("review_invoice_button")
            for (resized in listOf(false, true)) {
                if (resized) {
                    composeTestRule.onNodeWithTag("product_search_input").performScrollTo().performClick()
                    composeTestRule.runOnIdle { inset.value = 48.dp }
                }
                review.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
                assertEquals(review.getUnclippedBoundsInRoot(), review.getBoundsInRoot())
                val subtotal = composeTestRule.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
                    .assertIsDisplayed()
                assertEquals("subtotal", subtotal.getUnclippedBoundsInRoot(), subtotal.getBoundsInRoot())
                checkControl("inc_product_p_olive_oil")
                checkControl("dec_product_p_olive_oil")
                checkControl("sale_scan_barcode_button")
                if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                    val stage = if (resized) "resized" else "rest"
                    captureViewToPng("basket-${lang.code}-${if (dark) "dark" else "light"}-${width}dp-200-$stage.png")
                }
                review.performClick()
            }
            composeTestRule.runOnIdle { inset.value = 0.dp }
        }
        composeTestRule.runOnIdle { assertEquals(8, reviews) }
    }

    @Test @Config(sdk = [35], qualifiers = "w960dp-h600dp-land-mdpi")
    fun wideShellRetainsSearchAcrossKeyboardThreshold() = checkSaleShell(240)

    @Test @Config(sdk = [35], qualifiers = "w320dp-h470dp-port-mdpi")
    fun narrowShellRetainsReviewWithKeyboard() = checkSaleShell(270)

    private fun assertHeading(text: String) {
        composeTestRule.onNode(hasText(text) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertIsDisplayed()
    }

    private fun checkControl(tag: String): SemanticsNodeInteraction {
        val button = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)
            .assertIsDisplayed().assertHasClickAction().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        assertEquals(tag, button.getUnclippedBoundsInRoot(), button.getBoundsInRoot())
        return button
    }

    @Test @Config(sdk = [35], qualifiers = "w640dp-h320dp-land-mdpi")
    fun landscapeShellRetainsControlsWithKeyboard() = checkSaleShell(96)

    private fun checkSaleShell(insetDp: Int) {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        val bottom = androidx.compose.runtime.mutableStateOf(0.dp)
        composeTestRule.setContent {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(bottom = bottom.value)) {
                SmallTraderApp(traderViewModel = model)
            }
        }
        composeTestRule.runOnIdle { model.navigateTo(TraderScreen.NEW_SALE) }
        val search = composeTestRule.onNodeWithTag("product_search_input")
        search.performScrollTo().performClick().assertIsFocused()
        val id = model.uiState.value.filteredProducts.first().id
        for (space in listOf(0, insetDp, 0)) {
            composeTestRule.runOnIdle { bottom.value = space.dp }
            search.assertIsDisplayed().assertIsFocused()
            checkControl("sale_scan_barcode_button")
            val add = checkControl("add_product_$id")
            if (space > 0 && System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                captureViewToPng("sale-shell-empty-inset-$space.png")
            }
            add.performClick()
            checkControl("inc_product_$id").performClick()
            checkControl("dec_product_$id").performClick()
            checkControl("review_invoice_button")
            checkControl("sale_scan_barcode_button")
            if (space > 0 && System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                captureViewToPng("sale-shell-inset-$space.png")
            }
            checkControl("dec_product_$id").performClick()
            checkControl("add_product_$id")
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h470dp-port-mdpi")
    fun phoneShellDoubleText() = checkLargeSaleShell(320, listOf(96, 240, 270))

    @Test @Config(sdk = [35], qualifiers = "w640dp-h320dp-land-mdpi")
    fun landscapeShellDoubleText() = checkLargeSaleShell(640, listOf(96))

    private fun checkLargeSaleShell(width: Int, insets: List<Int>) {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        val bottom = androidx.compose.runtime.mutableStateOf(0.dp)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(bottom = bottom.value)) {
                    SmallTraderApp(traderViewModel = model)
                }
            }
        }
        composeTestRule.runOnIdle { model.navigateTo(TraderScreen.NEW_SALE) }
        val product = model.uiState.value.products.first { it.id == "p_olive_oil" }
        val search = composeTestRule.onNodeWithTag("product_search_input")
        val list = composeTestRule.onNodeWithTag("product_catalog_list")
        fun fullyVisible(tag: String, scroll: Boolean = false): SemanticsNodeInteraction {
            val node = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)
            if (scroll) {
                // Scroll the outer drawer first. A nested list cannot uncover its own clipped viewport.
                val scrollers = composeTestRule.onAllNodes(
                    hasScrollAction() and hasAnyDescendant(hasTestTag(tag)), useUnmergedTree = true
                )
                repeat(scrollers.fetchSemanticsNodes().size) { index ->
                    val viewport = scrollers[index]
                    val offset = node.getUnclippedBoundsInRoot().top - viewport.getBoundsInRoot().top
                    if (node.getBoundsInRoot() != node.getUnclippedBoundsInRoot()) {
                        viewport.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, offset.value) }
                    }
                }
            }
            node.assertIsDisplayed()
            assertEquals(tag, node.getUnclippedBoundsInRoot(), node.getBoundsInRoot())
            return node
        }
        for (lang in AppLanguage.entries) for (inset in insets) {
            fun capture(stage: String) {
                if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                    captureViewToPng("pos-${lang.code}-${width}dp-200-${inset}-$stage.png")
                }
            }
            composeTestRule.runOnIdle {
                model.setLanguage(lang)
                model.clearSearchQuery()
            }
            search.performScrollTo().performClick().assertIsFocused()
            composeTestRule.runOnIdle { bottom.value = inset.dp }
            checkControl("sale_scan_barcode_button")
            capture("header")
            val switchLabel = composeTestRule.onNode(hasText(lang.tr("EN", "عربي")) and
                hasAnyAncestor(hasTestTag("top_bar_language_button")), useUnmergedTree = true)
            val layout = mutableListOf<TextLayoutResult>()
            switchLabel.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            val switchText = layout.single()
            // The intrinsic RTL paragraph can span the parent. Check the painted caption.
            assertEquals(1, switchText.lineCount)
            assertFalse(switchText.didOverflowHeight)
            assertFalse(switchText.isLineEllipsized(0))
            assertEquals(switchText.layoutInput.text.length, switchText.getLineEnd(0))
            assertTrue(switchText.getLineLeft(0) >= -1f)
            assertTrue(switchText.getLineRight(0) <= switchText.size.width + 1f)
            assertEquals(switchLabel.getUnclippedBoundsInRoot(), switchLabel.getBoundsInRoot())
            fullyVisible("sale_search_hint").readable()
            checkControl("add_product_p_olive_oil")
            capture("empty")
            val query = product.barcode
            search.performTextInput(query)
            composeTestRule.onNodeWithTag("sale_search_icon", useUnmergedTree = true).assertDoesNotExist()
            val editor = search.fetchSemanticsNode().boundsInRoot
            val clear = checkControl("clear_search_button").assertWidthIsAtLeast(48.dp)
            val trailing = clear.fetchSemanticsNode().boundsInRoot
            val scanner = checkControl("sale_scan_barcode_button").assertWidthIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(if (lang.isRtl) scanner.right <= trailing.left else trailing.right <= scanner.left)
            // Both compact mdpi hosts reserve 12dp at the text edge, including for the RTL caret.
            val room = (if (lang.isRtl) editor.right - trailing.right else trailing.left - editor.left) - 12f
            val result = mutableListOf<TextLayoutResult>()
            search.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
            val digits = result.single()
            assertEquals(13, query.length)
            assertEquals(query, digits.layoutInput.text.text)
            assertEquals(1, digits.lineCount)
            assertFalse(digits.isLineEllipsized(0))
            assertEquals(query.length, digits.getLineEnd(0))
            val first = digits.getBoundingBox(0)
            val last = digits.getBoundingBox(query.lastIndex)
            assertTrue("Barcode should read left to right", first.left < last.left)
            for (index in query.indices) {
                val box = digits.getBoundingBox(index)
                assertTrue("Digit $index in $box", box.width > 0f && box.left >= -1f &&
                    box.right <= digits.size.width + 1f && box.top >= -1f && box.bottom <= digits.size.height + 1f)
            }
            val caret = digits.getCursorRect(query.length)
            assertTrue("Cursor should follow the last digit", caret.left >= last.right - 1f)
            assertTrue("Barcode needs ${caret.right - first.left}px in $room", caret.right - first.left <= room)
            clear.performTouchInput { click() }
            search.assertTextContains("")
            fullyVisible("sale_search_icon")
            clear.assertDoesNotExist()
            checkControl("sale_scan_barcode_button").assertWidthIsAtLeast(48.dp)
            search.performClick().performTextInput(query)
            composeTestRule.waitUntil(5000) { model.uiState.value.filteredProducts.singleOrNull()?.id == product.id }
            fullyVisible("catalog_price_p_olive_oil", scroll = true).assertTextContains("38.00", substring = true)
            list.performScrollToIndex(0)
            checkControl("add_product_p_olive_oil").performClick()
            checkControl("inc_product_p_olive_oil").performClick()
            checkControl("dec_product_p_olive_oil").performClick()
            fullyVisible("qty_product_p_olive_oil").assertTextContains("1")
            checkControl("sale_scan_barcode_button")
            checkControl("review_invoice_button")
            search.assertIsFocused()
            capture("selected")
            fullyVisible("product_unit_price_p_olive_oil", scroll = true).assertTextContains("38.00", substring = true)
            capture("price")
            fullyVisible("product_basket_total_p_olive_oil", scroll = true)
                .assertTextContains(lang.tr("مجموع السطر", "Line total"), substring = true)
            capture("line-total")
            list.performScrollToIndex(0)
            composeTestRule.runOnIdle { bottom.value = 0.dp }
            search.assertIsFocused()
            fullyVisible("catalog_name_p_olive_oil").assertTextEquals(product.name(lang)).readable()
            fullyVisible("basket_subtotal_text").assertTextContains("38.00", substring = true)
            capture("restored")
            checkControl("toggle_basket_drawer_button").performClick()
            list.assertDoesNotExist()
            for (action in listOf("inc", "dec")) {
                composeTestRule.onNodeWithTag("${action}_product_p_olive_oil", useUnmergedTree = true).assertDoesNotExist()
            }
            checkControl("basket_return_to_products")
            fullyVisible("basket_name_p_olive_oil", scroll = true).assertTextContains(product.name(lang))
            capture("name")
            fullyVisible("basket_pack_label", scroll = true).assertTextContains(product.unit(lang), substring = true)
            capture("pack")
            fullyVisible("basket_price_p_olive_oil", scroll = true)
                .assertTextContains("\u206638.00\u00A0₪\u2069 × 1 = \u206638.00\u00A0₪\u2069").readable()
            capture("details")
            fullyVisible("basket_inc_p_olive_oil", scroll = true)
            checkControl("basket_remove_p_olive_oil")
            checkControl("basket_dec_p_olive_oil")
            checkControl("basket_inc_p_olive_oil").performClick()
            assertEquals(0, model.uiState.value.basket.single().quantity.compareTo(BigDecimal("2")))
            capture("stepper")
            fullyVisible("basket_subtotal_text", scroll = true).assertTextContains("76.00", substring = true)
            fullyVisible("basket_dec_p_olive_oil", scroll = true).performClick()
            fullyVisible("basket_subtotal_text", scroll = true).assertTextContains("38.00", substring = true)
            fullyVisible("review_invoice_button", scroll = true)
            checkControl("review_invoice_button")
            capture("review")
            fullyVisible("toggle_basket_drawer_button", scroll = true).performClick()
            list.assertIsDisplayed()
            search.assertTextContains(query)
            composeTestRule.onNodeWithTag("basket_inc_p_olive_oil").assertDoesNotExist()
            checkControl("review_invoice_button")
            assertEquals(query, model.uiState.value.searchQuery)
            assertEquals(product.id, model.uiState.value.basket.single().product.id)
            checkControl("dec_product_p_olive_oil").performClick()
            checkControl("add_product_p_olive_oil")
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
    fun supplierBillCountAtDoubleSize() {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        model.selectSupplierForDetail(model.uiState.value.suppliers.first())
        val language = androidx.compose.runtime.mutableStateOf(AppLanguage.AR)
        composeTestRule.setContent {
            val lang = language.value
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(darkTheme = false, isRtl = lang.isRtl) {
                    com.example.ui.screens.SupplierDetailScreen(
                        model.uiState.value.copy(language = lang), onBack = null, onOpenReceivePurchaseDialog = {}
                    )
                }
            }
        }
        for (lang in AppLanguage.entries) {
            composeTestRule.runOnIdle { language.value = lang }
            composeTestRule.onNode(hasScrollToIndexAction()).performScrollToKey("purchase_bill_heading")
            assertHeading(lang.tr("فواتير الشراء المسجلة", "Purchase Bills"))
            val bill = composeTestRule.onNode(hasText(lang.tr("فاتورة واحدة", "1 bill")), useUnmergedTree = true)
            bill.assertIsDisplayed()
            assertEquals(bill.getUnclippedBoundsInRoot(), bill.getBoundsInRoot())
            if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) captureViewToPng("supplier-${lang.code}-320dp-200.png")
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
    fun directoryFiltersScrollWithResultsAtDoubleText() {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        val bottom = androidx.compose.runtime.mutableStateOf(0.dp)
        val current = androidx.compose.runtime.mutableStateOf(AppLanguage.EN to "catalog")
        val list = androidx.compose.foundation.lazy.LazyListState()
        composeTestRule.setContent {
            val (lang, prefix) = current.value
            val data = model.uiState.value.copy(language = lang)
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl, darkTheme = false) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.padding(bottom = bottom.value)) {
                        when (prefix) {
                            "catalog" -> com.example.ui.screens.ProductsCatalogScreen(data, {}, {}, {},
                                onSaveProduct = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> }, listState = list)
                            "expenses" -> com.example.ui.screens.ExpensesScreen(data, {}, listState = list)
                            else -> com.example.ui.screens.PurchasesScreen(data, {}, {}, listState = list)
                        }
                    }
                }
            }
        }
        // Snap to the actual control offset. Smooth scroll prefetch loops under Robolectric's virtual vsync.
        fun reveal(tag: String): SemanticsNodeInteraction {
            val node = composeTestRule.onNodeWithTag(tag)
            val top = node.getUnclippedBoundsInRoot().top.value.toInt()
            composeTestRule.runOnIdle {
                list.requestScrollToItem(0, (list.firstVisibleItemScrollOffset + top - 24).coerceAtLeast(0))
            }
            return node.assertIsDisplayed()
        }
        for (lang in AppLanguage.entries) {
            for ((prefix, action) in listOf("catalog" to "add_product_button",
                "expenses" to "add_expense_button", "purchases" to "new_purchase_button")) {
                composeTestRule.runOnIdle {
                    list.requestScrollToItem(0)
                    bottom.value = 0.dp
                    current.value = lang to prefix
                }
                checkControl(action)
                if (prefix == "purchases") {
                    val amount = composeTestRule.onNode(hasText("1,968.00", substring = true) and
                        hasAnyAncestor(hasTestTag("purchases_metric_open_payables")), useUnmergedTree = true)
                    val layout = mutableListOf<TextLayoutResult>()
                    amount.assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
                    if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null)
                        captureViewToPng("directory-${lang.code}-purchases-summary-320dp-200.png")
                    assertEquals(1, layout.single().lineCount)
                    assertFalse("Overflow: ${layout.single().size} ${layout.single().multiParagraph.width} x ${layout.single().multiParagraph.height}", layout.single().hasVisualOverflow)
                }
                val search = "${prefix}_search_input"
                reveal(search).performClick().assertIsFocused()
                composeTestRule.runOnIdle { bottom.value = 200.dp }
                reveal(search).assertIsFocused()
                val filter = when (prefix) {
                    "catalog" -> "catalog_stock_filter_ALL"
                    "purchases" -> "purchase_filters"
                    else -> "expenses_filter_ALL"
                }
                if (prefix == "expenses") reveal(filter)
                checkControl(filter)
                val data = model.uiState.value
                if (prefix == "catalog") composeTestRule.onNodeWithTag("catalog_item_${data.filteredProducts.first().id}").assertIsDisplayed()
                if (prefix == "purchases") composeTestRule.onNodeWithTag("purchase_bill_${data.purchaseBills.first().id}").assertIsDisplayed()
                if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) {
                    captureViewToPng("directory-${lang.code}-$prefix-320dp-200.png")
                }
                if (prefix == "catalog") {
                    val product = data.filteredProducts.first()
                    val barcode = composeTestRule.onNode(hasText(product.barcode) and
                        hasAnyAncestor(hasTestTag("catalog_item_${product.id}")), useUnmergedTree = true)
                    val layout = mutableListOf<TextLayoutResult>()
                    barcode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
                    assertEquals(1, layout.single().lineCount)
                    assertFalse("Overflow: ${layout.single().size} ${layout.single().multiParagraph.width} x ${layout.single().multiParagraph.height}", layout.single().hasVisualOverflow)
                    composeTestRule.runOnIdle { list.requestScrollToItem(1) }
                    barcode.assertIsDisplayed()
                    assertEquals(barcode.getUnclippedBoundsInRoot(), barcode.getBoundsInRoot())
                    if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null)
                        captureViewToPng("directory-${lang.code}-catalog-product-320dp-200.png")
                    composeTestRule.runOnIdle { list.requestScrollToItem(0) }
                    reveal("catalog_tools").performClick()
                    reveal("open_purchases_banner")
                    checkControl("open_purchases_banner")
                    reveal("catalog_tools").performClick()
                } else if (prefix == "purchases") {
                    checkControl(filter).performClick()
                    reveal("purchases_filter_ALL")
                    checkControl("purchases_filter_ALL")
                    reveal("purchases_filter_UNPAID")
                    checkControl("purchases_filter_UNPAID").performClick()
                    checkControl(filter)
                    val unpaid = data.purchaseBills.first(com.example.ui.screens.PurchasesFilter.UNPAID::matches)
                    composeTestRule.onNodeWithTag("purchase_bill_${unpaid.id}").assertIsDisplayed()
                    if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null)
                        captureViewToPng("directory-${lang.code}-purchases-active-320dp-200.png")
                    checkControl("clear_purchase_filter").performClick()
                    composeTestRule.onNodeWithTag("clear_purchase_filter").assertDoesNotExist()
                }
            }
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w390dp-h844dp-port-mdpi")
    fun syntheticReportsShowAuthorizedDataAndClearItOnFailureOrRestriction() {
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

        val session = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf(
            "reports.financial.view", "customers.view", "money.cash.view", "vendors.view",
            "purchasing.cost.view", "vendors.statement.view", "sales.invoice.view"
        ))
        val home = LiveHomeMetrics(shiftSummary.shiftDate, 14, BigDecimal("1500.00"), BigDecimal("1500.00"),
            null, BigDecimal("72.00"), BigDecimal("43.10"), emptyList(),
            HomeBusinessInfo("محل", "Shop", "", "", "", "", "USD", 2))
        val base = TraderUiState(currentSession = session, liveHomeMetrics = home,
            liveShiftSummary = shiftSummary, liveTreasurySummary = treasurySummary)
        val state = androidx.compose.runtime.mutableStateOf(base)
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize(),
                    color = androidx.compose.material3.MaterialTheme.colorScheme.background) {
                    com.example.ui.screens.FinancialReportsScreen(state.value)
                }
            }
        }
        for (lang in AppLanguage.entries) {
            fun frame(stage: String) {
                if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null)
                    captureViewToPng("reports-${lang.code}-390dp-$stage.png")
            }
            val ready = base.copy(language = lang, readStatus = mapOf(
                TraderScreen.FINANCIAL_REPORTS to com.example.viewmodel.ReadStatus.READY))
            composeTestRule.runOnIdle { state.value = ready }
            composeTestRule.onNodeWithTag("reports_today_sales_total").assertIsDisplayed()
            composeTestRule.onNodeWithTag("reports_customer_receivables").assertIsDisplayed()
            frame("sales")
            composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToKey("treasury")
            composeTestRule.onNode(hasText("Main POS Drawer")).assertIsDisplayed()
            frame("cash")
            composeTestRule.runOnIdle { state.value = ready.copy(readStatus = mapOf(
                TraderScreen.FINANCIAL_REPORTS to com.example.viewmodel.ReadStatus.FAILED)) }
            composeTestRule.onNode(hasText(lang.tr("أعد المحاولة", "Try again"))).assertIsDisplayed()
            composeTestRule.onNodeWithTag("reports_today_sales_total").assertDoesNotExist()
            frame("retry")
            composeTestRule.runOnIdle { state.value = ready.copy(currentSession = session.copy(permissions = emptySet())) }
            composeTestRule.onNodeWithTag("financial_reports_screen").assertIsDisplayed()
            composeTestRule.onNodeWithTag("reports_customer_receivables").assertDoesNotExist()
            frame("restricted")
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h470dp-port-mdpi")
    fun shortCatalogKeepsStockToolsAndResultsReachable() {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        val language = androidx.compose.runtime.mutableStateOf(AppLanguage.AR)
        composeTestRule.setContent {
            val lang = language.value
            SmallTraderTheme(isRtl = lang.isRtl, darkTheme = false) {
                com.example.ui.screens.ProductsCatalogScreen(model.uiState.value.copy(language = lang), {}, {}, {},
                    onSaveProduct = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> })
            }
        }
        for (lang in AppLanguage.entries) {
            composeTestRule.runOnIdle { language.value = lang }
            checkControl("add_product_button")
            checkControl("catalog_tools").performClick()
            checkControl("add_product_button")
            checkControl("open_purchases_banner")
            if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null)
                captureViewToPng("tools-${lang.code}-320dp-open.png")
            checkControl("catalog_tools").performClick()
            composeTestRule.onNodeWithTag("open_purchases_banner").assertDoesNotExist()
            checkControl("catalog_stock_filter_ALL")
            composeTestRule.onNodeWithTag("catalog_item_${model.uiState.value.filteredProducts.first().id}").assertIsDisplayed()
            if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null)
                captureViewToPng("tools-${lang.code}-320dp-results.png")
        }
    }

    // Exercise the real shell and navigation policy. The offline demo is a local fixture only.
    private fun captureDestinations() {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        composeTestRule.setContent { SmallTraderApp(traderViewModel = model) }
        val width = composeTestRule.activity.resources.configuration.screenWidthDp
        val tags = mapOf(
            TraderScreen.HOME to "home_screen_list",
            TraderScreen.INVOICES_HISTORY to "invoices_history_screen",
            TraderScreen.RECEIPT to "receipt_screen",
            TraderScreen.PRODUCTS_CATALOG to "products_catalog_screen",
            TraderScreen.PRODUCT_DETAIL to "product_detail_screen",
            TraderScreen.PEOPLE to "people_hub_segmented_control",
            TraderScreen.CUSTOMERS to "customers_screen",
            TraderScreen.CUSTOMER_DETAIL to "customer_detail_screen",
            TraderScreen.SUPPLIERS to "suppliers_screen",
            TraderScreen.SUPPLIER_DETAIL to "supplier_detail_screen",
            TraderScreen.PURCHASES to "purchases_screen",
            TraderScreen.EXPENSES to "expenses_screen",
            TraderScreen.FINANCIAL_REPORTS to "financial_reports_screen",
            TraderScreen.USER_PROFILE to "user_profile_screen",
            TraderScreen.BUSINESS_SETTINGS to "business_settings_screen",
            TraderScreen.NEW_SALE to "new_sale_screen",
            TraderScreen.INVOICE_REVIEW to "invoice_review_screen",
            TraderScreen.CASH_PAYMENT to "cash_payment_screen"
        )
        assertEquals(TraderScreen.entries.toSet(), tags.keys)
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) for (dark in listOf(false, true)) {
            composeTestRule.runOnIdle {
                model.navigateTo(TraderScreen.HOME)
                model.clearBasket()
                model.setLanguage(lang)
                model.setDarkTheme(dark)
            }
            for ((screen, tag) in tags) {
                composeTestRule.runOnIdle {
                    val data = model.uiState.value
                    when (screen) {
                        TraderScreen.RECEIPT -> model.openInvoiceReceipt(data.invoices.first())
                        TraderScreen.PRODUCT_DETAIL -> model.selectProductForDetail(data.products.first())
                        TraderScreen.CUSTOMER_DETAIL -> model.selectCustomerForDetail(data.customers.first { !it.isWalkIn })
                        TraderScreen.SUPPLIER_DETAIL -> model.selectSupplierForDetail(data.suppliers.first())
                        TraderScreen.NEW_SALE -> {
                            model.navigateTo(screen)
                            model.addProductToBasket(data.products.first { it.id == "p_olive_oil" }, 2)
                        }
                        else -> model.navigateTo(screen)
                    }
                    assertEquals(screen, model.uiState.value.currentScreen)
                }
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag(tag).assertIsDisplayed()
                if (width == 320) when (screen) {
                    TraderScreen.PRODUCTS_CATALOG -> {
                        checkControl("catalog_category_ALL")
                        checkControl("catalog_stock_filter_ALL")
                        checkControl("add_product_button")
                        checkControl("catalog_tools").performClick()
                        checkControl("open_purchases_banner")
                        checkControl("catalog_tools").performClick()
                        composeTestRule.onNodeWithTag("catalog_item_${model.uiState.value.filteredProducts.first().id}").assertIsDisplayed()
                    }
                    TraderScreen.RECEIPT -> {
                        val footer = checkControl("receipt_home_button").getBoundsInRoot()
                        for (action in listOf("share_receipt_button", "copy_receipt_text_button")) {
                            assertTrue(checkControl(action).getBoundsInRoot().bottom <= footer.top)
                        }
                    }
                    TraderScreen.EXPENSES -> checkControl("expenses_filter_ALL")
                    TraderScreen.PURCHASES -> {
                        checkControl("purchase_filters").performClick()
                        checkControl("purchases_filter_ALL").performClick()
                        composeTestRule.onNodeWithTag("purchase_bill_${model.uiState.value.purchaseBills.first().id}").assertIsDisplayed()
                    }
                    else -> Unit
                }
                if (screen == TraderScreen.CUSTOMER_DETAIL) {
                    val badge = lang.tr("ذمة قائمة", "Outstanding Debt")
                    val result = mutableListOf<TextLayoutResult>()
                    composeTestRule.onNode(hasText(badge), useUnmergedTree = true)
                        .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
                    assertEquals("Badge squeezed on a ${width}dp screen", 1, result.single().lineCount)
                    assertFalse(result.single().isLineEllipsized(0))
                }
                if (screen == TraderScreen.SUPPLIER_DETAIL && width == 320) {
                    val data = model.uiState.value
                    val supplier = requireNotNull(data.selectedSupplierForDetail)
                    val date = data.purchaseBills.first { it.supplierId == supplier.id }.date
                    val result = mutableListOf<TextLayoutResult>()
                    composeTestRule.onNode(hasText(date), useUnmergedTree = true)
                        .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
                    assertEquals("Supplier bill date must stay together", 1, result.single().lineCount)
                }
                val name = "shell-${lang.code}-${if (dark) "dark" else "light"}-${width}dp-${screen.name}"
                if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) captureViewToPng("$name.png")
                if (screen == TraderScreen.RECEIPT && width == 390) {
                    val toggle = composeTestRule.onNodeWithTag("toggle_invoice_details_button")
                    toggle.performScrollTo().performClick()
                    composeTestRule.onNodeWithTag("thermal_receipt_paper").performScrollTo().assertIsDisplayed()
                    if (lang == AppLanguage.AR) {
                        val contact = mutableListOf<TextLayoutResult>()
                        composeTestRule.onNode(hasText("09-2381042", substring = true), useUnmergedTree = true)
                            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(contact) }
                        val phone = contact.single()
                        val start = phone.layoutInput.text.text.indexOf("09-2381042")
                        assertTrue(phone.getBoundingBox(start).left < phone.getBoundingBox(start + 3).left)
                        val results = mutableListOf<TextLayoutResult>()
                        composeTestRule.onNode(hasText("الخصم: \u2066-1.00 ₪\u2069"), useUnmergedTree = true)
                            .assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                        val layout = results.single()
                        val sign = layout.layoutInput.text.text.indexOf('-')
                        assertTrue(layout.getBoundingBox(sign).left < layout.getBoundingBox(sign + 1).left)
                    }
                    if (System.getenv("TRADER_VISUAL_OUTPUT_DIR") != null) captureViewToPng("$name-expanded.png")
                    toggle.performScrollTo().performClick()
                }
            }
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
    fun shellCompact() = captureDestinations()

    @Test @Config(sdk = [35], qualifiers = "w390dp-h844dp-port-mdpi")
    fun shellPhone() = captureDestinations()

    @Test @Config(sdk = [35], qualifiers = "w960dp-h600dp-land-mdpi")
    fun shellLandscape() = captureDestinations()
}

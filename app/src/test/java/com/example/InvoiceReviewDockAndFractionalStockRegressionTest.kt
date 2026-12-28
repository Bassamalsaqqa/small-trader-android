package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.Customer
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InvoiceReviewDockAndFractionalStockRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun stateFlow(vm: TraderViewModel): MutableStateFlow<TraderUiState> =
        TraderViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
            .get(vm) as MutableStateFlow<TraderUiState>

    @Test
    fun catalogDecrementRequiresOneCompatibleLineButLineEditsRemainAvailable() {
        val kg = sumacKgProduct()
        val pc = kg.copy(unitAr = "قطعة", unitEn = "pc")
        val identified = kg.copy(productUnitId = "kg")
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val flow = stateFlow(vm)
        fun blocked(catalog: Product, vararg lines: BasketItem) {
            flow.value = flow.value.copy(products = listOf(catalog), basket = lines.toList())
            vm.decrementProductInBasket(catalog.id)
            assertEquals(lines.toList(), flow.value.basket)
        }
        blocked(kg, BasketItem(kg, 2), BasketItem(pc, 3))
        blocked(kg, BasketItem(pc, 3))
        blocked(identified, BasketItem(kg, 2))
        blocked(identified, BasketItem(identified.copy(productUnitId = "box"), 2))
        blocked(identified, BasketItem(identified.copy(conversionToBaseExact = BigDecimal("6")), 2))
        val regular = BasketItem(identified, 2)
        val tier = BasketItem(identified, BigDecimal("7"), unitPriceExact = BigDecimal("35.00"))
        blocked(identified, regular, tier)
        vm.decrementBasketLine(tier.lineId)
        assertEquals(listOf(regular, tier.copy(quantity = BigDecimal("6"))), flow.value.basket)

        flow.value = flow.value.copy(products = listOf(kg), basket = listOf(BasketItem(kg, 2)))
        vm.decrementProductInBasket(kg.id)
        assertEquals(BigDecimal.ONE, flow.value.basket.single().quantity)
    }

    @Test
    fun scanDoesNotAnnounceAnUnchangedDuplicateLineQuantity() {
        val product = sumacKgProduct(stock = BigDecimal("20")).copy(productUnitId = "kg")
        val vm = TraderViewModel(OfflineDemoTraderRepository(initialProducts = listOf(product)))
        val flow = stateFlow(vm)
        val other = BasketItem(product, 7)
        flow.value = flow.value.copy(basket = listOf(BasketItem(product, 2), other))
        vm.simulateBarcodeScan(product)
        val after = flow.value
        assertEquals(BigDecimal("3"), after.basket.first().quantity)
        assertEquals(other, after.basket.last())
        assertEquals(1, after.scanCountSession)
        assertFalse(after.isBannerError)
        assertFalse(requireNotNull(after.lastScannedBannerAr).contains("×"))
        assertFalse(requireNotNull(after.lastScannedBannerEn).contains("×"))
    }

    private fun setupScreen(vm: TraderViewModel) {
        composeTestRule.setContent {
            val st by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = st.isDarkTheme, isRtl = st.language.isRtl) {
                InvoiceReviewScreen(
                    state = st,
                    onAddMoreItems = {},
                    onIncrementProduct = { vm.addProductToBasket(it, 1) },
                    onDecrementProduct = vm::decrementProductInBasket,
                    onRemoveProduct = vm::removeProductFromBasket,
                    onSelectDiscountPreset = vm::selectDiscountPreset,
                    onUpdateCustomDiscount = vm::updateCustomDiscountText,
                    onUpdateCustomerNote = vm::updateCustomerNote,
                    onAssignCustomer = vm::assignCustomerToSale,
                    onProceedToCashPayment = {},
                    onIncrementLine = vm::incrementBasketLine,
                    onDecrementLine = vm::decrementBasketLine,
                    onRemoveLine = vm::removeBasketLine,
                    onUpdateLineQuantity = { lineId, qty -> vm.updateBasketLineQuantity(lineId, qty) }
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private fun assertNoVisualOverflow(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("TextLayoutResult missing for $tag", results.isNotEmpty())
        val layout = results.first()
        val maxLineWidth = (0 until layout.lineCount).maxOfOrNull {
            layout.getLineRight(it) - layout.getLineLeft(it)
        } ?: 0f
        assertFalse("Expected no height overflow on $tag", layout.didOverflowHeight)
        assertTrue(
            "Expected line width ($maxLineWidth) <= layout width (${layout.size.width}) on $tag",
            maxLineWidth <= layout.size.width.toFloat() + 1f
        )
        assertTrue(
            "Expected intrinsic width (${layout.multiParagraph.maxIntrinsicWidth}) <= layout width (${layout.size.width}) on $tag",
            layout.multiParagraph.maxIntrinsicWidth <= layout.size.width.toFloat() + 1f
        )
        return layout
    }

    private fun longNameCustomer(): Customer = Customer(
        id = "cust_long_name_regression",
        nameAr = "أبو طارق (محمود عبد الرحمن دويكات وأولاده)",
        nameEn = "Al-Najah Wholesale & Retail Distribution Co. Ltd.",
        phone = "0599-123456",
        balanceExact = BigDecimal("185.00"),
        creditLimitExact = BigDecimal("1000.00"),
        isDetailLoaded = true
    )

    private fun sumacKgProduct(stock: BigDecimal = BigDecimal("1.25")): Product = Product(
        id = "p_sumac_kg",
        nameAr = "سماق بلدي جبلي (وزني)",
        nameEn = "Mountain Baladi Sumac (Weighted)",
        category = ProductCategory.PANTRY,
        barcode = "6251001",
        priceExact = BigDecimal("40.00"),
        costExact = null,
        unitAr = "كغم",
        unitEn = "KG",
        stockCountExact = stock,
        accentHex = 0xFF0F766EL,
        isStockTracked = true,
        conversionToBaseExact = BigDecimal.ONE
    )

    private fun packagedBoxProduct(stockBase: BigDecimal = BigDecimal("10")): Product = Product(
        id = "p_tea_box",
        nameAr = "شاي سيلاني فاخر (علبة)",
        nameEn = "Ceylon Tea (Box)",
        category = ProductCategory.BEVERAGES,
        barcode = "6252002",
        priceExact = BigDecimal("54.00"),
        costExact = null,
        unitAr = "علبة",
        unitEn = "Box",
        stockCountExact = stockBase,
        accentHex = 0xFF1D4ED8L,
        isStockTracked = true,
        conversionToBaseExact = BigDecimal("6")
    )

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h830dp-mdpi")
    fun dockConsequenceStrip_393dp_arAndEn_longCustomerNamesPreserveFullStockAndSeparationWithAccessibleName() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val customer = longNameCustomer()
        val sumac = sumacKgProduct()
        val line = BasketItem(sumac, BigDecimal("0.75"), unitPriceExact = BigDecimal("40.00"))
        stateFlow(vm).value = stateFlow(vm).value.copy(
            language = AppLanguage.AR,
            products = listOf(sumac),
            customers = listOf(customer),
            selectedCustomerId = customer.id,
            basket = listOf(line)
        )

        setupScreen(vm)

        // AR (RTL) at 393dp: full stock deduction number preserved, separated from bounded customer text with accessible full name
        composeTestRule.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("0.75 كغم", substring = true)
        val arStockLayout = assertNoVisualOverflow("dock_stock_impact_text")
        assertEquals(1, arStockLayout.lineCount)

        val arAccountNode = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            "الحساب: ${customer.nameAr}",
            arAccountNode.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
        )

        val arStockBounds = composeTestRule.onNodeWithTag("dock_stock_impact", useUnmergedTree = true).getBoundsInRoot()
        val arAccountBounds = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("AR 393dp: account text must fit within 393dp viewport (was ${arAccountBounds.left}..${arAccountBounds.right})", arAccountBounds.left >= 0.dp && arAccountBounds.right <= 393.dp)
        assertTrue("AR 393dp: stock row must stay separate from account text (stock.left=${arStockBounds.left}, account.right=${arAccountBounds.right})", arStockBounds.left >= arAccountBounds.right + 8.dp)

        // EN (LTR) at 393dp: full stock deduction number preserved, separated from bounded customer text with accessible full name
        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("-0.75 KG", substring = true)
        val enStockLayout = assertNoVisualOverflow("dock_stock_impact_text")
        assertEquals(1, enStockLayout.lineCount)

        val enAccountNode = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            "Account: ${customer.nameEn}",
            enAccountNode.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
        )

        val enStockBounds = composeTestRule.onNodeWithTag("dock_stock_impact", useUnmergedTree = true).getBoundsInRoot()
        val enAccountBounds = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("EN 393dp: account text must fit within 393dp viewport (was ${enAccountBounds.left}..${enAccountBounds.right})", enAccountBounds.left >= 0.dp && enAccountBounds.right <= 393.dp)
        assertTrue("EN 393dp: account text must stay separate from stock row (account.left=${enAccountBounds.left}, stock.right=${enStockBounds.right})", enAccountBounds.left >= enStockBounds.right + 8.dp)
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w320dp-h640dp-mdpi")
    fun dockConsequenceStrip_320dp_arAndEn_longCustomerNamesStackCleanlyWithFullStockAndAccessibleName() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val customer = longNameCustomer()
        val sumac = sumacKgProduct()
        val line = BasketItem(sumac, BigDecimal("0.75"), unitPriceExact = BigDecimal("40.00"))
        stateFlow(vm).value = stateFlow(vm).value.copy(
            language = AppLanguage.AR,
            products = listOf(sumac),
            customers = listOf(customer),
            selectedCustomerId = customer.id,
            basket = listOf(line)
        )

        setupScreen(vm)

        // AR (RTL) at 320dp: stacks cleanly with zero truncation of stock number and full accessible customer name
        composeTestRule.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("0.75 كغم", substring = true)
        assertNoVisualOverflow("dock_stock_impact_text")

        val arAccountNode = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            "الحساب: ${customer.nameAr}",
            arAccountNode.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
        )

        val arStockBounds = composeTestRule.onNodeWithTag("dock_stock_impact", useUnmergedTree = true).getBoundsInRoot()
        val arAccountBounds = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("AR 320dp: stacked account text must sit cleanly below stock row (account.top=${arAccountBounds.top}, stock.bottom=${arStockBounds.bottom})", arAccountBounds.top >= arStockBounds.bottom + 2.dp)
        assertTrue("AR 320dp: bounds must fit within 320dp", arStockBounds.right <= 320.dp && arAccountBounds.right <= 320.dp)

        // EN (LTR) at 320dp: stacks cleanly with zero truncation of stock number and full accessible customer name
        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("-0.75 KG", substring = true)
        assertNoVisualOverflow("dock_stock_impact_text")

        val enAccountNode = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            "Account: ${customer.nameEn}",
            enAccountNode.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull()
        )

        val enStockBounds = composeTestRule.onNodeWithTag("dock_stock_impact", useUnmergedTree = true).getBoundsInRoot()
        val enAccountBounds = composeTestRule.onNodeWithTag("dock_account_impact_text", useUnmergedTree = true).getBoundsInRoot()
        assertTrue("EN 320dp: stacked account text must sit cleanly below stock row (account.top=${enAccountBounds.top}, stock.bottom=${enStockBounds.bottom})", enAccountBounds.top >= enStockBounds.bottom + 2.dp)
        assertTrue("EN 320dp: bounds must fit within 320dp", enStockBounds.right <= 320.dp && enAccountBounds.right <= 320.dp)
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w393dp-h830dp-mdpi")
    fun fractionalBaseUnit_075of125Kg_393dp_arAndEn_showsRemainingNotMaxAndDisablesPlusOne() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val sumac = sumacKgProduct(stock = BigDecimal("1.25"))
        val line = BasketItem(sumac, BigDecimal("0.75"), unitPriceExact = BigDecimal("40.00"))
        stateFlow(vm).value = stateFlow(vm).value.copy(
            language = AppLanguage.AR,
            products = listOf(sumac),
            basket = listOf(line)
        )

        setupScreen(vm)

        composeTestRule.onNode(hasScrollToKeyAction()).performScrollToKey(line.lineId)
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("الحد الأقصى بالمخزون", substring = true).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("يتبقى بالمخزون بعد البيع: 0.5 كغم").assertIsDisplayed()

        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("Max available stock", substring = true).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("Remaining after sale: 0.5 KG").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = "ar-rEG-w320dp-h640dp-mdpi")
    fun fractionalBaseUnit_075of125Kg_320dp_arAndEn_showsRemainingNotMaxAndDisablesPlusOne() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val sumac = sumacKgProduct(stock = BigDecimal("1.25"))
        val line = BasketItem(sumac, BigDecimal("0.75"), unitPriceExact = BigDecimal("40.00"))
        stateFlow(vm).value = stateFlow(vm).value.copy(
            language = AppLanguage.AR,
            products = listOf(sumac),
            basket = listOf(line)
        )

        setupScreen(vm)

        composeTestRule.onNode(hasScrollToKeyAction()).performScrollToKey(line.lineId)
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("الحد الأقصى بالمخزون", substring = true).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("يتبقى بالمخزون بعد البيع: 0.5 كغم").assertIsDisplayed()

        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("Max available stock", substring = true).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("Remaining after sale: 0.5 KG").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35])
    fun fractionalBaseUnit_075of125Kg_doesNotClaimMaxStock_preservesPlusOneVsExactEntry_andTrulyMaxedAt125() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val sumac = sumacKgProduct(stock = BigDecimal("1.25"))
        val line = BasketItem(sumac, BigDecimal("0.75"), unitPriceExact = BigDecimal("40.00"))
        stateFlow(vm).value = stateFlow(vm).value.copy(
            language = AppLanguage.AR,
            products = listOf(sumac),
            basket = listOf(line)
        )

        setupScreen(vm)

        // AR at 0.75 of 1.25 KG: does NOT claim max stock; shows remaining 0.5 KG; +1 stepper disabled because +1 > 1.25
        composeTestRule.onNode(hasScrollToKeyAction()).performScrollToKey(line.lineId)
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("الحد الأقصى بالمخزون", substring = true).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("يتبقى بالمخزون بعد البيع: 0.5 كغم").assertIsDisplayed()

        // EN at 0.75 of 1.25 KG: does NOT claim Max available stock; shows Remaining after sale: 0.5 KG; +1 disabled
        vm.setLanguage(AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("Max available stock", substring = true).fetchSemanticsNodes().size)
        composeTestRule.onNodeWithText("Remaining after sale: 0.5 KG").assertIsDisplayed()

        // Exact entry dialog still allows entering remaining fractional quantity up to 1.25 KG while enforcing 1.25 cap
        composeTestRule.onNodeWithTag("qty_line_${line.lineId}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_line_quantity_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Available for line: 1.25 KG").assertIsDisplayed()

        composeTestRule.onNodeWithTag("edit_line_quantity_input").performTextReplacement("1.30")
        composeTestRule.onNodeWithTag("confirm_line_quantity_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_line_quantity_error")
            .assertIsDisplayed()
            .assertTextContains("1.25 KG", substring = true)
        assertEquals(0, BigDecimal("0.75").compareTo(vm.uiState.value.basket.single().quantity))

        composeTestRule.onNodeWithTag("edit_line_quantity_input").performTextReplacement("1.25")
        composeTestRule.onNodeWithTag("confirm_line_quantity_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, BigDecimal("1.25").compareTo(vm.uiState.value.basket.single().quantity))

        // At 1.25 of 1.25 KG: truly maxed -> shows Max available stock (1.25 KG) in EN and الحد الأقصى بالمخزون (1.25 كغم) in AR
        composeTestRule.onNodeWithText("Max available stock (1.25 KG)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()

        vm.setLanguage(AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("الحد الأقصى بالمخزون (1.25 كغم)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inc_line_${line.lineId}").assertIsNotEnabled()
    }

    @Test
    @Config(sdk = [35])
    fun packagedUnit_partialBaseRemainderLessThanOnePackage_claimsMaxStockAndBlocksFractionalAndOverCap() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val boxProduct = packagedBoxProduct(stockBase = BigDecimal("10"))
        val boxLine = BasketItem(boxProduct, BigDecimal("1"), unitPriceExact = BigDecimal("54.00"))
        stateFlow(vm).value = stateFlow(vm).value.copy(
            language = AppLanguage.EN,
            products = listOf(boxProduct),
            basket = listOf(boxLine)
        )

        setupScreen(vm)

        // Packaged unit (conv = 6, stock = 10 -> 4 base units left < 6): fractional entry is disallowed, so 1 Box IS truly maxed
        composeTestRule.onNode(hasScrollToKeyAction()).performScrollToKey(boxLine.lineId)
        composeTestRule.onNodeWithTag("inc_line_${boxLine.lineId}").assertIsNotEnabled()
        composeTestRule.onNodeWithText("Max available stock (1 Box)").assertIsDisplayed()

        // Exact entry dialog rejects fractional 1.5 and over-cap 2 for packaged units
        composeTestRule.onNodeWithTag("qty_line_${boxLine.lineId}").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_line_quantity_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edit_line_quantity_input").performTextReplacement("1.5")
        composeTestRule.onNodeWithTag("confirm_line_quantity_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_line_quantity_error")
            .assertIsDisplayed()
            .assertTextContains("Fractional quantities are not allowed", substring = true)

        composeTestRule.onNodeWithTag("edit_line_quantity_input").performTextReplacement("2")
        composeTestRule.onNodeWithTag("confirm_line_quantity_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_line_quantity_error")
            .assertIsDisplayed()
            .assertTextContains("1 Box", substring = true)
        composeTestRule.onNodeWithTag("cancel_line_quantity_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(0, BigDecimal.ONE.compareTo(vm.uiState.value.basket.single().quantity))

        // AR parity for packaged max stock
        vm.setLanguage(AppLanguage.AR)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("الحد الأقصى بالمخزون (1 علبة)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inc_line_${boxLine.lineId}").assertIsNotEnabled()
    }
}

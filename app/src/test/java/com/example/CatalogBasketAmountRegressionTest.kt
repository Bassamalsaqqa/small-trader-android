package com.example

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.ui.screens.NewSaleScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class CatalogBasketAmountRegressionTest {
    @get:Rule
    val compose = createComposeRule()

    private val product = OfflineDemoTraderRepository().getProducts().first().copy(
        priceExact = BigDecimal("40.00"),
        isStockTracked = false,
        productUnitId = "unit_piece",
        conversionToBaseExact = BigDecimal.ONE,
        taxRateId = null,
        taxRateExact = BigDecimal.ZERO,
        isTaxInclusive = false,
        saleCurrencyMinorUnits = 2
    )

    @Test
    fun mixedUnitAndCustomPriceLinesShowTheirActualCombinedAmount() {
        val carton = product.copy(productUnitId = "unit_carton", conversionToBaseExact = BigDecimal("12"))
        render(AppLanguage.EN, listOf(
            BasketItem(product, BigDecimal("1.5"), unitPriceExact = BigDecimal("3.33")),
            BasketItem(carton, BigDecimal("2"), unitPriceExact = BigDecimal("11.11"))
        ))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("27.22", substring = true)
        compose.onNodeWithTag("qty_product_${product.id}", useUnmergedTree = true)
            .assertTextContains("2 lines", substring = true)
        compose.onNodeWithTag("dec_product_${product.id}", useUnmergedTree = true).assertIsNotEnabled()
        compose.onNodeWithTag("catalog_add_price_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("Add at \u206640.00\u00A0₪\u2069 · ${product.unitEn}")
    }

    @Test
    fun addPriceFollowsTheSameProductAsTheCatalogActionWhenSearchResultsOverlap() {
        val search = product.copy(priceExact = BigDecimal("45.00"))
        val line = BasketItem(product, BigDecimal.ONE, unitPriceExact = BigDecimal("35.00"))
        val state = TraderUiState(language = AppLanguage.EN, products = listOf(product), basket = listOf(line),
            searchQuery = product.barcode, productSearchQuery = product.barcode, productSearchResults = listOf(search))
        val current = render(state)
        val price = compose.onNodeWithTag("catalog_add_price_${product.id}", useUnmergedTree = true)
        price.assertTextContains("40.00", substring = true)
        compose.runOnIdle { current.value = state.copy(products = emptyList()) }
        price.assertTextContains("45.00", substring = true)
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertTextContains("35.00", substring = true)
    }

    @Test
    fun missingUnitIdsCannotTurnDifferentLineUnitsIntoOneCatalogQuantity() {
        val kg = product.copy(productUnitId = null, unitAr = "كغم", unitEn = "kg")
        val pc = kg.copy(unitAr = "قطعة", unitEn = "pc")
        val state = TraderUiState(language = AppLanguage.EN, products = listOf(kg),
            basket = listOf(BasketItem(kg, 2), BasketItem(pc, 3)))
        val current = render(state)
        compose.onNodeWithTag("qty_product_${product.id}", useUnmergedTree = true).assertTextContains("2 lines")
        val decrease = compose.onNodeWithTag("dec_product_${product.id}", useUnmergedTree = true)
        decrease.assertIsNotEnabled()
        compose.runOnIdle { current.value = state.copy(basket = listOf(BasketItem(pc, 3))) }
        decrease.assertIsNotEnabled()
    }

    @Test
    fun sameUnitWithDifferentPricesRequiresChoosingALineInTheBasket() {
        render(AppLanguage.AR, listOf(
            BasketItem(product, 2),
            BasketItem(product, BigDecimal("7"), unitPriceExact = BigDecimal("35.00"))
        ))
        compose.onNodeWithTag("qty_product_${product.id}", useUnmergedTree = true).assertTextContains("سطران")
        compose.onNodeWithTag("dec_product_${product.id}", useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun fractionalQuantityRemainsSelectedAndShowsItsTaxedLineAmountInArabic() {
        val taxed = product.copy(taxRateId = "tax_10", taxRateExact = BigDecimal("10"))
        render(AppLanguage.AR, listOf(BasketItem(taxed, BigDecimal("0.5"), unitPriceExact = BigDecimal("10"))))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("5.50", substring = true)
        compose.onNodeWithTag("qty_product_${product.id}", useUnmergedTree = true)
            .assertTextContains("0.5", substring = true)
    }

    @Test
    fun storedLineTotalIsPreservedByThePreview() {
        render(AppLanguage.EN, listOf(BasketItem(
            product, BigDecimal.ONE, unitPriceExact = BigDecimal("40.00"),
            precomputedLineTotalExact = BigDecimal("17.25")
        )))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("17.25", substring = true)
    }

    @Test
    fun unresolvedTaxAndMissingPriceDoNotPresentConfirmedAmounts() {
        val unresolved = product.copy(priceExact = null, taxRateExact = null)
        render(AppLanguage.EN, listOf(BasketItem(unresolved, BigDecimal.ONE)))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("Price pending", substring = true)
        compose.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertTextContains("Price pending")
    }

    @Test
    fun unresolvedTaxWithCurrencyScaleDoesNotPresentConfirmedAmount() {
        val unresolvedTax = product.copy(priceExact = BigDecimal("40.00"), taxRateId = null, taxRateExact = null, saleCurrencyMinorUnits = 2)
        render(AppLanguage.EN, listOf(BasketItem(unresolvedTax, BigDecimal.ONE)))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("Tax pending", substring = true)
    }

    @Test
    fun legacyDemoLineWithoutCurrencyScaleShowsExactPrice() {
        val demoProduct = product.copy(priceExact = BigDecimal("40.00"), taxRateId = null, taxRateExact = null, saleCurrencyMinorUnits = null)
        render(AppLanguage.EN, listOf(BasketItem(demoProduct, BigDecimal.ONE)))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("40.00", substring = true)
    }

    @Test
    fun storedTotalRemainsVisibleEvenWhenCurrentTaxIsUnavailable() {
        render(AppLanguage.AR, listOf(BasketItem(product.copy(priceExact = null, taxRateExact = null), BigDecimal.ONE,
            precomputedLineTotalExact = BigDecimal("17.25"))))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("17.25", substring = true)
        compose.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertTextContains("17.25", substring = true)
    }

    @Test
    fun pairedJodEnglish() = checkPairedJod(AppLanguage.EN, "Tax pending", "Est.")

    @Test
    fun pairedJodArabic() = checkPairedJod(AppLanguage.AR, "الضريبة قيد التحديد", "تقديري")

    private fun checkPairedJod(language: AppLanguage, pending: String, estimate: String) {
        // The paired company's inclusive offline default is absent from the online product payload.
        val sku = product.copy(
            sku = "PAIRED-JOD_INCLUSIVE", priceExact = BigDecimal("10.000000"),
            taxRateId = null, taxRateExact = null, isTaxInclusive = false, saleCurrencyMinorUnits = 3
        )
        val line = BasketItem(sku, BigDecimal.ONE)
        val initial = TraderUiState(language = language, products = listOf(sku), basket = listOf(line))
        val state = initial.copy(
            businessInfo = initial.businessInfo.copy(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        )
        assertTrue(state.hasUnresolvedSaleTax)
        assertEquals(0, state.basketSubtotalExact.compareTo(BigDecimal("10.000000")))
        val update = render(state)
        compose.onNodeWithTag("product_basket_total_${sku.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains(pending)
        compose.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains(estimate, substring = true)
            .assertTextContains("10.00 JOD", substring = true)

        val inclusive = line.copy(
            quantity = BigDecimal("1.375"), taxRateId = "VAT16IN",
            taxRateExact = BigDecimal("16.000000"), isTaxInclusive = true
        )
        val resolved = state.copy(basket = listOf(inclusive))
        assertFalse(resolved.hasUnresolvedSaleTax)
        assertEquals(0, resolved.basketNetTotalExact.compareTo(BigDecimal("13.750")))
        compose.runOnIdle { update.value = resolved }
        compose.onNodeWithTag("product_basket_total_${sku.id}", useUnmergedTree = true)
            .assertTextContains("13.75 JOD", substring = true)
        compose.onNodeWithTag("basket_subtotal_text", useUnmergedTree = true)
            .assertTextContains("\u206613.75 JOD\u2069")
    }

    private fun render(language: AppLanguage, basket: List<BasketItem>) =
        render(TraderUiState(language = language, products = listOf(product), basket = basket))

    private fun render(state: TraderUiState): MutableState<TraderUiState> {
        val current = mutableStateOf(state)
        val language = state.language
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = language.isRtl) {
                NewSaleScreen(
                    state = current.value,
                    onSearchQueryChange = {}, onSelectCategory = {}, onAddProduct = {},
                    onDecrementProduct = {}, onRemoveProduct = {}, onClearBasket = {},
                    onOpenScanner = {}, onOpenCustomItem = {}, onProceedToInvoiceReview = {}
                )
            }
        }
        compose.waitForIdle()
        return current
    }
}

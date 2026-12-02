package com.example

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
            .assertIsDisplayed().assertTextContains("Price or tax pending", substring = true)
    }

    @Test
    fun unresolvedTaxWithCurrencyScaleDoesNotPresentConfirmedAmount() {
        val unresolvedTax = product.copy(priceExact = BigDecimal("40.00"), taxRateId = null, taxRateExact = null, saleCurrencyMinorUnits = 2)
        render(AppLanguage.EN, listOf(BasketItem(unresolvedTax, BigDecimal.ONE)))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("Price or tax pending", substring = true)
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
        render(AppLanguage.AR, listOf(BasketItem(product.copy(taxRateExact = null), BigDecimal.ONE,
            precomputedLineTotalExact = BigDecimal("17.25"))))
        compose.onNodeWithTag("product_basket_total_${product.id}", useUnmergedTree = true)
            .assertIsDisplayed().assertTextContains("17.25", substring = true)
    }

    private fun render(language: AppLanguage, basket: List<BasketItem>) {
        val state = TraderUiState(language = language, products = listOf(product), basket = basket)
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = language.isRtl) {
                NewSaleScreen(
                    state = state,
                    onSearchQueryChange = {}, onSelectCategory = {}, onAddProduct = {},
                    onDecrementProduct = {}, onRemoveProduct = {}, onClearBasket = {},
                    onOpenScanner = {}, onOpenCustomItem = {}, onProceedToInvoiceReview = {}
                )
            }
        }
        compose.waitForIdle()
    }
}

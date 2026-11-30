package com.example

import com.example.data.OfflineDemoTraderRepository
import com.example.data.TraderRepository
import com.example.model.*
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SaleDraftIntentRegressionTest {
    private fun vm(production: Boolean = true): TraderViewModel {
        val demo = OfflineDemoTraderRepository()
        val repo = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = !production)
        }
        return TraderViewModel(repo)
    }

    @Suppress("UNCHECKED_CAST")
    private fun state(vm: TraderViewModel): MutableStateFlow<TraderUiState> =
        TraderViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
            .get(vm) as MutableStateFlow<TraderUiState>

    private fun seed(vm: TraderViewModel, quantity: String = "0.333") {
        val flow = state(vm)
        val product = flow.value.products.first().copy(
            priceExact = BigDecimal("12.50"), isStockTracked = false,
            taxRateId = null, taxRateExact = BigDecimal.ZERO, saleCurrencyMinorUnits = 4
        )
        flow.value = flow.value.copy(
            products = listOf(product), basket = listOf(BasketItem(product, BigDecimal(quantity))),
            selectedCustomerId = flow.value.customers.first().id, customerNote = "Keep party note",
            discountPreset = DiscountPreset.NONE, customDiscountText = ""
        )
        assertTrue(flow.value.basket.first().hasResolvedTax)
    }

    @Test fun productionSaveResumePreservesExactEconomicsAndParty() {
        // Rounded down, rounded up, sub-cent, and plain two-decimal totals.
        for (quantity in listOf("0.333", "0.3335", "0.0001", "2")) {
            val vm = vm()
            seed(vm, quantity)
            val before = vm.uiState.value
            assertFalse(before.currentSession.isDemoSession)
            assertEquals(BigDecimal(quantity), before.basket.single().quantity)
            assertEquals(BigDecimal("12.50"), before.basket.single().unitPriceExact)
            if (quantity == "0.333") {
                assertEquals(0, BigDecimal("4.1625").compareTo(before.basketSubtotalExact))
                assertEquals(4.16, before.basketNetTotalIls, 0.0)
            }
            assertTrue(vm.saveCurrentBasketAsDraft())
            val draft = vm.uiState.value.savedDrafts.first()
            assertTrue(vm.resumeSaleDraft(draft.id))
            val after = vm.uiState.value
            assertEquals(DiscountPreset.NONE, after.discountPreset)
            assertEquals("", after.customDiscountText)
            assertEquals(before.basket, after.basket)
            assertEquals(before.basketSubtotalExact, after.basketSubtotalExact)
            assertEquals(before.basketNetTotalExact, after.basketNetTotalExact)
            assertEquals(before.selectedCustomerId, after.selectedCustomerId)
            assertEquals(before.customerNote, after.customerNote)
            assertFalse(after.hasUnsupportedProductionDiscount)
        }
    }

    @Test fun explicitUnsupportedDiscountSurvivesAndStillBlocksPosting() {
        for (preset in listOf(DiscountPreset.CUSTOM_ILS, DiscountPreset.PERCENT_10)) {
            val vm = vm()
            seed(vm)
            val flow = state(vm)
            flow.value = flow.value.copy(discountPreset = preset, customDiscountText = "0.001")
            assertTrue(vm.saveCurrentBasketAsDraft())
            assertTrue(vm.resumeSaleDraft(vm.uiState.value.savedDrafts.first().id))
            assertEquals(preset, vm.uiState.value.discountPreset)
            assertEquals("0.001", vm.uiState.value.customDiscountText)
            assertTrue(vm.uiState.value.hasUnsupportedProductionDiscount)
            val invoices = vm.uiState.value.invoices
            vm.completeCashSale()
            assertEquals(invoices, vm.uiState.value.invoices)
            assertNotNull(vm.uiState.value.checkoutErrorMessage)
        }
    }

    @Test fun legacyDemoImplicitDiscountRemainsSupportedButProductionNeverInfersIt() {
        for (production in listOf(false, true)) {
            val vm = vm(production)
            seed(vm, "2")
            val flow = state(vm)
            val legacy = SaleDraft("legacy", "قديم", "Legacy", "", flow.value.basket,
                subtotalIls = 25.0, netTotalIls = 24.0)
            flow.value = flow.value.copy(savedDrafts = listOf(legacy))
            assertTrue(vm.resumeSaleDraft(legacy.id))
            assertEquals(if (production) DiscountPreset.NONE else DiscountPreset.CUSTOM_ILS,
                vm.uiState.value.discountPreset)
        }
    }

    @Test fun newlySavedDemoDraftDoesNotInventDiscountFromDisplayRounding() {
        val vm = vm(false)
        seed(vm)
        assertTrue(vm.saveCurrentBasketAsDraft())
        assertTrue(vm.resumeSaleDraft(vm.uiState.value.savedDrafts.first().id))
        assertEquals(DiscountPreset.NONE, vm.uiState.value.discountPreset)
    }

    @Test fun holdAndSubmissionBlockDraftSaveAndResumeWithoutMutations() {
        val vm = vm()
        seed(vm)
        assertTrue(vm.saveCurrentBasketAsDraft())
        val id = vm.uiState.value.savedDrafts.first().id
        seed(vm)
        val flow = state(vm)
        for (hold in listOf(true, false)) {
            flow.value = flow.value.copy(isPaymentUnverifiedHold = hold, isSubmittingSale = !hold)
            val before = flow.value
            assertFalse(vm.saveCurrentBasketAsDraft())
            assertFalse(vm.resumeSaleDraft(id))
            assertEquals(before, flow.value)
        }
    }
    @Test fun productionResumeDoesNotSilentlyReduceOrDropSavedStockLines() {
        for (available in listOf("1", "0")) {
            val vm = vm()
            seed(vm, "2")
            val flow = state(vm)
            val product = flow.value.products.single().copy(
                isStockTracked = true, stockCountExact = BigDecimal("10")
            )
            flow.value = flow.value.copy(products = listOf(product),
                basket = listOf(BasketItem(product, BigDecimal("2"))))
            assertTrue(vm.saveCurrentBasketAsDraft())
            val draft = vm.uiState.value.savedDrafts.first()
            flow.value = flow.value.copy(products = listOf(product.copy(
                stockCountExact = BigDecimal(available))))
            val savedDrafts = flow.value.savedDrafts
            assertFalse("Changed stock must not silently rewrite saved intent", vm.resumeSaleDraft(draft.id))
            assertEquals(savedDrafts, flow.value.savedDrafts)
            assertTrue(flow.value.basket.isEmpty())
        }
    }

    @Test fun productionResumeWithSufficientStockPreservesSavedPriceTaxAndQuantity() {
        val vm = vm()
        seed(vm, "2")
        val flow = state(vm)
        val product = flow.value.products.single().copy(
            isStockTracked = true, stockCountExact = BigDecimal("10")
        )
        flow.value = flow.value.copy(products = listOf(product),
            basket = listOf(BasketItem(product, BigDecimal("2"))))
        val original = flow.value.basket.single()
        assertTrue(vm.saveCurrentBasketAsDraft())
        val draft = flow.value.savedDrafts.first()
        flow.value = flow.value.copy(products = listOf(product.copy(
            priceExact = BigDecimal("99.99"), taxRateExact = BigDecimal("15"),
            stockCountExact = BigDecimal("3"))))
        assertTrue(vm.resumeSaleDraft(draft.id))
        val restored = flow.value.basket.single()
        assertEquals(original.quantity, restored.quantity)
        assertEquals(original.unitPriceExact, restored.unitPriceExact)
        assertEquals(original.taxRateExact, restored.taxRateExact)
        assertEquals(original.taxRateId, restored.taxRateId)
    }

}

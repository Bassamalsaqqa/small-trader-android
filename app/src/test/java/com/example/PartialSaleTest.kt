package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.OfflineDemoTraderRepository
import com.example.data.TraderRepository
import com.example.model.AppLanguage
import com.example.model.Customer
import com.example.model.InvoiceRecord
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.partialSaleReview
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PartialSaleTest {
    @get:Rule val compose = createComposeRule()
    private val posted = mutableListOf<InvoiceRecord>()
    private val customer = Customer(
        id = "01JCV8X9M2NQW3TYZ4R5S67891", nameAr = "ليلى", nameEn = "Layla",
        balanceExact = BigDecimal("10.25"), creditLimitExact = BigDecimal("70.00"), isDetailLoaded = true
    )

    private fun checkout(language: AppLanguage = AppLanguage.EN): TraderViewModel {
        val demo = OfflineDemoTraderRepository()
        val item = com.example.data.SampleCatalog.initialProducts.first().copy(
            id = "01JCV8X9M2NQW3TYZ4R5S67892",
            productUnitId = "01JCV8X9M2NQW3TYZ4R5S67893",
            priceExact = BigDecimal("100.00"), saleCurrencyMinorUnits = 2,
            taxRateId = null, taxRateExact = BigDecimal.ZERO, isTaxInclusive = false,
            isStockTracked = false
        )
        val repo = object : TraderRepository by demo {
            override fun getProducts() = listOf(item)
            override val productsFlow = kotlinx.coroutines.flow.MutableStateFlow(getProducts())
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false, permissions = setOf("customers.view"))
            override suspend fun recordSale(invoice: InvoiceRecord): Result<InvoiceRecord> {
                posted.add(invoice)
                return Result.success(invoice.copy(outboxStatus = "PENDING_SYNC"))
            }
        }
        return TraderViewModel(repo, language).apply {
            addCustomQuickItem("Local-only item", "100.00")
            assertTrue(uiState.value.basket.isEmpty())
            addProductToBasket(item, 1)
            assertEquals(0, uiState.value.basketNetTotalExact.compareTo(BigDecimal("100.00")))
            assignCustomerToSale(customer)
            updateCashInputText("40.25")
        }
    }

    @Test fun onlyConfirmedRemainderUsesCreditCapacityAndRetainsEvent() {
        val vm = checkout()
        val initial = vm.uiState.value
        assertTrue(initial.wouldCreditExceedCustomerLimit)
        val review = requireNotNull(initial.partialSaleReview())
        vm.completeCashSale()
        assertTrue(posted.isEmpty())
        vm.completePartialSale(review)
        vm.completePartialSale(review)
        val invoice = posted.single()
        assertEquals(initial.currentSaleClientEventId, invoice.clientEventId)
        assertEquals(customer.id, invoice.customerId)
        assertEquals(0, invoice.cashReceivedExact.compareTo(BigDecimal("40.25")))
        assertEquals(0, invoice.remainingDebitExact.compareTo(BigDecimal("59.75")))
        assertEquals(0, invoice.changeReturnedExact.signum())
        assertFalse(invoice.isPaidInFull)
        assertTrue(vm.uiState.value.isPaymentUnverifiedHold)
    }

    @Test fun noImplicitCreditOrStaleReview() {
        val vm = checkout()
        val state = vm.uiState.value
        val review = requireNotNull(state.partialSaleReview())
        for (text in listOf("", "0", "40.24", "40.251", "100", "101")) {
            assertNull(text, state.copy(cashInputText = text).partialSaleReview())
        }
        assertNull(state.copy(selectedCustomerId = null).partialSaleReview())
        assertNull(state.copy(currentSession = state.currentSession.copy(isDemoSession = true)).partialSaleReview())
        for (invalid in listOf(customer.copy(isWalkIn = true), customer.copy(balanceExact = null),
            customer.copy(isDetailLoaded = false), customer.copy(id = "local"))) {
            assertNull(state.copy(customers = listOf(invalid), selectedCustomerId = invalid.id).partialSaleReview())
        }
        vm.updateCashInputText("50")
        vm.completePartialSale(review)
        vm.updateCashInputText("40.25")
        vm.setNetworkOffline(true)
        assertNull(vm.uiState.value.partialSaleReview())
        vm.completePartialSale(review)
        vm.setNetworkOffline(false)
        vm.assignCustomerToSale(null)
        vm.completePartialSale(review)
        assertTrue(posted.isEmpty())
    }

    @Test fun englishReview() = reviewIn(AppLanguage.EN)
    @Test fun arabicReview() = reviewIn(AppLanguage.AR)

    private fun reviewIn(language: AppLanguage) {
        val vm = checkout(language)
        compose.setContent {
            val state by vm.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = language.isRtl) {
                CashPaymentScreen(state, onSetExactAmount = {}, onSelectDenomination = {},
                    onCompleteSale = { vm.completeCashSale() }, onCompletePartialSale = vm::completePartialSale)
            }
        }
        compose.onNodeWithTag("complete_sale_button").assertIsNotEnabled()
        val review = compose.onNodeWithTag("review_partial_payment")
        review.performScrollTo().performClick()
        compose.onNodeWithText(customer.name(language)).assertIsDisplayed()
        compose.onNodeWithText(language.tr("المقبوض نقداً", "Cash received:"), substring = true).assertIsDisplayed()
        compose.onNodeWithText(language.tr("المتبقي على حساب الزبون", "Balance due on account"), substring = true).assertIsDisplayed()
        compose.onNodeWithText(language.tr("إلغاء", "Cancel")).performClick()
        compose.runOnIdle { assertTrue(posted.isEmpty()) }
        review.performScrollTo().performClick()
        compose.onNodeWithTag("confirm_partial_payment").performClick()
        compose.runOnIdle { assertEquals(1, posted.size) }
    }
}

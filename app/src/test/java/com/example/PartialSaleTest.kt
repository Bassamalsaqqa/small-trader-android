package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.OfflineDemoTraderRepository
import com.example.data.TraderRepository
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.v2.OfflineSaleLease
import com.example.model.AppLanguage
import com.example.model.Customer
import com.example.model.InvoiceRecord
import com.example.model.TraderScreen
import com.example.ui.navigation.allowed
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.hasPartialTender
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
        balanceExact = BigDecimal("10.25"), creditLimitExact = BigDecimal("69.99"), isDetailLoaded = true
    )

    private val paid = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")
    private val cashier = setOf(
        "sales.invoice.view", "sales.invoice.create", "customers.view", "customers.statement.view",
        "sales.statement.view", "sales.document.pdf", "inventory.stock.view", "money.cash.view",
        "money.receipt.view", "money.receipt.create", "money.receipt.allocate", "money.check.view",
        "money.check.incoming.manage"
    )

    private fun checkout(
        language: AppLanguage = AppLanguage.EN,
        grants: Set<String>? = paid + "customers.view",
        price: String = "100.00",
        secondLine: Boolean = false,
        party: Customer = customer
    ): TraderViewModel {
        val demo = OfflineDemoTraderRepository()
        val item = com.example.data.SampleCatalog.initialProducts.first().copy(
            id = "01JCV8X9M2NQW3TYZ4R5S67892",
            productUnitId = "01JCV8X9M2NQW3TYZ4R5S67893",
            priceExact = BigDecimal(price), saleCurrencyMinorUnits = 2,
            taxRateId = null, taxRateExact = BigDecimal.ZERO, isTaxInclusive = false,
            isStockTracked = false
        )
        val repo = object : TraderRepository by demo {
            override fun activeWarehouseId() = "01JCV8X9M2NQW3TYZ4R5S67894"
            override fun getProducts() = listOf(item)
            override val productsFlow = kotlinx.coroutines.flow.MutableStateFlow(getProducts())
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false, role = com.example.model.UserRole.CASHIER, permissions = grants)
            override suspend fun recordSale(invoice: InvoiceRecord): Result<InvoiceRecord> {
                posted.add(invoice)
                return Result.success(invoice.copy(outboxStatus = "PENDING_SYNC"))
            }
        }
        return TraderViewModel(repo, language).apply {
            addCustomQuickItem("Local-only item", "100.00")
            assertTrue(uiState.value.basket.isEmpty())
            addProductToBasket(item, 1)
            if (secondLine) addProductToBasket(item.copy(id = "01JCV8X9M2NQW3TYZ4R5S67895"), 1)
            assertEquals(0, uiState.value.basketNetTotalExact.compareTo(BigDecimal(price) * (if (secondLine) 2 else 1).toBigDecimal()))
            assignCustomerToSale(if (secondLine) party.copy(creditLimitExact = null) else party)
            updateCashInputText("40.25")
        }
    }

    @Test fun cashierCanSaveDraftButCannotCollectOrSubmit() {
        val vm = checkout(grants = cashier)
        val before = vm.uiState.value
        assertTrue(com.example.ui.navigation.MerchantAction.SALE.allowed(before.currentSession))
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.INVOICE_REVIEW, vm.uiState.value.currentScreen)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("post"))
        assertTrue(vm.uiState.value.checkoutErrorAr.orEmpty().contains("ترحيل"))
        vm.setCashExactAmount()
        vm.setCashQuickDenomination(100)
        vm.addCashIncrement(10)
        vm.onCashKeypadPress("5")
        vm.updateCashInputText("100")
        assertEquals("", vm.uiState.value.cashInputText)
        assertNull(before.copy(cashInputText = "50").partialSaleReview())
        vm.completeCashSale()
        vm.completeCashSale(asCreditDebt = true)
        assertTrue(posted.isEmpty())
        assertEquals(before.currentSaleClientEventId, vm.uiState.value.currentSaleClientEventId)
        assertEquals(before.basket, vm.uiState.value.basket)
        assertTrue(vm.saveCurrentBasketAsDraft())
        assertEquals(before.basket, vm.uiState.value.savedDrafts.single().items)
    }

    @Test fun offlineWalkInWithoutLeaseCannotReachOrEditTenderButCanSaveDraft() {
        val vm = checkout(grants = paid + setOf("sales.invoice.view", "money.receipt.view"))
        vm.updateCashInputText("")
        vm.setOfflineSalesCapabilityEnabled(true)
        vm.setNetworkOffline(true)
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        val before = vm.uiState.value
        assertNull(before.selectedCustomerId)
        assertNull(before.activeOfflineSaleLease)
        assertNull(before.copy(isPaymentUnverifiedHold = true).checkoutBlock)
        assertNull(before.copy(isNetworkOffline = false).checkoutBlock)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.INVOICE_REVIEW, vm.uiState.value.currentScreen)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Reconnect"))
        assertTrue(vm.uiState.value.checkoutErrorAr.orEmpty().contains("اتصل"))
        vm.setCashExactAmount()
        vm.updateCashInputText("100.00")
        assertEquals("", vm.uiState.value.cashInputText)
        vm.completeCashSale()
        assertTrue(posted.isEmpty())
        assertEquals(before.currentSaleClientEventId, vm.uiState.value.currentSaleClientEventId)
        assertTrue(vm.saveCurrentBasketAsDraft())
        assertEquals(before.basket, vm.uiState.value.savedDrafts.single().items)
    }

    @Test fun onlineOnlyFullCashStopsOnDisconnectAndKeepsTheOriginalTender() {
        // This cashier can take payment online without the pilot's extra lookup grants.
        val vm = checkout()
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        vm.setCashExactAmount()
        val before = vm.uiState.value
        assertTrue(before.isCashSufficient)
        assertFalse(before.isOfflineSalesCapabilityEnabled)
        compose.setContent {
            val state by vm.uiState.collectAsState()
            SmallTraderTheme(isRtl = state.language.isRtl) {
                CashPaymentScreen(state, onSetExactAmount = {}, onSelectDenomination = {},
                    onCompleteSale = { vm.completeCashSale() })
            }
        }
        compose.onNodeWithTag("complete_sale_button").assertIsEnabled()
        compose.runOnIdle { vm.setNetworkOffline(true) }
        for (lang in AppLanguage.entries) {
            compose.runOnIdle { vm.setLanguage(lang) }
            compose.onNodeWithText(lang.tr("لا تقبض نقدًا", "Do not collect cash"), substring = true).assertIsDisplayed()
            compose.onNodeWithTag("cash_tender_input").assertDoesNotExist()
            compose.onNodeWithTag("complete_sale_button").assertDoesNotExist()
        }
        compose.runOnIdle {
            vm.updateCashInputText("200")
            vm.completeCashSale()
            assertTrue(posted.isEmpty())
            assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Do not collect cash"))
            vm.setNetworkOffline(false)
            assertEquals(before.cashInputText, vm.uiState.value.cashInputText)
            assertEquals(before.currentSaleClientEventId, vm.uiState.value.currentSaleClientEventId)
            assertEquals(before.basket, vm.uiState.value.basket)
        }
        compose.onNodeWithTag("complete_sale_button").assertIsEnabled()
    }

    @Test fun losingConnectionOnTenderRemovesCashControlsAndShowsBothTranslations() {
        val vm = checkout(grants = paid + setOf("sales.invoice.view", "money.receipt.view"))
        vm.setOfflineSalesCapabilityEnabled(true)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        compose.setContent {
            val state by vm.uiState.collectAsState()
            SmallTraderTheme(isRtl = state.language.isRtl) {
                CashPaymentScreen(state, onSetExactAmount = {}, onSelectDenomination = {}, onCompleteSale = {})
            }
        }
        compose.onNodeWithTag("cash_tender_input").assertExists()
        compose.runOnIdle { vm.setNetworkOffline(true) }
        compose.onNodeWithTag("cash_tender_input").assertDoesNotExist()
        compose.onNodeWithTag("complete_sale_button").assertDoesNotExist()
        compose.onNodeWithText("Do not collect cash", substring = true).assertIsDisplayed()
        compose.runOnIdle { vm.setLanguage(AppLanguage.AR) }
        compose.onNodeWithText("لا تقبض", substring = true).assertIsDisplayed()
    }

    private fun offlineCheckout(postedCount: Int): com.example.viewmodel.TraderUiState {
        val vm = checkout(grants = paid + setOf("sales.invoice.view", "money.receipt.view"))
        val base = vm.uiState.value
        fun id(suffix: Char) = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789$suffix")
        val lease = OfflineSaleLease(
            leaseId = ClientUuid.random(), companyId = id('A'), actorId = id('B'), deviceId = ClientUuid.random(),
            catalogSnapshotVersion = "1", issuedAt = "2026-11-25T08:00:00Z", expiresAt = "2026-11-25T16:00:00Z",
            postedSalesCount = postedCount, postedTotalAmount = BigDecimal.TEN * postedCount.toBigDecimal(),
            currency = base.businessInfo.defaultCurrency, currencyMinorUnits = base.businessInfo.defaultCurrencyMinorUnits,
            warehouseId = id('C'), cashAccountId = id('D'), walkInCustomerId = id('E'),
            taxRateId = null, taxRate = null, taxCalculation = null,
            maxOfflineHours = 8, maxOfflineSalesCount = 1, maxOfflineTotalAmount = BigDecimal("500")
        )
        val deadline = android.os.SystemClock.elapsedRealtime() + 60_000L
        return base.copy(
            currentSession = base.currentSession.copy(id = lease.actorId.value),
            isNetworkOffline = true, isOfflineSalesCapabilityEnabled = true, activeOfflineSaleLease = lease,
            offlineTender = com.example.data.ProductionTraderRepository.TenderLease(lease, deadline, 0 to BigDecimal.ZERO)
        )
    }

    @Test fun taxMismatchRemovesOpenTenderInBothLanguagesWithoutChangingTheTotal() {
        val offline = offlineCheckout(postedCount = 0)
        val taxed = offline.copy(basket = listOf(offline.basket.single().copy(
            taxRateId = "01JCV8X9M2NQW3TYZ4R5S6789J", taxRateExact = BigDecimal("16"), isTaxInclusive = true
        )))
        assertEquals(0, offline.basketNetTotalExact.compareTo(taxed.basketNetTotalExact))
        val displayed = androidx.compose.runtime.mutableStateOf(taxed.copy(isNetworkOffline = false))
        compose.setContent {
            val state = displayed.value
            SmallTraderTheme(isRtl = state.language.isRtl) {
                CashPaymentScreen(state, onSetExactAmount = {}, onSelectDenomination = {}, onCompleteSale = {})
            }
        }
        compose.onNodeWithTag("cash_tender_input").assertExists()
        for (language in listOf(AppLanguage.EN, AppLanguage.AR)) {
            compose.runOnIdle { displayed.value = taxed.copy(language = language) }
            compose.onNodeWithTag("cash_tender_input").assertDoesNotExist()
            compose.onNodeWithTag("complete_sale_button").assertDoesNotExist()
            compose.onNodeWithText(language.tr("ضريبة", "tax"), substring = true).assertIsDisplayed()
        }
        compose.runOnIdle { displayed.value = offline }
        compose.onNodeWithTag("cash_tender_input").assertExists()
    }

    @Test fun exhaustedLeaseRemovesCashControlsAndExplainsTheLimitInBothLanguages() {
        val offline = offlineCheckout(postedCount = 1)
        val displayed = androidx.compose.runtime.mutableStateOf(offline)
        compose.setContent {
            val state = displayed.value
            SmallTraderTheme(isRtl = state.language.isRtl) {
                CashPaymentScreen(state, onSetExactAmount = {}, onSelectDenomination = {}, onCompleteSale = {})
            }
        }
        compose.onNodeWithTag("cash_tender_input").assertDoesNotExist()
        compose.onNodeWithTag("complete_sale_button").assertDoesNotExist()
        compose.onNodeWithText("number of offline sales", substring = true).assertIsDisplayed()
        compose.runOnIdle { displayed.value = offline.copy(language = AppLanguage.AR) }
        compose.onNodeWithText("لعدد المبيعات", substring = true).assertIsDisplayed()
        compose.runOnIdle { displayed.value = offline.copy(isNetworkOffline = false) }
        compose.onNodeWithTag("cash_tender_input").assertExists()
        assertTrue(posted.isEmpty())
    }

    @Test fun missingReceiptGrantAllowsOnlyExplicitUnpaidSale() = fullCredit(AppLanguage.EN)
    @Test fun arabicFullCredit() = fullCredit(AppLanguage.AR)

    private fun fullCredit(language: AppLanguage) {
        val vm = checkout(language, grants = setOf("sales.invoice.create", "sales.invoice.post", "customers.view"))
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
        assertEquals("", vm.uiState.value.cashInputText)
        vm.completeCashSale()
        assertTrue(posted.isEmpty())
        vm.dismissCheckoutError()
        compose.setContent {
            SmallTraderTheme(isRtl = language.isRtl) {
                CashPaymentScreen(vm.uiState.value, onSetExactAmount = {}, onSelectDenomination = {},
                    onCompleteSale = {}, onCompleteCreditSale = { vm.completeCashSale(true) })
            }
        }
        compose.onNodeWithTag("cash_tender_input").assertDoesNotExist()
        compose.onNodeWithTag("cash_exact_button").assertDoesNotExist()
        compose.onNodeWithTag("payment_mode_credit_tab").performScrollTo().performClick()
        compose.onNodeWithTag("payment_credit_limit_warning").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("complete_credit_sale_button").performClick()
        compose.runOnIdle {
            assertEquals(0, posted.single().cashReceivedExact.signum())
            assertEquals(0, posted.single().remainingDebitExact.compareTo(BigDecimal("100")))
        }
    }

    @Test fun cashierSeesWhyReviewIsBlockedInBothLanguages() {
        val state = checkout(grants = cashier).uiState.value
        val lang = androidx.compose.runtime.mutableStateOf(AppLanguage.EN)
        compose.setContent {
            SmallTraderTheme(isRtl = lang.value.isRtl) {
                com.example.ui.screens.InvoiceReviewScreen(
                    state.copy(language = lang.value), onAddMoreItems = {}, onIncrementProduct = {},
                    onDecrementProduct = {}, onRemoveProduct = {}, onSelectDiscountPreset = {},
                    onUpdateCustomDiscount = {}, onUpdateCustomerNote = {}, onAssignCustomer = {},
                    onProceedToCashPayment = { fail("Unexpected checkout") }
                )
            }
        }
        for (language in listOf(AppLanguage.EN, AppLanguage.AR)) {
            compose.runOnIdle { lang.value = language }
            compose.onNodeWithTag("proceed_to_cash_payment_button").assertIsNotEnabled()
            compose.onNodeWithText(language.tr("ترحيل", "post sales"), substring = true).assertIsDisplayed()
        }
    }

    @Test fun noFallbackOrImplicitAccessToCustomerAccounts() {
        for (grants in listOf(null, emptySet(), paid - "money.receipt.create", paid - "money.receipt.allocate")) {
            val vm = checkout(grants = grants)
            assertEquals(grants?.contains("sales.invoice.create") == true,
                com.example.ui.navigation.MerchantAction.SALE.allowed(vm.uiState.value.currentSession))
            vm.navigateTo(TraderScreen.CASH_PAYMENT)
            assertNotEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
            assertEquals("", vm.uiState.value.cashInputText)
            vm.completeCashSale()
            vm.completeCashSale(true)
        }
        assertTrue(posted.isEmpty())
        val vm = checkout(grants = paid)
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
        assertNull(vm.uiState.value.selectedCustomer)
        vm.setCashExactAmount()
        vm.completeCashSale()
        assertTrue(posted.single().isPaidInFull)
    }

    @Test fun currencyScaleIsIndependentOfTheCashEntryScale() {
        val base = checkout(price = "50").uiState.value
        fun state(total: String, scale: Int) = base.copy(
            businessInfo = base.businessInfo.copy(defaultCurrencyMinorUnits = scale),
            basket = listOf(base.basket.single().copy(precomputedLineTotalExact = BigDecimal(total))),
            cashInputText = "1"
        )
        val current = androidx.compose.runtime.mutableStateOf(base)
        compose.setContent {
            SmallTraderTheme(isRtl = false) {
                com.example.ui.screens.InvoiceReviewScreen(
                    current.value, onAddMoreItems = {}, onIncrementProduct = {}, onDecrementProduct = {},
                    onRemoveProduct = {}, onSelectDiscountPreset = {}, onUpdateCustomDiscount = {},
                    onUpdateCustomerNote = {}, onAssignCustomer = {}, onProceedToCashPayment = {}
                )
            }
        }
        fun ready(total: String, scale: Int) = run {
            compose.runOnIdle { current.value = state(total, scale) }
            compose.onNodeWithTag("proceed_to_cash_payment_button")
        }
        for (scale in 0..6) {
            val max = "99999999999999" + if (scale == 0) "" else "." + "9".repeat(scale)
            ready(max, scale).assertIsEnabled()
            assertEquals(scale <= 2, state(max, scale).hasPartialTender)
            ready("100000000000000", scale).assertIsNotEnabled()
            ready("1." + "0".repeat(scale) + "1", scale).assertIsNotEnabled()
        }
        for (invalid in listOf("0", "-1", "1.0000000")) {
            ready(invalid, 6).assertIsNotEnabled()
        }
        ready("1", 7).assertIsNotEnabled()
    }

    @Test fun singleOversizedLineStaysExactAndEditableUntilTheQuantityIsReduced() {
        val vm = checkout(price = "50000000000000.00")
        val original = vm.uiState.value
        val line = original.basket.single()
        vm.incrementBasketLine(line.lineId)
        val oversized = vm.uiState.value
        assertEquals(0, oversized.basketNetTotalExact.compareTo(BigDecimal("100000000000000")))
        assertNull(oversized.partialSaleReview())
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertNotEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
        vm.completeCashSale()
        vm.completeCashSale(true)
        assertTrue(posted.isEmpty())
        assertEquals(oversized.basket, vm.uiState.value.basket)
        assertEquals(original.currentSaleClientEventId, vm.uiState.value.currentSaleClientEventId)
        vm.decrementBasketLine(line.lineId)
        assertEquals(0, original.basketNetTotalExact.compareTo(vm.uiState.value.basketNetTotalExact))
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
    }

    @Test fun fractionalCashOnlySuggestsCreditWhenTheCustomerAccountIsAvailable() {
        val base = checkout(grants = paid).uiState.value
        val state = androidx.compose.runtime.mutableStateOf(base.copy(
            businessInfo = base.businessInfo.copy(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            basket = listOf(base.basket.single().copy(precomputedLineTotalExact = BigDecimal("9.833")))
        ))
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                CashPaymentScreen(state.value, onSetExactAmount = {}, onSelectDenomination = {}, onCompleteSale = {})
            }
        }
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            val credit = lang.tr("اختر البيع الآجل", "select credit sale")
            for (allowed in listOf(false, true)) {
                compose.runOnIdle {
                    val grants = if (allowed) paid + "customers.view" else paid
                    state.value = state.value.copy(language = lang, currentSession = base.currentSession.copy(permissions = grants))
                }
                compose.onNodeWithTag("cash_collection_unrepresentable_warning").performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("complete_sale_button").assertIsNotEnabled()
                val tab = compose.onNodeWithTag("payment_mode_credit_tab")
                val messages = compose.onAllNodes(androidx.compose.ui.test.hasText(credit, substring = true, ignoreCase = true))
                    .fetchSemanticsNodes()
                if (allowed) {
                    tab.assertExists()
                    assertEquals(2, messages.size)
                } else {
                    tab.assertDoesNotExist()
                    assertTrue(messages.isEmpty())
                }
            }
        }
    }

    @Test fun oversizeBasketCannotBeCollectedOrPostedOnAccount() {
        val vm = checkout(price = "50000000000000.00", secondLine = true)
        val before = vm.uiState.value
        vm.navigateTo(TraderScreen.CASH_PAYMENT)
        assertNotEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
        assertEquals("", vm.uiState.value.cashInputText)
        vm.completeCashSale(true)
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("total"))
        assertTrue(vm.uiState.value.checkoutErrorAr.orEmpty().contains("الإجمالي"))
        assertTrue(posted.isEmpty())
        assertEquals(before.basket, vm.uiState.value.basket)
        assertEquals(before.currentSaleClientEventId, vm.uiState.value.currentSaleClientEventId)
    }

    @Test fun unknownBalanceAndUnsetAlertAllowConfirmedCreditWithoutInventingAmounts() {
        for (party in listOf(customer.copy(balanceExact = null), customer.copy(creditLimitExact = null))) {
            val vm = checkout(party = party)
            val state = vm.uiState.value
            assertFalse(state.wouldCreditExceedCustomerLimit)
            assertEquals(party.balanceExact == null, state.projectedCustomerBalanceIfCreditExact == null)
            vm.completeCashSale(asCreditDebt = true)
            val sale = posted.single { it.clientEventId == state.currentSaleClientEventId }
            assertEquals(0, sale.cashReceivedExact.signum())
            assertEquals(0, sale.remainingDebitExact.compareTo(BigDecimal("100")))
        }
    }

    @Test fun confirmedFullCreditMayCrossAlertOnce() {
        val vm = checkout()
        vm.updateCashInputText("")
        val initial = vm.uiState.value
        assertTrue(initial.wouldCreditExceedCustomerLimit)
        repeat(2) { vm.completeCashSale(asCreditDebt = true) }
        val sale = posted.single()
        assertEquals(initial.currentSaleClientEventId, sale.clientEventId)
        assertEquals(0, sale.cashReceivedExact.signum())
        assertEquals(0, sale.remainingDebitExact.compareTo(BigDecimal("100")))
    }

    @Test fun confirmedRemainderMayCrossAlertAndRetainsEvent() {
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
        for (party in listOf(customer.copy(balanceExact = null), customer.copy(creditLimitExact = null), customer.copy(creditLimitExact = BigDecimal.ZERO))) {
            requireNotNull(state.copy(customers = listOf(party)).partialSaleReview())
        }
        for (text in listOf("", "0", "40.251", "100", "101")) {
            assertNull(text, state.copy(cashInputText = text).partialSaleReview())
        }
        assertNull(state.copy(selectedCustomerId = null).partialSaleReview())
        assertNull(state.copy(currentSession = state.currentSession.copy(isDemoSession = true)).partialSaleReview())
        for (invalid in listOf(customer.copy(isWalkIn = true),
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
        compose.onNodeWithTag("complete_sale_button").assertDoesNotExist()
        compose.onNodeWithText(language.tr("سيتجاوز الدين مبلغ التنبيه", "Above debt alert"), substring = true).assertIsDisplayed()
        val review = compose.onNodeWithTag("review_partial_payment")
        review.assertIsDisplayed().performClick()
        compose.onNodeWithText(customer.name(language)).assertIsDisplayed()
        compose.onNodeWithText(language.tr("المقبوض نقداً", "Cash received:"), substring = true).assertIsDisplayed()
        compose.onNodeWithText(language.tr("المتبقي على حساب الزبون", "Balance due on account"), substring = true).assertIsDisplayed()
        compose.onNodeWithText(language.tr("إلغاء", "Cancel")).performClick()
        compose.runOnIdle { assertTrue(posted.isEmpty()) }
        review.assertIsDisplayed().performClick()
        compose.onNodeWithTag("confirm_partial_payment").performClick()
        compose.runOnIdle { assertEquals(1, posted.size) }
    }
}

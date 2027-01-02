package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import com.example.model.BusinessInfo
import com.example.model.Customer
import com.example.model.SettlementTarget
import com.example.model.Supplier
import com.example.model.SupplierPayment
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.CustomerDetailScreen
import com.example.ui.screens.CustomerPaymentCollectionDialog
import com.example.ui.screens.CustomerPickerModalSheet
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.screens.PaySupplierDialog
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.hasPartialTender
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
@Config(sdk = [34])
class Phase2FollowOnUiRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun vmAndCashPaymentScreen_subCentCreditExcessAndUnrepresentable_useStitchBidi2dpWithoutRaw3dp() {
        val repo = OfflineDemoTraderRepository(
            initialBusinessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        )
        val vm = TraderViewModel(repo)
        val customer = Customer(
            id = "cust_jod_limit",
            nameAr = "زبون دينار",
            nameEn = "JOD Customer",
            phone = "0790000001",
            balanceExact = BigDecimal("10.000"),
            creditLimitExact = BigDecimal("10.000"),
            isDetailLoaded = true
        )

        // 1. VM unrepresentable total (10.001 JOD) -> formats 2dp with LTR isolation, never raw 10.001
        vm.addCustomQuickItem("Exact 10.001", "10.001")
        vm.completeCashSale(asCreditDebt = false)
        val unrepError = vm.uiState.value.checkoutErrorMessage.orEmpty()
        assertTrue("Unrepresentable error should use Stitch 2dp display: $unrepError", unrepError.contains("\u206610.00 JOD\u2069"))
        assertFalse("Unrepresentable error must NOT interpolate raw 10.001: $unrepError", unrepError.contains("10.001"))

        val jOdThreeDpItem = vm.uiState.value.basket.first()

        // 2. VM credit excess by 0.001 JOD -> renders < 0.01 JOD (never 0.00 JOD)
        vm.removeProductFromBasket(jOdThreeDpItem.product.id)
        vm.addCustomQuickItem("Representable 10", "10.00")
        vm.assignCustomerToSale(customer.copy(balanceExact = BigDecimal("0.001"), creditLimitExact = BigDecimal("10.00")))
        assertTrue(vm.uiState.value.wouldCreditExceedCustomerLimit)
        assertEquals(0, BigDecimal("0.001").compareTo(vm.uiState.value.creditCeilingExcessExact))

        // 3. CashPaymentScreen renders unrepresentable banner without raw 10.001 and credit ceiling excess < 0.01 JOD with LTR isolation
        val screenState = TraderUiState(
            language = AppLanguage.AR,
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            basket = listOf(jOdThreeDpItem),
            cashInputText = "10.00",
            selectedCustomerId = customer.id,
            customers = listOf(customer.copy(balanceExact = BigDecimal("0.000"), creditLimitExact = BigDecimal("10.000")))
        )
        assertEquals(0, BigDecimal("0.001").compareTo(screenState.remainingUnpaidExact))
        assertEquals(0, BigDecimal("0.001").compareTo(screenState.creditCeilingExcessExact))

        composeTestRule.setContent {
            SmallTraderTheme(isRtl = true) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    CashPaymentScreen(
                        state = screenState,
                        onSetExactAmount = {},
                        onSelectDenomination = {},
                        onCompleteSale = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cash_collection_unrepresentable_warning").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("ناقص").assertDoesNotExist()
        composeTestRule.onNodeWithTag("recover_exact_cash_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("cash_exact_button").assertDoesNotExist()
        assertEquals("Must NOT leak raw 10.001 in CashPaymentScreen", 0, composeTestRule.onAllNodesWithText("10.001", substring = true).fetchSemanticsNodes().size)
        assertTrue(composeTestRule.onAllNodesWithText("\u206610.00 JOD\u2069", substring = true).fetchSemanticsNodes().isNotEmpty())

        composeTestRule.onNodeWithTag("payment_mode_credit_tab").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("payment_credit_limit_warning").performScrollTo().assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("\u2066< 0.01 JOD\u2069", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun invalidTenderKeepsInputAndHidesCalculatedAmountsEnglish() = checkTender(AppLanguage.EN)

    @Test
    @Config(qualifiers = "ar-rPS-w320dp-h640dp-mdpi")
    fun invalidTenderKeepsInputAndHidesCalculatedAmountsArabic() = checkTender(AppLanguage.AR)

    private fun checkTender(lang: AppLanguage) {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        vm.addCustomQuickItem("Item", "10.00")
        val state = mutableStateOf(vm.uiState.value.copy(language = lang, cashInputText = "20"))
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    CashPaymentScreen(state.value, onSetExactAmount = {}, onSelectDenomination = {}, onCompleteSale = {})
                }
            }
        }
        fun enter(text: String) = composeTestRule.runOnIdle {
            vm.updateCashInputText(text)
            state.value = vm.uiState.value.copy(language = lang)
        }
        val amount = composeTestRule.onNodeWithTag("payment_change_due_text")
        val submit = composeTestRule.onNodeWithTag("complete_sale_button")
        val change = lang.tr("أرجع للزبون", "Give back")
        val short = lang.tr("ناقص", "Short")
        amount.performScrollTo().assertIsDisplayed().assertTextContains("\u206610.00 ₪\u2069")
        for (invalid in listOf("10.0.00", "١٬٢", "20.001")) {
            enter(invalid)
            composeTestRule.onNodeWithTag("cash_tender_input").performScrollTo()
                .assertIsDisplayed().assertTextContains(invalid)
            val hint = lang.tr("راجع المبلغ المقبوض", "Check the cash received")
            assertTrue(composeTestRule.onAllNodesWithText(hint, substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty())
            composeTestRule.onNodeWithTag("payment_cash_received_text").assertTextContains("—")
            amount.assertDoesNotExist()
            composeTestRule.onNodeWithTag("recover_exact_cash_button").assertDoesNotExist()
            composeTestRule.onNodeWithText(change).assertDoesNotExist()
            composeTestRule.onNodeWithText(short).assertDoesNotExist()
            submit.assertIsNotEnabled()
        }
        composeTestRule.onNodeWithText(lang.tr("كم استلمت؟", "How much did you receive?")).performScrollTo().assertIsDisplayed()
        enter("8")
        composeTestRule.onNodeWithTag("cash_exact_button").assertIsEnabled()
        composeTestRule.onNodeWithTag("recover_exact_cash_button").assertIsEnabled()
        composeTestRule.onNodeWithText(short).performScrollTo().assertIsDisplayed()
        amount.performScrollTo().assertIsDisplayed().assertTextContains("\u20662.00 ₪\u2069")
        submit.assertIsNotEnabled()
        enter("10")
        amount.performScrollTo().assertIsDisplayed().assertTextContains("\u20660.00 ₪\u2069")
        submit.assertIsEnabled()
        enter("١٢٫٥٠")
        composeTestRule.onNodeWithText(change).performScrollTo().assertIsDisplayed()
        amount.performScrollTo().assertIsDisplayed().assertTextContains("\u20662.50 ₪\u2069")
        submit.assertIsEnabled()
    }

    @Test
    fun cashPaymentShortfall_vmAndScreen_useStitchBidi2dpWithLtrIsolation() {
        val repo = OfflineDemoTraderRepository(
            initialBusinessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        )
        val vm = TraderViewModel(repo)
        vm.addCustomQuickItem("Item", "10.00")
        vm.updateCashInputText("9.99")
        vm.completeCashSale(asCreditDebt = false)
        val err = vm.uiState.value.checkoutErrorMessage.orEmpty()
        assertTrue("Shortfall message must wrap 0.01 JOD in LTR isolates: $err", err.contains("\u20660.01 JOD\u2069"))
        assertTrue("Full total must wrap 10.00 JOD in LTR isolates: $err", err.contains("\u206610.00 JOD\u2069"))

        // A sub-cent total needs a warning, even with no tender entered.
        val itemTemplate = vm.uiState.value.basket.first()
        val screenState = TraderUiState(
            language = AppLanguage.EN,
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            basket = listOf(itemTemplate.copy(precomputedLineTotalExact = BigDecimal("0.001"))),
            cashInputText = ""
        )
        assertEquals(0, BigDecimal("0.001").compareTo(screenState.remainingUnpaidExact))
        val displayed = mutableStateOf(screenState)
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = displayed.value.language.isRtl) {
                CashPaymentScreen(
                    state = displayed.value,
                    onSetExactAmount = {},
                    onSelectDenomination = {},
                    onCompleteSale = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("cash_collection_unrepresentable_warning").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Net amount (\u2066< 0.01 JOD\u2069)", substring = true).assertExists()
        composeTestRule.onNodeWithText("Collect full amount", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("payment_change_due_text").assertDoesNotExist()
        composeTestRule.onNodeWithTag("recover_exact_cash_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("cash_exact_button").assertDoesNotExist()

        // Two individually valid lines can put the full cash total one cent above the entry limit.
        val boundary = TraderViewModel(OfflineDemoTraderRepository())
        boundary.addCustomQuickItem("Large item", "99999999999999.99")
        boundary.setCashExactAmount()
        assertEquals("99999999999999.99", boundary.uiState.value.cashInputText)
        assertTrue(boundary.uiState.value.isExactCashTendered)
        boundary.addCustomQuickItem("Extra item", "0.01")
        boundary.updateCashInputText("10")
        val over = boundary.uiState.value
        assertEquals(0, BigDecimal("100000000000000.00").compareTo(over.basketNetTotalExact))
        assertFalse(over.cashTotalFitsEntry)
        assertTrue(over.isCashCollectionUnrepresentable)
        val seller = over.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate") + "customers.view")
        assertFalse(over.copy(currentSession = seller).hasPartialTender)
        assertTrue(over.copy(currentSession = seller, basket = over.basket.take(1)).hasPartialTender)
        boundary.setCashExactAmount()
        assertEquals("10", boundary.uiState.value.cashInputText)
        assertTrue(boundary.uiState.value.checkoutErrorEn.orEmpty().contains("too large"))
        assertTrue(boundary.uiState.value.checkoutErrorAr.orEmpty().contains("الحد الأقصى"))
        boundary.dismissCheckoutError()
        boundary.completeCashSale()
        assertTrue(boundary.uiState.value.checkoutErrorEn.orEmpty().contains("too large"))
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            composeTestRule.runOnIdle { displayed.value = over.copy(language = lang) }
            composeTestRule.onNodeWithTag("cash_collection_unrepresentable_warning").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText(lang.tr(
                "يتجاوز الإجمالي الحد الأقصى للدفع نقدًا.", "The total is too large for a cash payment."
            )).assertExists()
            composeTestRule.onNodeWithText(lang.tr(
                "تجاوز الإجمالي حد الدفع نقدًا. عدّل السلة.", "Total exceeds the cash limit. Edit the basket."
            )).assertIsDisplayed()
            composeTestRule.onNodeWithTag("cash_exact_button").assertDoesNotExist()
            composeTestRule.onNodeWithTag("recover_exact_cash_button").assertDoesNotExist()
            composeTestRule.onNodeWithTag("payment_change_due_text").assertDoesNotExist()
            composeTestRule.onNodeWithTag("complete_sale_button").assertIsNotEnabled()
        }
    }

    @Test
    fun invoiceReviewScreen_usesStitchBidi2dpWithoutRawGreaterThan2dp() {
        val repo = OfflineDemoTraderRepository(
            initialBusinessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        )
        val vm = TraderViewModel(repo)
        vm.addCustomQuickItem("SubCent Item", "10.00")
        val itemTemplate = vm.uiState.value.basket.first()
        val reviewState = TraderUiState(
            language = AppLanguage.AR,
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            basket = listOf(itemTemplate),
            discountPreset = com.example.model.DiscountPreset.CUSTOM_ILS,
            customDiscountText = "0.001",
            currentSession = com.example.model.UserSession(
                id = "act_1",
                name = "Cashier",
                username = "cashier",
                role = com.example.model.UserRole.CASHIER,
                branchNameAr = "الفرع",
                branchNameEn = "Main",
                isDemoSession = false,
                permissions = setOf("pos.sale")
            )
        )
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = true) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    InvoiceReviewScreen(
                        state = reviewState,
                        onAddMoreItems = {},
                        onIncrementProduct = {},
                        onDecrementProduct = {},
                        onRemoveProduct = {},
                        onSelectDiscountPreset = {},
                        onUpdateCustomDiscount = {},
                        onUpdateCustomerNote = {},
                        onAssignCustomer = {},
                        onProceedToCashPayment = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).let { scrollable ->
            scrollable.performScrollToNode(androidx.compose.ui.test.hasTestTag("unsupported_discount_recovery_card"))
        }
        assertTrue(composeTestRule.onAllNodesWithText("\u2066< 0.01 JOD\u2069", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("\u206610.00 JOD\u2069", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertEquals("Unsupported discount notice must not leak raw 0.001", 0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun customerSettlementTargets_useTargetCurrency_andShowInline2dpHintOnUnrepresentableAllocation() {
        val custTarget = SettlementTarget(
            targetType = "invoice",
            targetId = "inv_usd_3dp",
            targetNumber = "INV-USD-77",
            businessDate = "2026-11-28",
            dueDate = null,
            daysOverdue = 0,
            currency = "USD",
            currencyMinorUnits = 3,
            originalAmountExact = BigDecimal("45.505"),
            allocatedAmountExact = BigDecimal.ZERO,
            remainingAmountExact = BigDecimal("45.505")
        )
        val customer = Customer(id = "cust_1", nameAr = "زبون", nameEn = "Customer", balanceExact = BigDecimal("10.125"))

        val paymentCurrency = mutableStateOf("JOD")
        composeTestRule.setContent {
            SmallTraderTheme {
                CustomerPaymentCollectionDialog(
                    customer = customer,
                    lang = AppLanguage.EN,
                    onDismiss = {},
                    onConfirmPayment = { _, _, _, _ -> },
                    onConfirmPaymentExact = { _, _, _, _, _ -> },
                    settlementTargets = listOf(custTarget),
                    currency = paymentCurrency.value,
                    minorUnits = 3
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Remaining: \u206645.51\u00A0USD\u2069").assertExists()
        composeTestRule.onNodeWithText("45.51\u00A0JOD", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("45.51 JOD", substring = true).assertDoesNotExist()

        composeTestRule.onNodeWithTag("target_checkbox_invoice_inv_usd_3dp").performScrollTo().assertIsDisplayed().performClick()
        val hint = composeTestRule.onNodeWithTag("target_2dp_hint_invoice_inv_usd_3dp")
        hint.performScrollTo().assertIsDisplayed().assertTextContains("Stay within the balance. Use up to two decimals.")
        composeTestRule.onNodeWithTag("confirm_customer_payment_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("target_allocation_input_invoice_inv_usd_3dp").performScrollTo().performTextInput("45.50")
        composeTestRule.onNodeWithTag("payment_amount_input").performScrollTo().performTextInput("45.50")
        composeTestRule.waitForIdle()
        hint.assertDoesNotExist()
        // Changing the display precision cannot make a cross-currency settlement safe.
        composeTestRule.onNodeWithTag("confirm_customer_payment_button").assertIsNotEnabled()
        composeTestRule.runOnIdle { paymentCurrency.value = "USD" }
        composeTestRule.onNodeWithTag("target_checkbox_invoice_inv_usd_3dp").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("target_allocation_input_invoice_inv_usd_3dp").performScrollTo().performTextReplacement("45.50")
        composeTestRule.onNodeWithTag("payment_amount_input").performScrollTo().performTextReplacement("45.50")
        composeTestRule.onNodeWithTag("confirm_customer_payment_button").assertIsEnabled()
    }

    @Test
    fun supplierSettlementTargets_useTargetCurrency_andShowInline2dpHintOnUnrepresentableAllocation() {
        val supTarget = SettlementTarget(
            targetType = "purchase",
            targetId = "pur_eur_3dp",
            targetNumber = "BILL-EUR-88",
            businessDate = "2026-11-28",
            dueDate = null,
            daysOverdue = 0,
            currency = "EUR",
            currencyMinorUnits = 3,
            originalAmountExact = BigDecimal("72.125"),
            allocatedAmountExact = BigDecimal.ZERO,
            remainingAmountExact = BigDecimal("72.125")
        )
        val supplier = Supplier(id = "sup_1", nameAr = "مورد", nameEn = "Supplier", balanceOwedExact = BigDecimal("15.125"))

        val paymentCurrency = mutableStateOf("JOD")
        composeTestRule.setContent {
            SmallTraderTheme {
                PaySupplierDialog(
                    supplier = supplier,
                    lang = AppLanguage.EN,
                    onDismiss = {},
                    onPaySupplier = { _, _, _ -> Result.success(SupplierPayment("sp_1", "sup_1", "today", 1.0, "")) },
                    onPaySupplierExactWithResult = { _, amount, _, _, _, onComplete ->
                        onComplete(Result.success(SupplierPayment("sp_ack", supplier.id, "today", amount.toDouble(), "")))
                    },
                    settlementTargets = listOf(supTarget),
                    currency = paymentCurrency.value,
                    minorUnits = 3
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Remaining: \u206672.13\u00A0EUR\u2069").assertExists()
        composeTestRule.onNodeWithText("72.13\u00A0JOD", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("72.13 JOD", substring = true).assertDoesNotExist()

        composeTestRule.onNodeWithTag("target_checkbox_purchase_pur_eur_3dp").performScrollTo().assertIsDisplayed().performClick()
        val hint = composeTestRule.onNodeWithTag("target_2dp_hint_purchase_pur_eur_3dp")
        hint.performScrollTo().assertIsDisplayed().assertTextContains("Stay within the balance. Use up to two decimals.")
        composeTestRule.onNodeWithTag("confirm_supplier_payment_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("target_allocation_input_purchase_pur_eur_3dp").performScrollTo().performTextInput("72.12")
        composeTestRule.onNodeWithTag("supplier_pay_amount_input").performScrollTo().performTextInput("72.12")
        composeTestRule.waitForIdle()
        hint.assertDoesNotExist()
        // Changing the display precision cannot make a cross-currency settlement safe.
        composeTestRule.onNodeWithTag("confirm_supplier_payment_button").assertIsNotEnabled()
        composeTestRule.runOnIdle { paymentCurrency.value = "EUR" }
        composeTestRule.onNodeWithTag("target_checkbox_purchase_pur_eur_3dp").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("target_allocation_input_purchase_pur_eur_3dp").performScrollTo().performTextReplacement("72.12")
        composeTestRule.onNodeWithTag("supplier_pay_amount_input").performScrollTo().performTextReplacement("72.12")
        composeTestRule.onNodeWithTag("confirm_supplier_payment_button").assertIsEnabled()
    }

    @Test
    fun customerPicker_zeroCreditLimit_consistentlyShowsExceedsLimitBadge() {
        val repo = OfflineDemoTraderRepository(
            initialBusinessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        )
        val vm = TraderViewModel(repo)
        vm.addCustomQuickItem("Picker Item", "10.00")
        val itemTemplate = vm.uiState.value.basket.first()

        val zeroLimitCust = Customer(
            id = "cust_zero_limit",
            nameAr = "زبون سقف صفر",
            nameEn = "Zero Limit Customer",
            phone = "0599000000",
            balanceExact = BigDecimal.ZERO,
            creditLimitExact = BigDecimal.ZERO,
            isDetailLoaded = true
        )
        val okLimitCust = Customer(
            id = "cust_ok_limit",
            nameAr = "زبون مسموح",
            nameEn = "OK Limit Customer",
            phone = "0599000001",
            balanceExact = BigDecimal.ZERO,
            creditLimitExact = BigDecimal("500.00"),
            isDetailLoaded = true
        )

        composeTestRule.setContent {
            SmallTraderTheme {
                CustomerPickerModalSheet(
                    customers = listOf(zeroLimitCust, okLimitCust),
                    selectedCustomerId = null,
                    basketNetTotalIls = 10.0,
                    lang = AppLanguage.EN,
                    onDismiss = {},
                    onSelectCustomer = {},
                    state = TraderUiState(
                        language = AppLanguage.EN,
                        businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
                        basket = listOf(itemTemplate)
                    )
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Zero Limit Customer").assertIsDisplayed()
        composeTestRule.onNodeWithText("Full credit alert").assertIsDisplayed()
    }

    @Test
    fun editCustomerDialog_usesActiveBusinessCurrency_insteadOfHardcodedShekel() = editAlert(AppLanguage.EN)

    @Test
    fun arabicAlertRejectsInvalidPasteAndAllowsExplicitClear() = editAlert(AppLanguage.AR)

    private fun editAlert(lang: AppLanguage) {
        val cust = Customer(
            id = "cust_jod_edit",
            nameAr = "زبون التعديل",
            nameEn = "Editable JOD Customer",
            phone = "0791234567",
            balanceExact = BigDecimal("25.00"),
            creditLimitExact = BigDecimal("100.00"),
            isDetailLoaded = true
        )
        val uiState = TraderUiState(
            language = lang,
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3),
            customers = listOf(cust),
            selectedCustomerForDetail = cust
        )

        val saved = mutableListOf<Pair<Boolean, BigDecimal?>>()
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                CustomerDetailScreen(
                    state = uiState,
                    onBack = {},
                    onOpenPaymentDialog = {},
                    onStartSaleForCustomer = {},
                    onUpdateCustomerWithDetails = { _, _, _, _, _, _, changed, value, onComplete ->
                        saved.add(changed to value)
                        onComplete(true)
                    }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("edit_customer_button").performClick()
        composeTestRule.waitForIdle()
        val label = lang.tr("تنبيه اختياري عند تجاوز الدين", "Optional debt alert")
        composeTestRule.onNodeWithText("$label (JOD)", substring = true).performScrollTo().assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithText("$label (₪)", substring = true).fetchSemanticsNodes().size)
        val field = composeTestRule.onNodeWithTag("edit_customer_limit_input")
        val save = composeTestRule.onNodeWithTag("confirm_edit_customer_button")
        for (invalid in listOf("abc", "-25", " ", "٢٥س")) {
            field.performTextReplacement(invalid)
            save.assertIsNotEnabled()
        }
        assertTrue(saved.isEmpty())
        field.performTextReplacement("")
        save.assertIsEnabled().performClick()
        composeTestRule.runOnIdle { assertEquals(true to null, saved.single()) }
    }
}

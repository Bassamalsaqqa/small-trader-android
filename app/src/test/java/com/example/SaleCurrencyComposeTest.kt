package com.example

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.InvoiceRecord
import com.example.model.TraderScreen
import com.example.ui.components.SimulatedBarcodeScannerSheet
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.screens.NewSaleScreen
import com.example.ui.screens.ReceiptScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
class SaleCurrencyComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun englishJod() = checkSale(AppLanguage.EN, "JOD")
    @Test fun arabicJod() = checkSale(AppLanguage.AR, "JOD")
    @Test fun englishIls() = checkSale(AppLanguage.EN, "ILS")
    @Test fun arabicIls() = checkSale(AppLanguage.AR, "ILS")

    private enum class Step { HOME, SALE, SCAN, FEEDBACK, REVIEW, PAYMENT, RECEIPT }

    private fun checkSale(language: AppLanguage, currency: String) {
        val jod = currency == "JOD"
        val scale = if (jod) 3 else 2
        val amount = BigDecimal(if (jod) "10.005" else "10.00")
        val expected = if (jod) "10.01 JOD" else "10.00 ₪"
        val product = OfflineDemoTraderRepository().getProducts().first().copy(
            priceExact = amount, saleCurrencyMinorUnits = scale, isStockTracked = false,
            taxRateExact = BigDecimal.ZERO, taxRateId = null, isTaxInclusive = false
        )
        val basket = listOf(BasketItem(product, BigDecimal.ONE))
        val initial = TraderUiState(language = language, products = listOf(product), basket = basket)
        val resolved = initial.copy(
            currentSession = initial.currentSession.copy(isDemoSession = false),
            readStatus = TraderScreen.entries.associateWith { ReadStatus.READY },
            businessInfo = initial.businessInfo.copy(
                defaultCurrency = currency, defaultCurrencyMinorUnits = scale
            )
        )
        val receipt = InvoiceRecord(
            id = "sale", invoiceNumber = 42, timestamp = "2026-12-01", items = basket,
            subtotalExact = amount, discountExact = BigDecimal.ZERO, netTotalExact = amount,
            cashReceivedExact = amount, changeReturnedExact = BigDecimal.ZERO,
            customerNote = "", cashierNameAr = "", cashierNameEn = "",
            currency = currency, currencyMinorUnits = scale
        )
        val step = mutableStateOf(Step.HOME)
        val current = mutableStateOf(resolved)
        compose.setContent {
            val state = current.value
            SmallTraderTheme(darkTheme = false, isRtl = language.isRtl) {
                when (step.value) {
                    Step.HOME -> HomeScreen(
                        state, onStartNewSale = {}, onOpenScanner = {}, onOpenPrinter = {},
                        onOpenCustomItem = {}, onReviewBasket = {}, onOpenInvoice = {},
                        onViewAllInvoices = {}, onRestockProduct = {}, onAddProductToSale = {},
                        onNavigateToCatalog = {}, onNavigateToCustomers = {}, onNavigateToSuppliers = {},
                        onNavigateToExpenses = {}, onNavigateToReports = {}, onNavigateToSettings = {}
                    )
                    Step.SALE -> NewSaleScreen(
                        state, onSearchQueryChange = {}, onSelectCategory = {}, onAddProduct = {},
                        onDecrementProduct = {}, onRemoveProduct = {}, onClearBasket = {},
                        onOpenScanner = {}, onOpenCustomItem = {}, onProceedToInvoiceReview = {}
                    )
                    Step.SCAN, Step.FEEDBACK -> SimulatedBarcodeScannerSheet(
                        if (step.value == Step.SCAN) state else state.copy(
                            lastScannedBannerAr = "تمت الإضافة", lastScannedBannerEn = "Added"
                        ),
                        onDismiss = {}, onScanProduct = {}, onScanRandom = {},
                        onManualInputChange = {}, onSubmitManual = {}
                    )
                    Step.REVIEW -> InvoiceReviewScreen(
                        state, onAddMoreItems = {}, onIncrementProduct = {}, onDecrementProduct = {},
                        onRemoveProduct = {}, onSelectDiscountPreset = {}, onUpdateCustomDiscount = {},
                        onUpdateCustomerNote = {}, onAssignCustomer = {}, onProceedToCashPayment = {}
                    )
                    Step.PAYMENT -> CashPaymentScreen(
                        state, onSetExactAmount = {}, onSelectDenomination = {}, onCompleteSale = {}
                    )
                    Step.RECEIPT -> ReceiptScreen(
                        state.copy(activeReceipt = receipt, businessInfo = state.businessInfo.copy(defaultCurrency = "USD")),
                        onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {}
                    )
                }
            }
        }
        fun show(next: Step) = compose.runOnIdle { step.value = next }
        fun total(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
            .assertTextContains(expected, substring = true)

        fun scannerSummary() = compose.onNodeWithText(
            "1 " + (if (language == AppLanguage.AR) "أصناف" else "items"),
            substring = true, useUnmergedTree = true
        )
        val home = compose.onNodeWithTag("home_resume_review_button")
        if (jod) {
            val pending = product.copy(taxRateExact = null)
            val estimate = language.tr("تقديري", "Est.") + " \u2066$expected\u2069"
            val missing = language.tr("السعر قيد التحديد", "Price pending")
            for ((sku, label) in listOf(pending to estimate, pending.copy(priceExact = null) to missing)) {
                compose.runOnIdle {
                    current.value = resolved.copy(basket = listOf(BasketItem(sku, BigDecimal.ONE)))
                }
                home.assertTextContains(label)
                for (scan in listOf(Step.SCAN, Step.FEEDBACK)) {
                    show(scan)
                    scannerSummary().assertTextContains(label, substring = true)
                }
                show(Step.HOME)
            }
            compose.runOnIdle { current.value = resolved }
        }
        home.assertTextContains("\u2066$expected\u2069")
        show(Step.SALE)
        total("basket_subtotal_text")
        compose.onNodeWithTag("toggle_basket_drawer_button").performClick()
        compose.onNodeWithText("$expected\u2069 ×", substring = true, useUnmergedTree = true)
            .assertTextContains("= \u2066$expected", substring = true)
        for (scan in listOf(Step.SCAN, Step.FEEDBACK)) {
            show(scan)
            compose.onNodeWithTag("manual_barcode_input").assertExists()
            compose.onNodeWithText(language.tr("وضع المحاكاة", "Simulation")).assertDoesNotExist()
            scannerSummary().assertTextContains(expected, substring = true)
        }
        show(Step.REVIEW)
        total("invoice_net_total_text")
        show(Step.PAYMENT)
        total("payment_total_due_text")
        show(Step.RECEIPT)
        compose.onNodeWithTag("print_bluetooth_receipt_button").assertDoesNotExist()
        compose.onNodeWithTag("share_receipt_button").assertTextContains(language.tr("مشاركة", "Share"))
        compose.onNodeWithTag("copy_receipt_text_button").assertTextContains(language.tr("نسخ", "Copy"))
        compose.onAllNodesWithText(expected, substring = true, useUnmergedTree = true)[0].assertExists()
    }
}

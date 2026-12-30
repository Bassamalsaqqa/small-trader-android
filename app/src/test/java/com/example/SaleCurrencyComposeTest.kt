package com.example

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.InvoiceRecord
import com.example.model.SaleDraft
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

    private fun render(current: MutableState<TraderUiState>, step: MutableState<Step>, receipt: InvoiceRecord? = null) {
        compose.setContent {
            val state = current.value
            val language = state.language
            SmallTraderTheme(darkTheme = false, isRtl = language.isRtl) {
                when (step.value) {
                    Step.HOME -> HomeScreen(
                        state, onStartNewSale = {}, onOpenScanner = {},
                        onOpenCustomItem = {}, onReviewBasket = {}, onOpenInvoice = {},
                        onViewAllInvoices = {},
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
                        onUpdateCustomerNote = {}, onAssignCustomer = {}, onProceedToCashPayment = {},
                        onResumeDraft = {}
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
    }

    @Test fun mixedBasketEnglish() = checkMixedBasket(AppLanguage.EN)
    @Test fun mixedBasketArabic() = checkMixedBasket(AppLanguage.AR)

    private fun checkMixedBasket(lang: AppLanguage) {
        val kg = OfflineDemoTraderRepository().getProducts().first().copy(
            unitAr = "كغم", unitEn = "kg", priceExact = BigDecimal("10.00"),
            isStockTracked = true, stockCountExact = BigDecimal.TEN, conversionToBaseExact = BigDecimal.ONE
        )
        val piece = kg.copy(id = "piece", unitAr = "قطعة", unitEn = "pc")
        val basket = listOf(BasketItem(kg, 2), BasketItem(piece, 3))
        val draft = SaleDraft("mixed", "مسودة", "Draft", "10:15", basket)
        val initial = TraderUiState(language = lang, products = listOf(kg, piece), basket = basket, savedDrafts = listOf(draft))
        val current = mutableStateOf(initial)
        val step = mutableStateOf(Step.HOME)
        render(current, step)
        val lines = lang.tr("سطران", "2 lines")
        val home = compose.onNodeWithTag("home_resume_review_button")
        home.assertTextContains(lang.tr("متابعة البيع ($lines)", "Resume Sale ($lines)"))
        compose.runOnIdle {
            current.value = initial.copy(basket = listOf(BasketItem(kg.copy(unitAr = "", unitEn = ""), 7)))
        }
        home.assertTextContains(lang.tr("سطر واحد", "1 line"), substring = true)
        compose.runOnIdle {
            current.value = initial
            step.value = Step.SALE
        }
        compose.onNodeWithTag("toggle_basket_drawer_button")
            .assertTextContains("2")
            .assertTextContains(lang.tr("$lines في السلة", "$lines in basket"))
            .performClick()
        compose.onNodeWithText(lang.tr("× 2 كغم", "× 2 kg"), substring = true, useUnmergedTree = true).assertExists()
        compose.runOnIdle { step.value = Step.SCAN }
        compose.onNodeWithText(lang.tr("السلة الحالية: $lines", "Current basket: $lines"), substring = true).assertExists()
        compose.runOnIdle { step.value = Step.REVIEW }
        compose.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertTextContains(lang.tr("خصم مخزون: $lines", "Stock out: $lines"))
        val list = compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText(lang.tr("$lines • المجموع", "$lines • Total"), substring = true))
        list.performScrollToNode(hasText(lang.tr("الكمية: 2 كغم • سعر الوحدة", "Qty: 2 kg • Unit price"), substring = true))
        list.performScrollToNode(hasText(lang.tr("الكمية: 3 قطعة", "Qty: 3 pc"), substring = true))
        list.performScrollToNode(hasTestTag("toggle_saved_drafts_button"))
        compose.onNodeWithTag("toggle_saved_drafts_button").performClick()
        list.performScrollToNode(hasText("$lines • \u206650.00 ₪\u2069 • \u206610:15\u2069"))
        compose.runOnIdle {
            val pack = kg.copy(unitAr = "علبة", unitEn = "Box", conversionToBaseExact = BigDecimal("4"),
                stockUnitAr = "قطعة", stockUnitEn = "pc")
            current.value = initial.copy(basket = listOf(BasketItem(pack, 2), BasketItem(piece.copy(isStockTracked = false), 3)))
        }
        compose.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertTextContains(lang.tr("خصم مخزون: 8 قطعة", "Stock: -8 pc"), substring = true)
        compose.runOnIdle {
            current.value = initial.copy(basket = listOf(BasketItem(kg.copy(conversionToBaseExact = BigDecimal("4"),
                stockUnitAr = null, stockUnitEn = null), 2)))
        }
        compose.onNodeWithTag("dock_stock_impact_text", useUnmergedTree = true)
            .assertTextContains(lang.tr("خصم مخزون: سطر واحد", "Stock out: 1 line"))
    }

    private fun checkSale(language: AppLanguage, currency: String) {
        val jod = currency == "JOD"
        val scale = if (jod) 3 else 2
        val amount = BigDecimal(if (jod) "10.005" else "10.00")
        val expected = if (jod) "10.01 JOD" else "10.00 ₪"
        val scannerAmount = if (jod) "\u206610.01\u00A0JOD\u2069" else "\u206610.00\u00A0₪\u2069"
        val product = OfflineDemoTraderRepository().getProducts().first().copy(
            priceExact = amount, saleCurrencyMinorUnits = scale, isStockTracked = false,
            taxRateExact = BigDecimal.ZERO, taxRateId = null, isTaxInclusive = false
        )
        val basket = listOf(BasketItem(product, BigDecimal.ONE))
        val initial = TraderUiState(language = language, products = listOf(product), basket = basket)
        val resolved = initial.copy(
            currentSession = initial.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")),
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
        render(current, step, receipt)
        fun show(next: Step) = compose.runOnIdle { step.value = next }
        fun total(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
            .assertTextContains(expected, substring = true)

        fun scannerSummary() = compose.onNodeWithText(
            language.tr("سطر واحد", "1 line"),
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
                    val scannerLabel = if (label == estimate) language.tr("تقديري", "Est.") + " " + scannerAmount else missing
                    scannerSummary().assertTextContains(scannerLabel, substring = true)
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
            scannerSummary().assertTextContains(scannerAmount, substring = true)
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

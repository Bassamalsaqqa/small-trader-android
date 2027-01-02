package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonBoolean
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.merchantread.CustomerStatementAging
import com.example.data.mobile.merchantread.CustomerStatementCurrencySummary
import com.example.data.mobile.merchantread.CustomerStatementEntry
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.model.*
import com.example.ui.components.TraderDialog
import com.example.ui.navigation.MerchantAction
import com.example.ui.screens.*
import com.example.ui.shell.QuickPartyPickerDialog
import com.example.ui.theme.SmallTraderTheme
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.ExpenseRecovery
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.quantityWithUnitLabel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.math.BigDecimal
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
class InkJadeJourneyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private fun field(tag: String) = rule.onNodeWithTag(tag)
    private fun textIn(tag: String, text: String) = rule.onNode(
        hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true
    )
    private fun SemanticsNodeInteraction.whole() = apply {
        assertIsDisplayed()
        assertEquals(getUnclippedBoundsInRoot(), getBoundsInRoot())
    }
    private fun SemanticsNodeInteraction.tap() = whole().performTouchInput { click() }

    // Scroll the ledger vertically. Bound the steps to avoid repeated edge alignment in RTL.
    private fun SemanticsNodeInteraction.revealBelow(matcher: SemanticsMatcher) {
        val step = fetchSemanticsNode().boundsInRoot.height / 4
        repeat(8) {
            val target = rule.onAllNodes(matcher).fetchSemanticsNodes().singleOrNull()
            if (target != null && target.boundsInRoot.height >= target.size.height && target.size.height > 0) return
            performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, step) }
        }
        rule.onNode(matcher).whole()
    }

    private fun capture(name: String, lang: AppLanguage, dialog: Boolean = false) {
        rule.mainClock.advanceTimeBy(400)
        val output = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return
        val bitmap = rule.runOnIdle {
            val window = if (dialog) requireNotNull(ShadowDialog.getLatestDialog()?.window) else rule.activity.window
            val view = window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            val dir = File(output, "journeys").apply { mkdirs() }
            File(dir, "$name-${lang.code}.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun twoBottlesPaidThroughReceiptHomeAndHistoryEnglish() = paidSale(AppLanguage.EN)
    @Test fun twoBottlesPaidThroughReceiptHomeAndHistoryArabic() = paidSale(AppLanguage.AR)

    @Test fun homeDistinguishesMissingRecentInvoicesFromAConfirmedEmptyList() {
        val session = SampleCatalog.demoStaff.first().copy(isDemoSession = false,
            permissions = setOf("reports.financial.view", "sales.invoice.view"))
        var state by mutableStateOf(TraderUiState(currentSession = session))
        rule.setContent {
            SmallTraderTheme(isRtl = state.language.isRtl) {
                Surface {
                    HomeScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                }
            }
        }
        for (lang in AppLanguage.entries) {
            val sample = postedHomeSample(lang)
            val missing = sample.copy(recentInvoices = emptyList())
            val zero = missing.copy(salesTodayCount = 0, salesTodayTotal = BigDecimal.ZERO)
            val ready = TraderUiState(language = lang, currentSession = session, liveHomeMetrics = sample)
            val count = lang.tr("عدد الفواتير \u20663\u2069", "3 invoices")
            val unavailable = lang.tr("تعذّر عرض آخر الفواتير.", "Recent invoices unavailable.")
            val empty = lang.tr("لا توجد فواتير حديثة.", "No recent invoices.")
            fun absent(text: String) {
                rule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).assertCountEquals(0)
                rule.onAllNodesWithContentDescription(text, substring = true, useUnmergedTree = true).assertCountEquals(0)
            }
            fun noSalesData() {
                for (value in listOf(count, "172.00", "INV-1048", lang.tr("أمل", "Amal"), empty)) absent(value)
                field("recent_invoice_1048").assertDoesNotExist()
            }
            rule.runOnIdle { state = ready.copy(liveHomeMetrics = missing) }
            field("home_sales_total").readable().ordered("172.00", "USD")
            rule.onNodeWithText(count).readable()
            rule.onNodeWithText(unavailable).readable()
            absent(empty)
            absent(lang.tr("لا توجد فواتير بعد.", "No invoices yet."))
            capture("recent-missing", lang)
            rule.runOnIdle { state = ready.copy(liveHomeMetrics = zero) }
            rule.onNodeWithText(empty).readable()
            absent(unavailable)
            capture("recent-empty", lang)
            rule.runOnIdle { state = ready.copy(liveHomeMetrics = missing.copy(salesTodayCount = null, salesTodayTotal = null)) }
            noSalesData()
            rule.onNodeWithText(unavailable).readable()
            rule.runOnIdle { state = ready.copy(invoiceAccessDenied = true) }
            noSalesData()
            rule.onNodeWithText(unavailable).readable()
            rule.runOnIdle { state = ready.copy(currentSession = session.copy(permissions = setOf("reports.financial.view"))) }
            noSalesData()
            field("view_all_invoices_button").assertDoesNotExist()
            for (status in listOf(ReadStatus.LOADING, ReadStatus.FAILED)) {
                rule.runOnIdle { state = ready.copy(readStatus = mapOf(TraderScreen.HOME to status)) }
                noSalesData()
                if (status == ReadStatus.FAILED) rule.onNodeWithText(unavailable).readable() else absent(unavailable)
            }
            rule.runOnIdle { state = ready }
            rule.onNodeWithText(count).readable()
            absent(unavailable)
            absent(empty)
            field("recent_invoice_1048").whole()
            field("recent_invoice_1047").performScrollTo().whole()
            capture("recent-loaded", lang)
            // A zero count is scoped to today. Yesterday's invoices can still be recent.
            rule.runOnIdle { state = ready.copy(liveHomeMetrics = zero.copy(
                recentInvoices = listOf(sample.recentInvoices.first().copy(date = "2026-01-01")))) }
            field("recent_invoice_1048").whole()
            absent(empty)
        }
    }

    // Simulate 320 × 720 dp after reserving 24 dp for status and 48 dp for navigation.
    @Test @Config(qualifiers = "w320dp-h648dp-port-mdpi", fontScale = 2f,
        instrumentedPackages = ["androidx.compose.foundation.lazy.layout"])
    fun chooseTheRightAccountAfterScrollingSimilarNamesAtDoubleText() {
        val config = rule.activity.resources.configuration
        assertEquals(320, config.screenWidthDp)
        assertEquals(648, config.screenHeightDp)
        assertEquals(2f, config.fontScale, 0f)
        val people = (1..5).map { n ->
            Customer("party_0$n", "مخبز الزيتون للحلويات فرع $n", "Olive Bakery and Sweets Branch $n",
                phone = "0599-23450$n", code = "ACCT-2026-00$n", balanceExact = BigDecimal("1234.56"))
        }
        val suppliers = people.map {
            Supplier(it.id, it.nameAr, it.nameEn, phone = it.phone, code = it.code, balanceOwedExact = it.balanceExact)
        }
        val session = SampleCatalog.demoStaff.first().copy(isDemoSession = false, permissions = setOf(
            "customers.view", "money.receipt.create", "vendors.view", "purchasing.cost.view", "money.vendor_payment.create"))
        var state by mutableStateOf(TraderUiState(currentSession = session, customers = people, suppliers = suppliers))
        var action by mutableStateOf(MerchantAction.COLLECT)
        val picks = mutableListOf<String>()
        rule.setContent {
            SmallTraderTheme(isRtl = state.language.isRtl) {
                key(action, state.language) {
                    QuickPartyPickerDialog(state, action, {}, {}, {},
                        { picks += "collect-${it.id}" }, { picks += "pay-${it.id}" })
                }
            }
        }
        for (lang in AppLanguage.entries) for (mode in listOf(MerchantAction.COLLECT, MerchantAction.PAY)) {
            rule.runOnIdle {
                action = mode
                state = state.copy(language = lang, currentSession = session)
            }
            val prefix = if (mode == MerchantAction.COLLECT) "collect" else "pay"
            val list = field("quick_party_options")
            rule.onNodeWithText(lang.tr("اسم، هاتف، رمز", "Name, phone, code"), useUnmergedTree = true).readable()
            field("quick_party_option_${people.first().id}").assertIsDisplayed()
            for (party in people.takeLast(2)) {
                list.performScrollToKey(party.id)
                val tag = "quick_party_option_${party.id}"
                val name = textIn(tag, party.name(lang)).readable()
                assertEquals(2f, name.layoutInput.density.fontScale, 0f)
                val code = requireNotNull(party.code)
                val phone = requireNotNull(party.phone)
                textIn(tag, code).readable().ordered("ACCT", code.takeLast(3))
                textIn(tag, phone).readable().ordered("0599", phone.takeLast(3))
                textIn(tag, "1,234.56").readable().ordered("1,234.56", "₪")
                val option = field(tag).assertHeightIsAtLeast(48.dp).whole()
                if (party == people.last()) {
                    capture("$prefix-identity-200", lang, dialog = true)
                    val before = picks.size
                    option.tap()
                    rule.runOnIdle {
                        assertEquals(before + 1, picks.size)
                        assertEquals("$prefix-${party.id}", picks.last())
                    }
                }
            }
            if (mode == MerchantAction.PAY) {
                rule.runOnIdle { state = state.copy(currentSession = session.copy(permissions = setOf("vendors.view"))) }
                list.performScrollToKey(people.last().id)
                textIn("quick_party_option_${people.last().id}", lang.tr("غير متاح", "Unavailable")).readable()
                rule.onAllNodesWithText("1,234.56", substring = true, useUnmergedTree = true).assertCountEquals(0)
            }
        }
    }

    @Test fun demoRowsShareSaleTimesWithoutMovingTodaysSalesIntoTheFuture() {
        for (clock in listOf("00:00", "00:02", "06:50", "10:21", "11:45", "16:00")) {
            val now = "2026-12-30 $clock"
            val times = SampleCatalog.SaleTimes(now)
            val bills = SampleCatalog.initialInvoices(SampleCatalog.initialProducts, times).take(3)
            val stamps = bills.map { it.timestamp } + times.draft
            assertTrue(stamps.toString(), stamps.all { it in "2026-12-30 00:00"..now })
            assertEquals(stamps.sortedDescending(), stamps)
            if (clock == "06:50") assertEquals("2026-12-30 06:49", stamps.first())
            if (clock == "16:00") assertEquals("2026-12-30 11:45", stamps.first())
            for (bill in bills.take(2)) {
                val row = SampleCatalog.initialCustomerTransactions(times).single { it.invoiceNumber == bill.invoiceNumber }
                assertEquals(bill.timestamp, row.date)
            }
            for (move in SampleCatalog.initialStockMovements(times).take(2)) assertEquals(stamps.first(), move.date)
        }
    }

    private fun paidSale(lang: AppLanguage) {
        val repo = OfflineDemoTraderRepository()
        val vm = TraderViewModel(repo, lang)
        val bottle = vm.uiState.value.products.single { it.id == "p_olive_oil" }
        val before = repo.getInvoices()
        rule.setContent { SmallTraderApp(vm) }
        field("hero_new_sale_button").tap()
        field("add_product_${bottle.id}").tap()
        field("inc_product_${bottle.id}").tap()
        rule.onNodeWithTag("qty_product_${bottle.id}", useUnmergedTree = true).assertTextContains("2").readable()
        capture("sale-basket", lang)
        field("toggle_basket_drawer_button").tap()
        field("product_catalog_list").assertDoesNotExist()
        field("basket_return_to_products").whole()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        field("product_catalog_list").assertIsDisplayed()
        field("basket_return_to_products").assertDoesNotExist()
        rule.onNodeWithTag("qty_product_${bottle.id}", useUnmergedTree = true).assertTextContains("2").readable()
        field("review_invoice_button").tap()
        val item = vm.uiState.value.basket.single()
        val amount = BigDecimal("76.00")
        assertEquals(0, BigDecimal("38.00").compareTo(item.unitPriceExact))
        assertEquals(0, BigDecimal("2").compareTo(item.quantity))
        assertEquals(0, amount.compareTo(item.lineTotalExact))
        val quantity = quantityWithUnitLabel(item.quantity, bottle.unit(lang))
        assertEquals(lang.tr("2 × زجاجة 1 لتر", "2 × 1L Bottle"), quantity)
        rule.onNodeWithText("38.00", substring = true, useUnmergedTree = true)
            .assertTextContains(quantity, substring = true).readable()
        capture("sale-review", lang)
        field("proceed_to_cash_payment_button").tap()
        assertEquals("76.00", vm.uiState.value.cashInputText)
        field("keypad_btn_C").performScrollTo().tap()
        assertEquals("", vm.uiState.value.cashInputText)
        val toggle = field("toggle_keypad_button")
        toggle.performScrollTo().tap()
        field("cash_key_BACK").performScrollTo()
        for (key in (0..9).map { it.toString() } + listOf(".", "BACK")) {
            field("cash_key_$key").whole().assertIsEnabled().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        assertTrue(field("cash_key_1").getBoundsInRoot().left < field("cash_key_3").getBoundsInRoot().left)
        capture("cash-keypad", lang)
        for (key in listOf("7", "5", ".", "2", "BACK", "5")) field("cash_key_$key").performScrollTo().tap()
        assertEquals("75.5", vm.uiState.value.cashInputText)
        toggle.performScrollTo().tap()
        field("cash_key_BACK").assertDoesNotExist()
        field("cash_exact_button").performScrollTo().tap()
        field("payment_total_due_text").assertTextContains("76.00", substring = true)
        capture("sale-tender", lang)
        val started = WesternFormatters.currentTimestamp()
        field("complete_sale_button").assertIsEnabled().tap()
        field("receipt_completion_banner").assertExists()
        val sale = requireNotNull(vm.uiState.value.activeReceipt)
        assertTrue(sale.timestamp, sale.timestamp in started..WesternFormatters.currentTimestamp())
        assertTrue(sale.timestamp >= before.first().timestamp)
        assertEquals(before.size + 1, repo.getInvoices().size)
        assertEquals(before, repo.getInvoices().drop(1))
        assertEquals(sale.id, repo.getInvoices().first().id)
        assertTrue(sale.isPaidInFull)
        assertEquals(0, sale.remainingDebitExact.signum())
        assertEquals(0, amount.compareTo(sale.cashReceivedExact))
        assertEquals(0, amount.compareTo(sale.netTotalExact))
        val reference = WesternFormatters.formatInvoiceCode(sale.invoiceNumber)
        val status = lang.tr("مدفوعة نقداً", "Paid Cash")
        fun receipt(source: String) {
            val current = requireNotNull(vm.uiState.value.activeReceipt)
            assertEquals(sale.id, current.id)
            assertEquals(item, current.items.single())
            field("receipt_number").assertTextContains(reference, substring = true)
            field("receipt_net_total_value").assertTextContains("76.00", substring = true)
            rule.onNodeWithText(status).performScrollTo().whole()
            capture("sale-$source", lang)
            field("toggle_invoice_details_button").performScrollTo().tap()
            val paper = "thermal_receipt_paper"
            val total = textIn(paper, "= ")
            total.performScrollTo().assertTextContains("76.00", substring = true).readable()
            textIn(paper, bottle.name(lang)).readable()
            textIn(paper, "(${bottle.unit(lang)})").assertTextContains("\u20662\u2069", substring = true).readable()
            textIn(paper, "× ").assertTextContains("38.00", substring = true).readable()
            capture("sale-$source-line", lang)
            field("toggle_invoice_details_button").performScrollTo().tap()
            field(paper).assertDoesNotExist()
            field("receipt_home_button").tap()
        }
        receipt("completed")
        val tag = "recent_invoice_${sale.invoiceNumber}"
        fun open(source: String) {
            val row = field(tag).whole()
            textIn(tag, reference).readable()
            textIn(tag, "76.00").readable()
            textIn(tag, status).readable()
            capture("paid-$source", lang)
            row.tap()
            field("receipt_historical_banner").assertExists()
            receipt(source)
        }
        field("home_screen_list").performScrollToKey("today")
        field("home_sales_total").assertTextContains("272.00", substring = true).readable()
        rule.onNodeWithText(lang.tr("عدد الفواتير \u20664\u2069", "4 invoices")).readable()
        field("home_screen_list").performScrollToKey(sale.id)
        open("home")
        field("nav_invoices_tab").tap()
        val search = field("invoice_search_input")
        search.performTextReplacement(reference)
        val query = search.readable()
        assertEquals(reference, query.layoutInput.text.text)
        assertTrue(query.getBoundingBox(0).left < query.getBoundingBox(1).left)
        field("invoice_filter_PAID").tap().assertIsSelected()
        field("invoice_history_posted_total").assertTextContains("76.00", substring = true)
        field("invoices_history_screen").performScrollToKey("invoice-${sale.id}")
        open("history")
        field("invoices_history_screen").performScrollToIndex(0)
        field("invoice_search_input").assertTextContains(reference)
        field("invoice_filter_PAID").assertIsSelected()
        rule.onNodeWithContentDescription(lang.tr("مسح البحث", "Clear search"))
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).tap()
        field("invoice_search_input").assertTextContains("")
        field("invoice_filter_PAID").assertIsSelected()
        assertEquals(before.size + 1, repo.getInvoices().size)
        val left = repo.getProducts().single { it.id == bottle.id }.stockCountExact
        assertEquals(0, bottle.stockCountExact.subtract(item.quantity).compareTo(left))
        capture("paid-cleared", lang)
    }

    @Test fun peopleAndCatalogEnglish() = directories(AppLanguage.EN)
    @Test fun peopleAndCatalogArabic() = directories(AppLanguage.AR)

    @Test @Config(fontScale = 2f)
    fun paymentPortionKeepsDocumentCurrencyAndValueAtDoubleText() {
        val due = BigDecimal("80.00")
        val cases = mapOf("invoice" to "USD", "purchase" to "EUR", "opening_trade_item" to "ILS")
        var type by mutableStateOf("invoice")
        var lang by mutableStateOf(AppLanguage.EN)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                key(type) {
                    val currency = cases.getValue(type)
                    val bill = SettlementTarget(type, "b", "01", "2026-01-02", currency = currency,
                        originalAmountExact = due, allocatedAmountExact = BigDecimal.ZERO, remainingAmountExact = due)
                    if (type == "purchase") {
                        PaySupplierDialog(Supplier("s", "مورد", "Supplier", balanceOwedExact = due), lang, {},
                            onPaySupplier = { _, _, _ -> error("Unexpected payment") },
                            onPaySupplierExactWithResult = { _, _, _, _, _, _ -> error("Unexpected payment") },
                            settlementTargets = listOf(bill), currency = currency)
                    } else {
                        CustomerPaymentCollectionDialog(Customer("a", "علي", "Ali", balanceExact = due), lang, {},
                            onConfirmPaymentExact = { _, _, _, _, _ -> error("Unexpected receipt") },
                            settlementTargets = listOf(bill), currency = currency)
                    }
                }
            }
        }
        for ((kind, currency) in cases) {
            rule.runOnIdle { type = kind; lang = AppLanguage.EN }
            val suffix = "${kind}_b"
            field("target_checkbox_$suffix").performScrollTo().tap()
            val editor = field("target_allocation_input_$suffix")
            editor.performScrollTo().performTextReplacement("25.25")
            val unit = if (currency == "ILS") "₪" else currency
            for (language in AppLanguage.entries) {
                rule.runOnIdle { lang = language }
                editor.performScrollTo().whole().assertIsEnabled().assertTextContains("25.25")
                val caption = language.tr("المبلغ المخصّص", "Amount to apply") + "\u00A0$unit"
                val layout = rule.onNodeWithText(caption, useUnmergedTree = true).readable()
                assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
                assertEquals(layout.getLineForOffset(caption.lastIndexOf(' ') + 1), layout.getLineForOffset(caption.lastIndex))
                if (unit.length > 1) {
                    assertTrue(layout.getBoundingBox(caption.indexOf(unit)).left < layout.getBoundingBox(caption.lastIndex).left)
                }
                field("target_remainder_$suffix").performScrollTo()
                    .assertTextContains("54.75\u00A0$unit", substring = true).readable().ordered("54.75", unit)
                editor.whole()
                rule.onNodeWithText(caption, useUnmergedTree = true).whole()
                capture("apply-$kind-200", language, dialog = true)
                val party = if (kind == "purchase") "supplier" else "customer"
                val summary = field("${party}_allocation_summary_card").performScrollTo().readable()
                summary.ordered("25.25", unit)
                summary.ordered("0.00", unit)
                capture("applied-$kind-200", language, dialog = true)
            }
        }
    }

    @Test fun missingServerUsesDeviceLocaleAndThemedLayoutWithoutAWorkspace() {
        var requestedLocale by mutableStateOf(Locale.ENGLISH)
        rule.setContent {
            val config = Configuration(LocalConfiguration.current).apply { setLocale(requestedLocale) }
            CompositionLocalProvider(LocalConfiguration provides config) { UnconfiguredLaunch() }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { requestedLocale = Locale.forLanguageTag(language.code) }
            field("staff_unconfigured_screen").whole()
            val title = language.tr("مساحة استعلام الموظفين غير مهيأة", "Staff Workspace Unconfigured")
            val heading = rule.onNodeWithText(title).readable()
            assertEquals(if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr, heading.layoutInput.layoutDirection)
            rule.onNodeWithText(language.tr("اطلب من مسؤول النظام ضبط عنوان الخادم.",
                "Ask your administrator to set the server address.")).readable()
            rule.onAllNodes(hasClickAction()).assertCountEquals(0)
            rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
            capture("unconfigured-launch", language)
        }
        rule.runOnIdle { requestedLocale = Locale.FRENCH }
        rule.onNodeWithText("مساحة استعلام الموظفين غير مهيأة").assertIsDisplayed()
    }

    @Test fun trackedStockInPhoneBasket() = trackedStock(false)
    @Test @Config(qualifiers = "w920dp-h720dp-land-mdpi")
    fun trackedStockInTabletBasket() = trackedStock(true)

    @Test @Config(qualifiers = "w960dp-h600dp-land-mdpi")
    fun tabletCatalogAndLineControlsShareOneBasket() {
        val model = TraderViewModel(OfflineDemoTraderRepository())
        val id = "p_olive_oil"
        fun product() = model.uiState.value.products.single { it.id == id }
        fun control(tag: String) = field(tag).whole().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        fun label(tag: String, value: String) =
            rule.onNodeWithTag(tag, useUnmergedTree = true).assertTextEquals(value).readable()
        fun checkLines(vararg quantities: Int) = rule.runOnIdle {
            val basket = model.uiState.value.basket
            assertEquals(quantities.toList(), basket.map { it.quantity.intValueExact() })
            basket.zip(listOf("38.00", "40.00")).forEach { (line, price) ->
                assertEquals(0, BigDecimal(price).compareTo(line.unitPriceExact))
            }
        }
        rule.setContent { SmallTraderApp(model) }
        field("hero_new_sale_button").tap()
        for (lang in AppLanguage.entries) {
            rule.runOnIdle {
                model.setLanguage(lang)
                model.clearBasket()
                if (product().priceExact?.compareTo(BigDecimal("38.00")) != 0) {
                    assertTrue(model.updateProductPrice(product(), BigDecimal("38.00")))
                }
            }
            control("add_product_$id").tap()
            checkLines(1)
            control("inc_product_$id").assertContentDescriptionEquals(lang.tr("إضافة وحدة من الصنف", "Add one product unit")).tap()
            checkLines(2)
            rule.onNodeWithText(lang.tr("في السلة", "In basket"), useUnmergedTree = true).readable()
            rule.onNodeWithText(lang.tr("كمية السطر", "Line quantity"), useUnmergedTree = true).readable()
            label("qty_product_$id", "2")
            label("basket_qty_$id", "2")
            label("basket_name_$id", product().name(lang))
            capture("tablet-quantity", lang)
            control("basket_dec_$id").tap()
            checkLines(1)
            label("qty_product_$id", "1")
            // A new catalog price must leave the earlier line and its quantity intact.
            rule.runOnIdle { assertTrue(model.updateProductPrice(product(), BigDecimal("40.00"))) }
            val newPrice = lang.tr("سعر الإضافة", "Add at") + " \u206640.00\u00A0₪\u2069 · " + product().unit(lang)
            label("catalog_add_price_$id", newPrice)
            control("inc_product_$id").tap()
            checkLines(1, 1)
            val (old, current) = model.uiState.value.basket
            label("qty_product_$id", lang.tr("سطران", "2 lines"))
            label("catalog_add_price_$id", newPrice)
            control("dec_product_$id").assertIsNotEnabled().tap()
            checkLines(1, 1)
            control("basket_inc_${old.lineId}").assertContentDescriptionEquals(lang.tr("زيادة كمية السطر", "Increase line quantity")).tap()
            checkLines(2, 1)
            control("inc_product_$id").tap()
            checkLines(2, 2)
            control("basket_dec_${current.lineId}").tap()
            checkLines(2, 1)
            label("basket_qty_${old.lineId}", "2")
            label("basket_qty_${current.lineId}", "1")
            assertEquals(0, BigDecimal("116.00").compareTo(model.uiState.value.basketNetTotalExact))
            capture("tablet-mixed-prices", lang)
            control("basket_remove_${current.lineId}").tap()
            checkLines(2)
        }
    }

    @Test fun emptyBasketShowsTheUnitPriceAndStockUsedByTapAndScan() {
        val bottle = SampleCatalog.initialProducts.single { it.id == "p_olive_oil" }.copy(
            productUnitId = "bottle", conversionToBaseExact = BigDecimal.ONE,
            priceExact = BigDecimal("40.00"), isStockTracked = true, stockCountExact = BigDecimal.ONE
        )
        val carton = bottle.copy(
            productUnitId = "carton", unitEn = "Carton", unitAr = "كرتونة",
            conversionToBaseExact = BigDecimal("12"), priceExact = BigDecimal("45.00"),
            stockCountExact = BigDecimal.ZERO
        )
        val models = AppLanguage.entries.associateWith { TraderViewModel(OfflineDemoTraderRepository(listOf(bottle)), it) }
        var model by mutableStateOf(models.values.first())
        val id = bottle.id
        rule.setContent {
            val state by model.uiState.collectAsState()
            val search = state.copy(searchQuery = bottle.barcode, productSearchQuery = bottle.barcode,
                productSearchResults = listOf(carton))
            SmallTraderTheme(isRtl = state.language.isRtl) {
                NewSaleScreen(search, {}, {}, {
                    assertEquals(bottle, it)
                    model.addProductToBasket(it)
                }, model::decrementProductInBasket, {}, {}, {}, {}, {})
            }
        }
        fun checkBottle() {
            val line = rule.runOnIdle { model.uiState.value.basket.single() }
            assertEquals(bottle.productUnitId, line.product.productUnitId)
            assertEquals(bottle.conversionToBaseExact, line.product.conversionToBaseExact)
            assertEquals(BigDecimal.ONE, line.quantity)
            assertEquals(BigDecimal("40.00"), line.unitPriceExact)
            assertEquals(BigDecimal.ONE, line.product.stockCountExact)
            field("inc_product_$id").whole().assertIsNotEnabled()
        }
        for (lang in AppLanguage.entries) {
            rule.runOnIdle { model = models.getValue(lang) }
            assertTrue(model.uiState.value.basket.isEmpty())
            rule.onNodeWithText(lang.tr("صنف واحد", "1 item"), useUnmergedTree = true).readable()
            val editor = field("product_search_input")
            val bounds = editor.fetchSemanticsNode().boundsInRoot
            val clear = field("clear_search_button").whole().fetchSemanticsNode().boundsInRoot
            val room = if (lang.isRtl) bounds.right - clear.right else clear.left - bounds.left
            val results = mutableListOf<TextLayoutResult>()
            editor.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val digits = results.single()
            assertEquals(bottle.barcode, digits.layoutInput.text.text)
            assertEquals(13, digits.getLineEnd(0))
            digits.ordered("625", "014")
            assertTrue(digits.getCursorRect(13).right - digits.getBoundingBox(0).left <= room - 16f)
            rule.onNodeWithTag("catalog_price_$id", useUnmergedTree = true)
                .assertTextEquals("\u206640.00 ₪\u2069").readable().ordered("40.00", "₪")
            textIn("product_card_$id", bottle.unit(lang)).readable()
            textIn("product_card_$id", lang.tr("متبقي 1", "Only 1 left")).readable()
            val add = field("add_product_$id").assertIsEnabled().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            capture("first-bottle", lang)
            add.tap()
            checkBottle()
            capture("last-bottle", lang)
            field("dec_product_$id").tap()
            rule.runOnIdle {
                assertTrue(model.uiState.value.basket.isEmpty())
                model.simulateBarcodeScan(carton)
                assertFalse(model.uiState.value.isBannerError)
            }
            checkBottle()
        }
    }

    private fun trackedStock(wide: Boolean) {
        val demo = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val oil = demo.products.single { it.id == "p_olive_oil" }
        val warehouse = requireNotNull(demo.activeWarehouseScope)
        val maximum = oil.stockCountExact
        var lang by mutableStateOf(AppLanguage.EN)
        var quantity by mutableStateOf(maximum)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                val current = demo.copy(
                    language = lang, products = listOf(oil), basket = listOf(BasketItem(oil, quantity)),
                    isRecoveryStockCheckActive = true, warehouseAvailabilityScope = warehouse
                )
                check(current.hasInsufficientBasketStock == (quantity > maximum))
                NewSaleScreen(current, {}, {}, { error("Stock limit exceeded") }, { quantity -= BigDecimal.ONE },
                    {}, {}, {}, {}, {})
            }
        }
        if (!wide) field("toggle_basket_drawer_button").tap()
        val form = if (wide) "tablet" else "phone"
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language; quantity = maximum + BigDecimal.ONE }
            for (over in listOf(true, false)) {
                val phrase = if (over) lang.tr("يتجاوز المتاح (18)", "Exceeds available (18)")
                    else lang.tr("الحد الأقصى (18)", "Max stock (18)")
                rule.onNode(hasText(phrase) and !hasAnyAncestor(hasTestTag("product_catalog_list")), useUnmergedTree = true)
                    .readable()
                val increase = field("basket_inc_${oil.id}").assertIsNotEnabled()
                increase.whole().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                val stage = if (over) "excess" else "maximum"
                capture("basket-$form-$stage", lang)
                field("basket_dec_${oil.id}").tap()
            }
            field("basket_inc_${oil.id}").assertIsEnabled()
        }
        if (!wide) {
            field("basket_return_to_products").tap()
            field("product_catalog_list").assertIsDisplayed()
            field("basket_inc_${oil.id}").assertDoesNotExist()
        }
    }

    @Test @Config(fontScale = 2f)
    fun latinSearchAndBothDirectoriesAtDoubleText() {
        var lang by mutableStateOf(AppLanguage.EN)
        val state = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val customer = state.customers.first { !it.isWalkIn }
        val supplier = state.suppliers.first()
        rule.setContent {
            val current = state.copy(language = lang)
            SmallTraderTheme(isRtl = lang.isRtl) {
                key(lang) {
                    PeopleHubScreen(current, customers = { CustomersScreen(current, {}, {}, {}, {}) },
                        suppliers = { SuppliersScreen(current, {}, {}) })
                }
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            fun inspect(tag: String, id: String, query: String, name: String, detail: String) {
                val list = field("${tag}s_directory_list")
                val input = field("${tag}_search_input").whole()
                input.performClick().performTextInput(query)
                val layout = input.assertIsFocused().readable()
                assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
                assertEquals(query, layout.layoutInput.text.text)
                assertTrue(layout.getCursorRect(query.length).left > layout.getCursorRect(0).left)
                val clear = rule.onNodeWithContentDescription(lang.tr("مسح البحث", "Clear search"))
                clear.whole().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                capture("$tag-search-200", lang)
                list.performScrollToKey(id)
                val row = "${tag}_row_$id"
                textIn(row, name).readable()
                textIn(row, detail).performScrollTo().readable()
                capture("$tag-row-200", lang)
                list.performScrollToKey("directory:search")
                clear.tap()
                input.assertTextContains("")
            }
            inspect("customer", customer.id, "Abu", customer.name(lang), customer.address(lang))
            field("people_hub_tab_suppliers").tap().assertIsSelected()
            inspect("supplier", supplier.id, "Bal", supplier.name(lang), supplier.company(lang))
        }
    }

    private fun directories(lang: AppLanguage) {
        val vm = TraderViewModel(OfflineDemoTraderRepository(), lang)
        val data = vm.uiState.value
        rule.setContent { SmallTraderApp(vm) }
        field("nav_inventory_tab").tap()
        val pack = data.products.single { it.id == "p_zaatar_jenin" }
        val product = "catalog_item_${pack.id}"
        field(product).performScrollTo()
        textIn(product, pack.name(lang)).readable()
        textIn(product, pack.unit(lang)).readable()
        textIn(product, pack.barcode).readable()
        textIn(product, "16.50").readable()
        capture("catalog", lang)
        field(product).tap()
        field("product_detail_screen").assertIsDisplayed()
        rule.onNodeWithText(pack.name(lang), useUnmergedTree = true).readable()
        for (label in listOf(pack.category.label(lang), pack.unit(lang),
            lang.tr("صنف وزني", "Weighted Item"), lang.tr("صنف مخزني", "Stock Item"))) {
            val layout = rule.onNodeWithText(label, useUnmergedTree = true).readable()
            assertEquals(label, 1, layout.lineCount)
        }
        capture("catalog-detail", lang)
        field("product_detail_list").performScrollToIndex(2)
        val unit = pack.stockUnit(lang)
        val stock = field("product_detail_stock_value")
            .assertTextEquals(quantityWithUnitLabel(pack.stockCountExact, unit)).readable()
        assertEquals(1, stock.lineCount)
        val threshold = quantityWithUnitLabel(requireNotNull(pack.minStockThresholdExact), unit)
        for (text in listOf(lang.tr("حد إعادة الطلب (الإنذار)", "Reorder Threshold"), threshold)) {
            assertEquals(text, 1, rule.onNodeWithText(text, useUnmergedTree = true).readable().lineCount)
        }
        capture("catalog-stock", lang)
        rule.runOnIdle { vm.navigateBack() }
        field("nav_people_tab").tap()
        val customer = data.customers.first { !it.isWalkIn }
        val supplier = data.suppliers.first()
        fun search(tag: String, id: String, name: String, detail: String, due: String) {
            val row = "${tag}_row_$id"
            val filter = field("${tag}_filter_$due")
            val input = field("${tag}_search_input")
            val query = name.take(4)
            fun enter(value: String) {
                input.performTextReplacement(value)
                rule.waitUntil(timeoutMillis = 5000) {
                    // The directory debounce uses the Android main looper, outside the Compose animation clock.
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                        .idleFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)
                    val s = vm.uiState.value
                    !s.isSearchingCustomers && !s.isSearchingSuppliers
                }
                input.assertTextContains(value)
            }
            enter(query)
            filter.tap().assertIsSelected()
            textIn(row, name).readable()
            textIn(row, detail).readable()
            val clear = rule.onNodeWithContentDescription(lang.tr("مسح البحث", "Clear search"))
            clear.whole()
            capture("$tag-match", lang)
            clear.tap()
            input.assertTextContains("")
            filter.assertIsSelected()
            clear.assertDoesNotExist()
            field(row).assertIsDisplayed()
            capture("$tag-clear", lang)
            enter("ZZ99999")
            field(row).assertDoesNotExist()
            field("${tag}_zero_results").whole()
            capture("$tag-empty", lang)
            rule.onNodeWithText(lang.tr("عرض الكل", "Show all")).tap()
            field("${tag}_filter_ALL").assertIsSelected()
            input.assertTextContains("")
            field(row).assertIsDisplayed()
            capture("$tag-reset", lang)
        }
        field("people_hub_tab_customers").assertIsSelected()
        search("customer", customer.id, customer.name(lang), customer.address(lang), "DEBTORS")
        field("people_hub_tab_suppliers").tap().assertIsSelected()
        search("supplier", supplier.id, supplier.name(lang), supplier.company(lang), "PAYABLES")
        field("people_hub_tab_customers").tap().assertIsSelected()
        textIn("customer_row_${customer.id}", customer.address(lang)).readable()
        capture("customers-return", lang)
    }

    @Test @Config(fontScale = 2f)
    fun partialFilterTotalsFitAfterScrollingAtDoubleText() {
        val invoices = SampleCatalog.initialInvoices(SampleCatalog.initialProducts)
        val controls = InvoiceHistoryControls()
        var lang by mutableStateOf(AppLanguage.EN)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                Surface { InvoicesHistoryScreen(TraderUiState(language = lang, invoices = invoices), {}, {}, controls = controls) }
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle {
                lang = language
                controls.scroll.requestScrollToItem(0)
            }
            field("invoice_filter_PARTIAL").performScrollTo().tap().assertIsSelected()
            val totals = "invoice_history_posted_totals"
            // Jump to the end of the search item. Animated list prefetch can spin on Robolectric's clock.
            rule.runOnIdle {
                val info = controls.scroll.layoutInfo
                val search = info.visibleItemsInfo.single { it.key == "search" }
                controls.scroll.requestScrollToItem(search.index, (search.size - info.viewportEndOffset + 48).coerceAtLeast(0))
            }
            field(totals).whole()
            for (amount in listOf("158.00", "58.00", "100.00")) {
                val value = WesternFormatters.formatReceiptMoneyBidi(BigDecimal(amount), "ILS", language)
                val layout = rule.onNode(hasText(value) and hasAnyAncestor(hasTestTag(totals)), useUnmergedTree = true).readable()
                assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
                assertEquals(1, layout.lineCount)
                assertTrue(layout.getBoundingBox(value.indexOf(amount)).left < layout.getBoundingBox(value.indexOf("₪")).left)
            }
            capture("partial-totals-200", language)
        }
    }

    @Test @Config(qualifiers = "w390dp-h844dp-port-xhdpi")
    fun sellingUnitsFollowThePrintedPriceInBothLanguages() {
        var lang by mutableStateOf(AppLanguage.EN)
        val products = SampleCatalog.initialProducts
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                ProductsCatalogScreen(TraderUiState(language = lang, products = products), {}, {}, {})
            }
        }
        field("open_stock_transfer_preview_button").performClick()
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            for ((price, words) in listOf(
                "16.50" to listOf("كيس", "500", "غم", "(وزني)"),
                "32.00" to listOf("عبوة", "1 كغم", "كغم", "(وزني)")
            )) {
                val row = rule.onNodeWithText("$price\u00A0₪\u2069 / ", substring = true)
                val result = row.performScrollTo().readable()
                val text = result.layoutInput.text.text
                val start = text.indexOf(price)
                assertTrue(text, result.getBoundingBox(start).left < result.getBoundingBox(text.indexOf("₪")).left)
                if (language.isRtl) {
                    val offsets = words.map { text.indexOf(it, start).also { pos -> assertTrue(text, pos >= 0) } }
                    for ((a, b) in offsets.zipWithNext()) {
                        assertEquals(text, result.getLineForOffset(a), result.getLineForOffset(b))
                        assertTrue(text, result.getBoundingBox(a).left > result.getBoundingBox(b).left)
                    }
                }
            }
            capture("selling-units", language, dialog = true)
        }
    }

    @Test fun latinSellingUnitInArabicKeepsItsQuantityAndPrice() {
        val tub = SampleCatalog.initialProducts.single { it.id == "p_nabulsi_cheese" }
        val lang = AppLanguage.AR
        val state = TraderUiState(language = lang, products = listOf(tub.copy(unitAr = tub.unitEn)))
        rule.setContent { SmallTraderTheme(isRtl = true) { ProductsCatalogScreen(state, {}, {}, {}) } }
        field("catalog_tools").performClick()
        field("open_stock_transfer_preview_button").performClick()
        val row = rule.onNode(hasText(tub.unitEn, substring = true) and hasText("32.00", substring = true), useUnmergedTree = true)
        val layout = row.performScrollTo().assertTextContains("32.00\u00A0₪", substring = true).readable()
        val text = layout.layoutInput.text.text
        val one = text.indexOf("1kg")
        val tubOffset = text.indexOf("Tub")
        assertEquals(text, layout.getLineForOffset(one), layout.getLineForOffset(text.indexOf("(Weighted)")))
        assertTrue(text, layout.getBoundingBox(one).left < layout.getBoundingBox(tubOffset).left)
        capture("latin-unit", lang, dialog = true)
    }

    private fun TextLayoutResult.ordered(first: String, second: String) {
        val text = layoutInput.text.text
        val start = text.indexOf(first)
        val end = text.indexOf(second, start + first.length)
        assertTrue(text, start >= 0 && end > start)
        assertEquals(text, getLineForOffset(start), getLineForOffset(end))
        assertTrue(text, getBoundingBox(start).left < getBoundingBox(end).left)
    }

    @Test @Config(fontScale = 2f)
    fun productIdentityPriceAndMixedUnitEditorAtDoubleText() {
        var lang by mutableStateOf(AppLanguage.EN)
        val sample = SampleCatalog.initialProducts.single { it.id == "p_nabulsi_cheese" }
        val tub = sample.copy(unitAr = sample.unitEn)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                key(lang) {
                    ProductDetailScreen(TraderUiState(language = lang, selectedProductForDetail = tub),
                        {}, { _, _, _ -> error("Price must stay unchanged") }, { _, _, _ -> error("No adjustment") })
                }
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            val list = field("product_detail_list")
            val add = "product_detail_add_to_basket_button"
            field(add).whole().assertHeightIsAtLeast(52.dp)
            textIn(add, lang.tr("إضافة إلى سلة البيع", "Add to Basket")).readable()
            val amount = textIn(add, "32.00").readable()
            assertEquals(1, amount.lineCount)
            amount.ordered("32.00", "₪")
            rule.onNodeWithText(tub.unit(lang), useUnmergedTree = true).readable()
            rule.onNodeWithText(tub.name(lang)).performScrollTo().readable()
            rule.onNodeWithText(tub.barcode).performScrollTo().readable().ordered("625", "1038")
            capture("tub-200", lang)
            list.performScrollToIndex(1)
            field("product_detail_price_value").readable().ordered("32.00", "₪")
            textIn("product_detail_cost_section", "24.00").readable().ordered("24.00", "₪")
            textIn("product_detail_cost_section", "\u2066(25.00%)\u2069").readable().ordered("25.00", "%")
            capture("tub-pricing-200", lang)
            field("edit_product_price_button").tap()
            val label = field("selling_price_current").performScrollTo().assertTextContains(tub.unit(lang), substring = true)
                .assertTextContains(lang.tr("السعر الحالي:", "Current price:"), substring = true)
                .assertTextContains("\u206632.00\u00A0₪\u2069 /\n", substring = true).readable()
            label.ordered("32.00", "₪")
            label.ordered("1kg", "(Weighted)")
            rule.onNodeWithText("\u206624.00\u00A0₪\u2069", substring = true, useUnmergedTree = true)
                .performScrollTo().readable().ordered("24.00", "₪")
            field("price_input_field").assertTextContains("32.00")
            capture("tub-editor-200", lang, dialog = true)
            val input = field("price_input_field").performScrollTo().whole().performClick().assertIsFocused()
            input.performTextReplacement("32.50")
            input.assertTextContains("32.50").whole()
            field("confirm_price_update_button").whole().assertIsEnabled().assertHeightIsAtLeast(48.dp)
            val cancel = rule.onNodeWithText(lang.tr("إلغاء", "Cancel")).whole()
            capture("tub-editor-focus-200", lang, dialog = true)
            cancel.tap()
            field("price_input_field").assertDoesNotExist()
            field("product_detail_price_value").assertTextContains("32.00", substring = true)
        }
    }

    @Test @Config(fontScale = 2f)
    fun sellingUnitsAtDoubleText() {
        var lang by mutableStateOf(AppLanguage.EN)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                ProductsCatalogScreen(TraderUiState(language = lang, products = SampleCatalog.initialProducts), {}, {}, {})
            }
        }
        field("catalog_tools").performScrollTo().tap()
        field("open_stock_transfer_preview_button").performScrollTo().tap()
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            for ((sku, price) in listOf("p_zaatar_jenin" to "16.50", "p_nabulsi_cheese" to "32.00")) {
                val item = SampleCatalog.initialProducts.single { it.id == sku }
                val row = rule.onNodeWithText("$price\u00A0₪\u2069 /\n${item.unit(lang)}", substring = true)
                val layout = row.performScrollTo().assertTextContains(item.name(lang), substring = true).readable()
                assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
                layout.ordered(price, "₪")
                if (!lang.isRtl) layout.ordered(item.unit(lang).substringBefore(' '), "(Weighted)")
                val group = if (sku == "p_zaatar_jenin") "pack" else "tub"
                capture("selling-$group-200", lang, dialog = true)
            }
        }
    }

    @Test fun statementInvoiceAndTimestampKeepTheirOrder() {
        val initial = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val tx = initial.customerTransactions.single { it.invoiceNumber == 1042 }
        val party = initial.customers.single { it.id == tx.customerId }
        var lang by mutableStateOf(AppLanguage.EN)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                CustomerDetailScreen(initial.copy(language = lang, selectedCustomerForDetail = party), null, {}, {})
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            rule.onNode(hasScrollToIndexAction()).performScrollToKey(tx.id)
            val label = tx.type(lang).replace("#INV-1042", "\u2066#INV-1042\u2069")
            rule.onNodeWithText(label, useUnmergedTree = true).readable().ordered("#", "1042")
            rule.onNodeWithText(tx.date, useUnmergedTree = true).readable().ordered(tx.date.take(10), tx.date.takeLast(5))
            capture("statement-row", lang)
        }
    }

    // Keep lazy prefetch on Robolectric's frame clock when scrolling a long ledger.
    @Test @Config(fontScale = 2f, instrumentedPackages = ["androidx.compose.foundation.lazy.layout"])
    fun purchaseSearchAndSupplierIdentityWrapAtDoubleText() {
        val initial = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val unpaid = initial.purchaseBills.single { it.id == "pb_03" }
        val vendor = initial.suppliers.single { it.id == unpaid.supplierId }
        val posted = initial.purchaseBills.single { it.id == "pb_01" }
        val payee = initial.suppliers.single { it.id == posted.supplierId }
        var lang by mutableStateOf(AppLanguage.EN)
        var detail by mutableStateOf(false)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                if (detail) {
                    SupplierDetailScreen(initial.copy(language = lang, selectedSupplierForDetail = payee),
                        onBack = null, onOpenReceivePurchaseDialog = {})
                } else {
                    PurchasesScreen(initial.copy(language = lang), {}, {})
                }
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language; detail = false }
            field("purchases_search_input").performScrollTo().whole()
            val hint = lang.tr("رقم الفاتورة أو المورد أو الصنف", "Bill number, supplier or item")
            val layout = rule.onNodeWithText(hint, useUnmergedTree = true).readable()
            assertEquals(2f, layout.layoutInput.density.fontScale, 0f)
            capture("purchase-search-200", lang)
            val list = field("purchases_screen")
            for ((query, bill) in listOf("303" to unpaid, "Olive Oil" to posted, "أرز" to unpaid, "rice" to unpaid)) {
                list.performScrollToIndex(0)
                field("purchases_search_input").performScrollTo().performTextReplacement(query)
                list.performScrollToKey(bill.id)
                field("purchase_bill_${bill.id}").assertIsDisplayed()
                field("purchase_bill_${if (bill == posted) unpaid.id else posted.id}").assertDoesNotExist()
            }
            val card = "purchase_bill_${unpaid.id}"
            textIn(card, vendor.name(lang)).performScrollTo().readable()
            textIn(card, vendor.company(lang)).performScrollTo().readable()
            capture("purchase-identity-200", lang)
            textIn(card, unpaid.itemsSummary).performScrollTo().readable()

            rule.runOnIdle { detail = true }
            textIn("supplier_ledger", payee.name(lang)).readable()
            textIn("supplier_ledger", payee.company(lang)).readable()
            field("party_phone").assertTextEquals(requireNotNull(payee.phone)).readable().ordered("0599", "445566")
            capture("supplier-identity-200", lang)
            field("supplier_ledger").performScrollToKey(posted.id)
            field("supplier_ledger").revealBelow(hasTestTag("open_bill_${posted.id}"))
            val row = "purchase_bill_${posted.billNumber}"
            textIn(row, "\u206620\u2069").readable()
            for (amount in listOf("87.50", "1,750.00", "550.00", "1,200.00")) {
                textIn(row, amount).readable().ordered(amount, "₪")
            }
            field("party_reference").assertTextEquals("\u2066#sup_01\u2069").readable()
            field("party_phone").readable().ordered("0599", "445566")
            capture("supplier-amounts-200", lang)
            field("open_bill_${posted.id}").whole().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test @Config(fontScale = 2f, instrumentedPackages = ["androidx.compose.foundation.lazy.layout"])
    fun accountActionsKeepWholeWordsAndTouchTargetsAtDoubleText() {
        val initial = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val customer = initial.customers.single { it.id == "cust_01" }
        val supplier = initial.suppliers.single { it.id == "sup_01" }
        var lang by mutableStateOf(AppLanguage.EN)
        var selling by mutableStateOf(true)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                if (selling) {
                    CustomerDetailScreen(initial.copy(language = lang, selectedCustomerForDetail = customer), null,
                        {}, {}, onUpdateCustomerWithDetails = { _, _, _, _, _, _, _, _, _ -> error("Unexpected customer edit") })
                } else {
                    SupplierDetailScreen(initial.copy(language = lang, selectedSupplierForDetail = supplier), null,
                        onOpenReceivePurchaseDialog = {}, onSaveSupplier = { _, _, _, _ -> error("Unexpected supplier edit") })
                }
            }
        }
        for (language in AppLanguage.entries) for (isCustomer in listOf(true, false)) {
            rule.runOnIdle { lang = language; selling = isCustomer }
            val party = if (isCustomer) "customer" else "supplier"
            val ledger = field("${party}_ledger")
            if (isCustomer) {
                textIn("customer_ledger", customer.name(lang)).readable()
                textIn("customer_ledger", customer.address(lang)).readable()
                field("party_phone").assertTextEquals(requireNotNull(customer.phone)).readable().ordered("0599", "123456")
                capture("customer-identity-200", lang)
            }
            val actions = if (isCustomer) listOf(
                "collect_payment_button" to lang.tr("قبض دفعة", "Collect Payment"),
                "customer_new_sale_button" to lang.tr("بيع آجل جديد", "New Credit Sale"),
                "edit_customer_button" to lang.tr("تعديل بيانات الزبون", "Edit customer"),
                "share_customer_statement_button" to lang.tr("معاينة الكشف", "Preview statement")
            ) else listOf(
                "open_pay_supplier_dialog_button" to lang.tr("دفع للمورّد", "Pay supplier"),
                "supplier_new_bill_button" to lang.tr("فاتورة شراء جديدة", "New Bill"),
                "edit_supplier_button" to lang.tr("تعديل بيانات المورد", "Edit Info"),
                "open_purchase_return_preview_button" to lang.tr("معاينة إرجاع بضاعة", "Return Preview")
            )
            for ((tag, label) in actions) {
                ledger.revealBelow(hasTestTag(tag))
                field(tag).whole().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                val text = textIn(tag, label).readable()
                assertEquals(2f, text.layoutInput.density.fontScale, 0f)
                for (word in Regex("\\S+").findAll(text.layoutInput.text.text)) {
                    assertEquals(word.value, text.getLineForOffset(word.range.first), text.getLineForOffset(word.range.last))
                }
            }
            val reference = if (isCustomer) "#cust_01" else "#sup_01"
            if (isCustomer) {
                val count = lang.tr("حركتان", "2 entries")
                ledger.revealBelow(hasText(count))
                assertEquals(1, rule.onNodeWithText(count, useUnmergedTree = true).readable().lineCount)
                textIn("customer_ledger", "1,315.00").readable().ordered("1,315.00", "₪")
            }
            field("party_reference").assertTextEquals("\u2066$reference\u2069").readable()
            field("party_phone").readable().ordered("0599", if (isCustomer) "123456" else "445566")
            capture("$party-actions-200", lang)
        }
    }

    @Test @Config(fontScale = 2f)
    fun customerHistoryCountRequiresAConfirmedStatementAfterRetry() {
        val customer = Customer(id = "customer", nameAr = "أمل", nameEn = "Amal", code = "C-123")
        val amount = BigDecimal("12.75")
        val zero = BigDecimal.ZERO
        val line = CustomerStatementEntry("2026-12-29", "Invoice", "INV-45", null, "", amount, zero, amount)
        val summary = CustomerStatementCurrencySummary("USD", zero, amount, amount, zero, listOf(line),
            CustomerStatementAging(amount, zero, zero, zero, zero, amount))
        val statement = LiveCustomerStatement(customer.id, customer.nameEn, null, null, mapOf("USD" to summary))
        val ready = TraderUiState(
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false,
                permissions = setOf("customers.view", "sales.statement.view")),
            selectedCustomerForDetail = customer, selectedCustomerStatement = statement
        )
        var current by mutableStateOf(ready)
        val retries = mutableListOf<String>()
        rule.setContent {
            SmallTraderTheme(isRtl = current.language.isRtl) {
                CustomerDetailScreen(current, null, {}, {}, onRetryStatement = { id ->
                    retries.add(id)
                    current = current.copy(selectedCustomerStatement = null, isLoadingCustomerStatement = true,
                        customerStatementError = null)
                })
            }
        }
        for (lang in AppLanguage.entries) {
            val live = ready.copy(language = lang)
            val empty = lang.tr("0 حركة", "0 entries")
            val one = lang.tr("حركة واحدة", "1 entry")
            val two = lang.tr("حركتان", "2 entries")
            fun checkHeading(expected: String?) {
                field("customer_ledger").performScrollToKey("transaction_history_heading")
                rule.onNodeWithText(lang.tr("سجل الفواتير والحركات", "Transaction History")).readable()
                for (label in listOf(empty, one, two)) {
                    if (expected == label) {
                        rule.onNodeWithText(label, useUnmergedTree = true).readable()
                    } else {
                        rule.onAllNodesWithText(label, substring = true, useUnmergedTree = true).assertCountEquals(0)
                        rule.onAllNodesWithContentDescription(label, substring = true, useUnmergedTree = true).assertCountEquals(0)
                    }
                }
            }
            rule.runOnIdle { current = live.copy(isLoadingCustomerStatement = true) }
            checkHeading(null)
            capture("statement-loading-200", lang)
            rule.runOnIdle { current = live.copy(customerStatementError = "offline") }
            checkHeading(null)
            rule.onNodeWithText(lang.tr("تعذر تحميل سجل الحركات من الخادم", "Could not load transaction history")).readable()
            capture("statement-failed-200", lang)
            val prior = retries.size
            field("customer_statement_history_retry_button").assertHeightIsAtLeast(48.dp).tap()
            rule.runOnIdle {
                assertEquals(prior + 1, retries.size)
                assertEquals(customer.id, retries.last())
                assertTrue(current.isLoadingCustomerStatement)
            }
            checkHeading(null)
            rule.runOnIdle { current = live }
            field("customer_ledger").performScrollToIndex(0)
            field("customer_detail_balance_value").assertTextEquals("\u206612.75 USD\u2069").readable().ordered("12.75", "D")
            val currencyCard = "customer_currency_statement_USD"
            textIn(currencyCard, lang.tr("إجمالي المدين:", "Total Debits:")).readable().ordered("12.75", "D")
            textIn(currencyCard, lang.tr("إجمالي الدائن:", "Total Credits:")).readable().ordered("0.00", "D")
            capture("statement-totals-200", lang)
            checkHeading(one)
            textIn("customer_ledger", line.number).readable()
            textIn("customer_ledger", "+\u206612.75 USD\u2069").readable().ordered("+", "D")
            capture("statement-recovered-200", lang)
            val payment = line.copy(type = "Payment", number = "PAY-46", debit = zero, credit = amount, balance = zero)
            val paid = CustomerStatementCurrencySummary("USD", zero, zero, amount, amount, listOf(line, payment),
                CustomerStatementAging(zero, zero, zero, zero, zero, zero))
            rule.runOnIdle { current = live.copy(selectedCustomerStatement = statement.copy(currencies = mapOf("USD" to paid))) }
            checkHeading(two)
            val credit = "-\u206612.75 USD\u2069"
            field("customer_ledger").performScrollToNode(hasText(credit))
            textIn("customer_ledger", credit).readable().ordered("-", "D")
            rule.runOnIdle { current = live.copy(selectedCustomerStatement = statement.copy(currencies = emptyMap())) }
            checkHeading(empty)
            rule.onNodeWithText(line.number, substring = true).assertDoesNotExist()
            capture("statement-empty-200", lang)
        }
    }

    @Test @Config(fontScale = 2f)
    fun supplierPaymentsShowOnlyWorkspaceConfirmationsWithBalanceAccess() {
        val seed = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val supplier = seed.suppliers.single { it.id == "sup_01" }
        val reader = seed.currentSession.copy(isDemoSession = false,
            permissions = setOf("vendors.view", "purchasing.cost.view", "vendors.statement.view"))
        val payment = SupplierPayment("PAY-55", supplier.id, "2026-12-30", BigDecimal("18.75"), note = "")
        val initial = seed.copy(selectedSupplierForDetail = supplier, currentSession = reader,
            purchaseBills = emptyList(), supplierPayments = emptyList())
        var current by mutableStateOf(initial)
        rule.setContent {
            SmallTraderTheme(isRtl = current.language.isRtl) { SupplierDetailScreen(current, null, onOpenReceivePurchaseDialog = {}) }
        }
        val ledger = field("supplier_ledger")
        val heading = "supplier_payment_heading"
        val row = "supplier_payment_${payment.id}"
        fun noHistory() {
            // Uncomposed rows must also be absent from the lazy list.
            val index = ledger.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
            assertEquals(-1, index(heading))
            assertEquals(-1, index(payment.id))
            field("supplier_payment_scope").assertDoesNotExist()
            field(row).assertDoesNotExist()
        }
        for (lang in AppLanguage.entries) {
            val live = initial.copy(language = lang)
            val populated = live.copy(supplierPayments = listOf(payment, payment.copy(id = "other", supplierId = "sup_02")))
            for (withPayment in listOf(false, true)) {
                rule.runOnIdle { current = if (withPayment) populated else live }
                ledger.performScrollToIndex(0)
                field("supplier_detail_balance_value").assertTextContains("1,200.00", substring = true)
                ledger.performScrollToKey(heading)
                rule.onNodeWithText(lang.tr("الدفعات المؤكّدة هنا", "Payments confirmed here")).readable()
                val notice = if (withPayment) lang.tr(
                    "تظهر فقط الدفعات المؤكّدة هنا منذ فتح مساحة العمل.",
                    "Only payments confirmed here since this workspace opened are shown."
                ) else lang.tr(
                    "لم تُؤكّد أي دفعة هنا منذ فتح مساحة العمل.",
                    "No payments confirmed here since this workspace opened."
                )
                field("supplier_payment_scope").assertTextEquals(notice).readable()
                for (label in listOf("0 receipts", "1 receipt", "0 سند", "سند واحد")) {
                    rule.onNodeWithText(label, useUnmergedTree = true).assertDoesNotExist()
                    rule.onNodeWithContentDescription(label, useUnmergedTree = true).assertDoesNotExist()
                }
                field("supplier_payment_other").assertDoesNotExist()
                if (withPayment) {
                    textIn(row, payment.id).readable()
                    textIn(row, payment.date).readable()
                    textIn(row, "18.75").readable().ordered("18.75", "₪")
                    capture("supplier-payment-confirmed-200", lang)
                } else {
                    field(row).assertDoesNotExist()
                    capture("supplier-payment-none-200", lang)
                }
            }
            rule.runOnIdle { current = populated.copy(currentSession = reader.copy(permissions = setOf("vendors.view"))) }
            ledger.performScrollToIndex(0)
            noHistory()
            field("supplier_detail_balance_value").assertDoesNotExist()
            rule.onNodeWithText(lang.tr("الدفعات المؤكّدة هنا", "Payments confirmed here")).assertDoesNotExist()
            capture("supplier-restricted-200", lang)
            rule.runOnIdle { current = populated.copy(isScopeInvalidated = true) }
            noHistory()
        }
    }

    @Test fun openSupplierBillsUsePayableColorForBothMetricAndRow() {
        val initial = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val bill = initial.purchaseBills.single { it.id == "pb_03" }
        var lang by mutableStateOf(AppLanguage.EN)
        var night by mutableStateOf(false)
        lateinit var colors: com.example.ui.theme.FinancialColors
        rule.setContent {
            SmallTraderTheme(darkTheme = night, isRtl = lang.isRtl) {
                colors = TraderTheme.financial
                PurchasesScreen(initial.copy(language = lang, purchaseBills = listOf(bill)), {}, {})
            }
        }
        for (language in AppLanguage.entries) for (dark in listOf(false, true)) {
            rule.runOnIdle { lang = language; night = dark }
            val list = field("purchases_screen")
            list.performScrollToIndex(0)
            val hint = lang.tr("رقم الفاتورة أو المورد أو الصنف", "Bill number, supplier or item")
            rule.onNodeWithText(hint, useUnmergedTree = true).performScrollTo().readable()
            val metric = textIn("purchases_metric_open_payables", "318.00").performScrollTo().readable()
            assertNotEquals(colors.debit, colors.warning)
            assertEquals(colors.warning, metric.layoutInput.style.color)
            list.performScrollToKey(bill.id)
            val row = textIn("purchase_bill_${bill.id}", lang.tr("غير مدفوعة", "Unpaid")).performScrollTo().readable()
            assertEquals(colors.warning, row.layoutInput.style.color)
            capture(if (dark) "payable-dark" else "payable-light", lang)
        }
    }

    @Test @Config(fontScale = 2f)
    fun demoExpenseSelectionWrapsAndChangesAtDoubleText() {
        var lang by mutableStateOf(AppLanguage.EN)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                AddExpenseDialog(TraderUiState(language = lang), {}) { _, _, _, _ -> error("Unexpected expense") }
            }
        }
        var selected = ExpenseCategory.TRANSPORT
        for (language in listOf(AppLanguage.EN, AppLanguage.AR)) {
            rule.runOnIdle { lang = language }
            fun choice(cat: ExpenseCategory) = rule.onNodeWithText(cat.label(language)).performScrollTo()
                .whole().assertHeightIsAtLeast(48.dp)
            fun checkSelection(stage: String) {
                choice(selected).assertIsSelected()
                val label = textIn("expense_category_row", selected.label(language)).readable()
                assertEquals(2f, label.layoutInput.density.fontScale, 0f)
                capture("expense-200-$stage", language, dialog = true)
            }
            checkSelection("selected")
            val next = if (language.isRtl) ExpenseCategory.TRANSPORT else ExpenseCategory.MAINTENANCE
            choice(next).tap()
            rule.onNodeWithText(selected.label(language)).assertIsNotSelected()
            selected = next
            checkSelection("changed")
        }
    }

    @Test fun liveExpenseEnglish() = expense(AppLanguage.EN)
    @Test fun liveExpenseArabic() = expense(AppLanguage.AR)

    private fun expense(lang: AppLanguage) {
        val first = ServerExpenseCategory("01JMB000000000000000000011", "نقل", "Transport")
        val second = ServerExpenseCategory("01JMB000000000000000000012", "صيانة مستودع فرع المدينة", "City branch warehouse maintenance")
        val name = "Sam 42 (سامي)"
        var state by mutableStateOf(TraderUiState(language = lang,
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false, name = name,
                permissions = setOf("money.expense.view", "money.expense.manage")),
            expenseCategoryStatus = ReadStatus.FAILED))
        assertTrue(state.currentSession.canRecordExpense())
        val calls = mutableListOf<Triple<String, BigDecimal, String?>>()
        var retries = 0
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                AddExpenseDialog(state, {}, { retries++ }) { title, _, amount, id ->
                    calls += Triple(title, amount, id)
                }
            }
        }
        val confirm = field("confirm_add_expense_button")
        val retry = rule.onNodeWithText(lang.tr("تعذر تحميل التصنيفات. إعادة المحاولة", "Categories unavailable. Retry"))
        rule.onNodeWithText("\u2068$name\u2069", substring = true).readable()
        confirm.assertIsNotEnabled()
        retry.performScrollTo().whole()
        capture("expense-failed", lang, dialog = true)
        retry.tap()
        rule.runOnIdle {
            assertEquals(1, retries)
            state = state.copy(expenseCategoryStatus = ReadStatus.READY, serverExpenseCategories = listOf(first, second))
        }
        retry.assertDoesNotExist()
        confirm.assertIsNotEnabled()
        val description = lang.tr("صيانة", "Repair")
        val amount = BigDecimal("15.25")
        field("expense_title_input").performScrollTo().performTextReplacement(description)
        field("expense_amount_input").performScrollTo().performTextReplacement(amount.toPlainString())
        rule.onNodeWithText(first.name(lang)).performScrollTo().tap().assertIsSelected()
        val selected = rule.onNodeWithText(second.name(lang))
        selected.performScrollTo().tap().assertIsSelected().assertHeightIsAtLeast(48.dp)
        textIn("expense_category_row", second.name(lang)).readable()
        rule.onNodeWithText(first.name(lang)).assertIsNotSelected()
        capture("expense-live", lang, dialog = true)
        rule.runOnIdle { state = state.copy(serverExpenseCategories = listOf(first)) }
        confirm.assertIsNotEnabled()
        rule.runOnIdle { state = state.copy(serverExpenseCategories = listOf(first, second)) }
        confirm.assertIsEnabled().tap()
        val expected = Triple(description, amount, second.id)
        rule.runOnIdle {
            assertEquals(listOf(expected), calls)
            state = state.copy(expenseRecovery = ExpenseRecovery.MissingCategory)
        }
        field("expense_amount_input").assertDoesNotExist()
        capture("expense-missing", lang, dialog = true)
        rule.onNodeWithText(lang.tr("تحقّق مجددًا", "Check again")).tap()
        rule.runOnIdle {
            assertEquals(2, retries)
            assertEquals(1, calls.size)
            state = state.copy(expenseRecovery = ExpenseRecovery.Retry(description, amount, second))
        }
        rule.onNodeWithText(second.name(lang)).readable()
        rule.onNodeWithText("15.25", substring = true).readable()
        capture("expense-resend", lang, dialog = true)
        rule.onNodeWithText(lang.tr("أعد إرسال المصروف", "Resend expense")).tap()
        rule.runOnIdle { assertEquals(listOf(expected, expected), calls) }
    }

    @Test fun liveCashCountEnglish() = count(AppLanguage.EN)
    @Test fun liveCashCountArabic() = count(AppLanguage.AR)

    private fun count(lang: AppLanguage) {
        val shift = LiveShiftSummary(
            shiftDate = "2026-01-02", currency = "USD", currencyMinorUnits = 2, openingFloat = BigDecimal("200.00"),
            cashSales = BigDecimal("1500.00"), cashCollections = BigDecimal("350.00"), cashDisbursements = BigDecimal("100.00"),
            operatingExpenses = BigDecimal("50.00"), expectedCash = BigDecimal("1900.00"), salesCount = 14
        )
        var state by mutableStateOf(TraderUiState(language = lang, liveShiftSummary = shift,
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false,
                permissions = setOf("reports.financial.view", "money.cash.view"))))
        val counts = mutableListOf<String>()
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                Surface {
                    FinancialReportsScreen(state, onOpenShiftCloseDialog = { state = state.copy(isShiftCloseDialogOpen = it) })
                }
                if (state.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(state, {}, { cash, _ -> counts += cash })
                }
            }
        }
        field("financial_reports_screen").performScrollToKey("observation")
        val open = field("open_shift_close_dialog_button")
        open.assertDoesNotExist()
        rule.onNodeWithText(lang.tr("تعذّر تحديد الصندوق. حدّث التقرير قبل العدّ.",
            "Couldn’t identify the drawer. Refresh the report before counting.")).performScrollTo().readable()
        capture("count-no-drawer", lang)
        rule.runOnIdle {
            state = state.copy(liveShiftSummary = shift.copy(approvedCashAccountId = ServerUlid("01JMB000000000000000000011")))
        }
        field("financial_reports_screen").performScrollToKey("observation")
        open.assertIsEnabled().whole()
        capture("count-ready", lang)
        open.tap()
        field("shift_close_dialog_expected_cash").assertTextEquals(
            WesternFormatters.formatReceiptMoneyBidi(shift.expectedCash, shift.currency, lang)
        ).readable()
        val confirm = field("confirm_shift_close_button")
        confirm.tap()
        field("shift_close_dialog_error").performScrollTo().whole()
        capture("count-error", lang, dialog = true)
        rule.runOnIdle { assertTrue(counts.isEmpty()) }
        val value = "1899.75"
        field("shift_close_counted_cash_input").performScrollTo().performTextReplacement(value)
        field("shift_close_dialog_error").assertDoesNotExist()
        capture("count-entry", lang, dialog = true)
        confirm.tap()
        rule.runOnIdle {
            assertEquals(listOf(value), counts)
            state = state.copy(isShiftCloseRecovering = true, shiftCloseCountedCashInput = value, shiftCloseNotesInput = "ref 42")
        }
        field("shift_close_recovering_banner").whole()
        field("shift_close_counted_cash_input").assertDoesNotExist()
        field("shift_close_dialog_expected_cash").assertDoesNotExist()
        field("shift_close_saved_cash").assertTextEquals(
            WesternFormatters.formatReceiptMoneyBidi(BigDecimal(value), shift.currency, lang)
        ).readable()
        field("shift_close_saved_notes").assertTextContains("ref 42").whole()
        capture("count-recovery", lang, dialog = true)
        val saved = StrictJsonObject(mapOf(
            "reviewed_shift" to StrictJsonBoolean(true),
            "currency" to StrictJsonString(shift.currency),
            "currency_minor_units" to StrictJsonNumber(shift.currencyMinorUnits.toString(), isInt = true),
            "shift_date" to StrictJsonString("2026-01-01"),
            "cash_account_id" to StrictJsonString("01JMB000000000000000000011"),
            "counted_cash" to StrictJsonString(value),
            "notes" to StrictJsonString("ref 42")
        ))
        rule.runOnIdle { state = state.copy(activeShiftCloseDraft = saved, isShiftCloseDialogOpen = false) }
        val same = lang.tr("الصندوق الحالي نفسه", "Same as the current drawer")
        val other = lang.tr("صندوق مختلف عن الحالي", "Different from the current drawer")
        val date = lang.tr("تاريخ العدّ المحفوظ", "Saved count date") + " \u20662026-01-01\u2069"
        field("financial_reports_screen").performScrollToKey("observation")
        field("shift_close_status_text").assertTextContains("$date\n$same", substring = true).performScrollTo().readable()
        capture("count-date", lang)
        rule.runOnIdle {
            state = state.copy(liveShiftSummary = shift.copy(approvedCashAccountId = ServerUlid("01JMB000000000000000000012")))
        }
        field("shift_close_status_text").assertTextContains("$date\n$other", substring = true)
        open.performScrollTo().tap()
        field("shift_close_saved_context").assertTextEquals("$date\n$other").performScrollTo().readable()
        field("shift_close_dialog_expected_cash").assertDoesNotExist()
        capture("count-drawer", lang, dialog = true)
        rule.runOnIdle {
            state = state.copy(reportAccessDenied = true)
            assertEquals(listOf(value), counts)
        }
        confirm.assertDoesNotExist()
        field("shift_close_saved_cash").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w640dp-h320dp-land-mdpi", fontScale = 2f)
    fun bothCompactArabicActionsCanBeSeenAndTappedAtDoubleText() {
        val clicks = mutableListOf<String>()
        rule.setContent {
            SmallTraderTheme(isRtl = true) {
                TraderDialog(
                    onDismissRequest = {},
                    title = { Text("مراجعة التغييرات") },
                    text = { Text("تحقق من التفاصيل") },
                    dismissButton = {
                        TextButton({ clicks.add("cancel") }, Modifier.fillMaxWidth().testTag("cancel")) { Text("تجاهل التغييرات") }
                    },
                    confirmButton = {
                        TextButton({ clicks.add("confirm") }, Modifier.fillMaxWidth().testTag("confirm")) { Text("حفظ التغييرات") }
                    }
                )
            }
        }
        for ((action, label) in listOf("cancel" to "تجاهل التغييرات", "confirm" to "حفظ التغييرات")) {
            val button = field(action).performScrollTo().whole().assertHeightIsAtLeast(48.dp)
            assertEquals(2f, textIn(action, label).readable().layoutInput.density.fontScale, 0f)
            capture("compact-200-$action", AppLanguage.AR, dialog = true)
            button.tap()
        }
        rule.runOnIdle { assertEquals(listOf("cancel", "confirm"), clicks) }
    }
}

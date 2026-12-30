package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.model.*
import com.example.ui.components.TraderDialog
import com.example.ui.screens.*
import com.example.ui.theme.SmallTraderTheme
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
        field("review_invoice_button").tap()
        val item = vm.uiState.value.basket.single()
        val amount = BigDecimal("76.00")
        assertEquals(0, BigDecimal("38.00").compareTo(item.unitPriceExact))
        assertEquals(0, BigDecimal("2").compareTo(item.quantity))
        assertEquals(0, amount.compareTo(item.lineTotalExact))
        val quantity = quantityWithUnitLabel(item.quantity, bottle.unit(lang))
        rule.onNodeWithText("38.00", substring = true, useUnmergedTree = true)
            .assertTextContains(quantity, substring = true).readable()
        capture("sale-review", lang)
        field("proceed_to_cash_payment_button").tap()
        field("cash_exact_button").tap()
        field("payment_total_due_text").assertTextContains("76.00", substring = true)
        capture("sale-tender", lang)
        field("complete_sale_button").assertIsEnabled().tap()
        field("receipt_completion_banner").assertExists()
        val sale = requireNotNull(vm.uiState.value.activeReceipt)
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
        // Demo receipts precede the seeded examples, even before the examples' clock time.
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
        rule.onNodeWithContentDescription(lang.tr("مسح البحث", "Clear search")).tap()
        field("invoice_search_input").assertTextContains("")
        field("invoice_filter_PAID").assertIsSelected()
        assertEquals(before.size + 1, repo.getInvoices().size)
        val left = repo.getProducts().single { it.id == bottle.id }.stockCountExact
        assertEquals(0, bottle.stockCountExact.subtract(item.quantity).compareTo(left))
        capture("paid-cleared", lang)
    }

    @Test fun peopleAndCatalogEnglish() = directories(AppLanguage.EN)
    @Test fun peopleAndCatalogArabic() = directories(AppLanguage.AR)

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
        if (layout.getLineForOffset(one) == layout.getLineForOffset(tubOffset)) {
            assertTrue(text, layout.getBoundingBox(one).left < layout.getBoundingBox(tubOffset).left)
        } else assertTrue(text, layout.getLineForOffset(one) < layout.getLineForOffset(tubOffset))
        capture("latin-unit", lang, dialog = true)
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

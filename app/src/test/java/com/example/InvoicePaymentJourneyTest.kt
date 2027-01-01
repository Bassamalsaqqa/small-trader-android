package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.TraderRepository
import com.example.model.*
import com.example.viewmodel.TraderViewModel
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h1000dp-port-mdpi")
class InvoicePaymentJourneyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    // Only the repository is synthetic. Use the app's real view model, dialog and navigation.
    private class Fixture(val language: AppLanguage, paged: Boolean = false) : TraderRepository by OfflineDemoTraderRepository() {
        val customer = Customer("cust-1", "سميرة", "Samira",
            balanceExact = BigDecimal(if (paged) "12480.00" else "480.00"),
            totalPurchasesExact = BigDecimal(if (paged) "34560.00" else "1280.00"), isDetailLoaded = true)
        private val original = BigDecimal("1280.00")
        private val paid = BigDecimal("800.00")
        private val item = BasketItem(SampleCatalog.initialProducts.first(), BigDecimal.ONE, original,
            taxRateId = null, taxRateExact = BigDecimal.ZERO, isTaxInclusive = false, lineId = "line-1")
        private fun record(n: Int) = InvoiceRecord(
            n.toString(), n, if (n == 1048) "2026-01-03 10:15" else "2026-01-02 10:15",
            listOf(item.copy(lineId = "line-$n")), original, BigDecimal("0.00"), original,
            paid, BigDecimal("0.00"), customer.id, customer.name(language), "خالد", "Khalid",
            isPaidInFull = false, remainingDebitExact = original - paid, currency = "ILS", currencyMinorUnits = 2
        )
        private val page1 = listOf(
            record(1028).copy(customerId = "other", customerNote = "Maya"),
            record(1029).copy(cashReceivedExact = original, isPaidInFull = true, remainingDebitExact = BigDecimal("0.00"))
        ) + (1030..1041).map(::record)
        private val page2 = (1042..1055).map(::record)
        override val invoicesFlow = MutableStateFlow(if (paged) page1 else listOf(record(1048)))
        override val invoicesHasMoreFlow = MutableStateFlow(paged)
        override val customersFlow = MutableStateFlow(listOf(customer))
        override val customerTransactionsFlow = MutableStateFlow(emptyList<CustomerTransaction>())
        val received = CopyOnWriteArrayList<Submission>()
        var pagesRequested = 0
        var targetsRequested = 0

        override fun getInvoices() = invoicesFlow.value
        override fun getCustomers() = customersFlow.value
        override fun getCustomerTransactions() = customerTransactionsFlow.value
        override suspend fun getCustomerDetail(customerId: String) = Result.success(getCustomers().single { it.id == customerId })
        override suspend fun loadMoreInvoices(): Result<List<InvoiceRecord>> {
            check(invoicesHasMoreFlow.value)
            pagesRequested++
            invoicesFlow.value = page1 + page2
            invoicesHasMoreFlow.value = false
            return Result.success(page2)
        }
        override suspend fun getCustomerSettlementTargets(
            customerId: String, currency: String?, limit: Int, cursor: String?
        ): Result<SettlementTargetsResponse> {
            check(customerId == customer.id && cursor == null)
            targetsRequested++
            val record = getInvoices().single()
            return Result.success(SettlementTargetsResponse(
                customer.id, customer.name(language), "ILS", 2, 1, listOf(
                    SettlementTarget("invoice", record.id, "INV-1048", "2026-01-03",
                        originalAmountExact = record.netTotalExact, allocatedAmountExact = record.settledPaidExact,
                        remainingAmountExact = record.remainingDebitExact)
                ), false, null
            ))
        }

        data class Submission(val customerId: String, val amount: BigDecimal, val note: String,
            val key: String, val links: List<PaymentAllocationInput>)

        override suspend fun recordCustomerPayment(
            customerId: String, amount: BigDecimal, note: String, paymentId: String, cashAccountId: String?,
            paymentDate: String?, allocations: List<PaymentAllocationInput>
        ): Result<CustomerTransaction> {
            received.add(Submission(customerId, amount, note, paymentId, allocations.toList()))
            val source = getInvoices().single()
            val entry = allocations.single()
            check(customer.id == customerId && paymentId.isNotBlank() && cashAccountId == null && paymentDate == null)
            check(entry.targetType == "invoice" && entry.targetId == source.id)
            check(amount == entry.amountExact && amount.signum() > 0 && amount <= source.remainingDebitExact)
            val due = source.remainingDebitExact.subtract(amount)
            val tx = CustomerTransaction(paymentId, customerId, "2026-01-04", "سند قبض", "Receipt",
                debitExact = BigDecimal("0.00"), creditExact = amount, runningBalanceExact = due,
                note = note, allocatedAmountExact = amount, unallocatedAmountExact = BigDecimal("0.00"),
                allocations = listOf(PaymentAllocationResult(entry.targetType, entry.targetId, amount, amount)))
            customerTransactionsFlow.value = listOf(tx) + getCustomerTransactions()
            customersFlow.value = listOf(customer.copy(balanceExact = due))
            invoicesFlow.value = listOf(source.copy(remainingDebitExact = due))
            return Result.success(tx)
        }
    }

    private fun node(tag: String) = rule.onNodeWithTag(tag)
    private fun SemanticsNodeInteraction.whole() = apply {
        assertIsDisplayed()
        assertEquals(getUnclippedBoundsInRoot(), getBoundsInRoot())
    }
    private fun SemanticsNodeInteraction.tap() = apply {
        whole().assertIsEnabled().assertHasClickAction().performTouchInput { click() }
    }
    private fun editor(tag: String) = node(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun capture(name: String, dialog: Boolean = false) {
        val root = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return
        val bitmap = rule.runOnIdle {
            val window = if (dialog) requireNotNull(ShadowDialog.getLatestDialog().window) else rule.activity.window
            val view = window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            File(root).mkdirs()
            File(root, "$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun historyEnglish() = history(AppLanguage.EN)
    @Test fun historyArabic() = history(AppLanguage.AR)
    private fun history(lang: AppLanguage) {
        val repo = Fixture(lang, paged = true)
        val vm = TraderViewModel(repo, lang)
        lateinit var input: InputModeManager
        rule.setContent {
            input = LocalInputModeManager.current
            SmallTraderApp(vm)
        }
        node("nav_invoices_tab").tap()
        val list = node("invoices_history_screen")
        val customer = repo.customer.name(lang)
        val query = node("invoice_search_input")
        val partial = node("invoice_filter_PARTIAL")
        val row = node("recent_invoice_1048")
        query.performTextReplacement(customer)
        partial.performScrollTo().tap().assertIsSelected()
        // 12 matching invoices. One other customer and one fully paid row must be excluded.
        node("invoice_history_posted_total").assertTextContains("15,360.00", substring = true)
        assertFalse(repo.getInvoices().any { it.id == "1048" })
        list.performScrollToKey("next")
        node("invoice_history_load_more_button").tap()
        rule.waitForIdle()
        assertEquals(1, repo.pagesRequested)
        assertFalse(vm.uiState.value.liveInvoicesHasMore)
        assertEquals(28, vm.uiState.value.invoices.size)
        list.performScrollToKey("invoice-1046")
        row.whole().assertHeightIsAtLeast(48.dp)
        val bounds = row.getBoundsInRoot()
        capture("j14-$lang-first")
        fun visit(method: String) {
            node("receipt_historical_banner").assertExists()
            node("receipt_number").assertTextContains("1048", substring = true)
            val active = requireNotNull(vm.uiState.value.activeReceipt)
            assertEquals("1048", active.id)
            assertEquals(InvoicePaymentStatus.PARTIAL, active.paymentStatus)
            assertEquals(BigDecimal("480.00"), active.remainingDebitExact)
            capture("j14-$lang-receipt-$method")
            rule.runOnIdle {
                // A touch tap returns Android to touch mode. Use keyboard mode before Back
                // so the restored button can accept focus. Do not request focus on the row.
                input.requestInputMode(InputMode.Keyboard)
                rule.activity.onBackPressedDispatcher.onBackPressed()
            }
            row.whole().assertIsFocused()
            val restored = row.getBoundsInRoot()
            println("J14 $lang $method initial=$bounds returned=$restored pages=" + repo.pagesRequested)
            capture("j14-$lang-return-$method")
            assertEquals(bounds, restored)
            assertEquals(1, repo.pagesRequested)
        }
        row.tap()
        visit("tap")
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        row.assertIsFocused().performKeyInput { keyDown(Key.Enter); keyUp(Key.Enter) }
        visit("keyboard")
        list.performScrollToIndex(0)
        assertEquals(customer, editor("invoice_search_input"))
        partial.assertIsSelected()
        node("invoice_history_posted_total").assertTextContains("33,280.00", substring = true)
        query.performTextReplacement("2026-01-03")
        partial.assertIsSelected()
        node("invoice_history_posted_total").assertTextContains("1,280.00", substring = true)
        row.performScrollTo().tap()
        node("receipt_historical_banner").assertExists()
        rule.runOnIdle {
            input.requestInputMode(InputMode.Keyboard)
            rule.activity.onBackPressedDispatcher.onBackPressed()
        }
        row.whole().assertIsFocused()
        assertEquals("2026-01-03", editor("invoice_search_input"))
        partial.assertIsSelected()
        assertEquals(1, repo.pagesRequested)
        capture("j14-$lang-date")
    }

    @Test fun cancelEnglish() = collect(AppLanguage.EN, "cancel")
    @Test fun cancelArabic() = collect(AppLanguage.AR, "cancel")
    @Test fun directEnglish() = collect(AppLanguage.EN, "direct")
    @Test fun directArabic() = collect(AppLanguage.AR, "direct")
    @Test fun correctionEnglish() = collect(AppLanguage.EN, "correction")
    @Test fun correctionArabic() = collect(AppLanguage.AR, "correction")

    private fun collect(lang: AppLanguage, method: String) {
        val repo = Fixture(lang)
        val vm = TraderViewModel(repo, lang)
        vm.selectCustomerForDetail(repo.customer)
        rule.setContent { SmallTraderApp(vm) }
        val name = if (method == "correction") "j16-$lang" else "j15-$method-$lang"
        val due = BigDecimal("480.00")
        val target = node("target_checkbox_invoice_1048")
        val allocation = node("target_allocation_input_invoice_1048")
        val submit = node("confirm_customer_payment_button")
        val remaining = node("target_remainder_invoice_1048")
        val balance = node("payment_projected_balance_banner")
        val note = node("payment_note_input")
        val action = node("collect_payment_button")
        val detail = node("customer_detail_balance_value")
        fun untouched() {
            assertTrue(repo.received.isEmpty())
            assertTrue(repo.getCustomerTransactions().isEmpty())
            assertEquals(due, repo.getCustomers().single().balanceExact)
            assertEquals(due, repo.getInvoices().single().remainingDebitExact)
            assertEquals(due, vm.uiState.value.selectedCustomerForDetail?.balanceExact)
        }
        fun launch() {
            action.performScrollTo().tap()
            target.performScrollTo().whole()
            val entry = vm.uiState.value.customerSettlementTargets.single()
            assertEquals("1048", entry.targetId)
            assertEquals(BigDecimal("1280.00"), entry.originalAmountExact)
            assertEquals(BigDecimal("800.00"), entry.allocatedAmountExact)
            assertEquals(due, entry.remainingAmountExact)
            untouched()
        }
        fun apply(value: String, result: String) {
            allocation.performScrollTo().performTextReplacement(value)
            submit.assertIsEnabled()
            remaining.performScrollTo().whole().assertTextContains(result, substring = true)
            balance.performScrollTo().whole().assertTextContains(result, substring = true)
            untouched()
        }
        detail.assertTextContains("480.00", substring = true)
        launch()
        target.assertIsOff().tap()
        val amount = if (method == "correction") BigDecimal("100.50") else BigDecimal("100.00")
        val expected = due - amount
        when (method) {
            "cancel" -> {
                note.performScrollTo().performTextReplacement("discard")
                apply("100.00", "380.00")
                capture("$name-preview", true)
                rule.onNodeWithText(lang.tr("إلغاء", "Cancel")).tap()
                submit.assertDoesNotExist()
                detail.assertTextContains("480.00", substring = true)
                untouched()
                capture("$name-cancelled")
                launch()
                assertEquals(2, repo.targetsRequested)
                val cash = editor("payment_amount_input")
                val restoredNote = editor("payment_note_input")
                val toggle = target.fetchSemanticsNode().config[SemanticsProperties.ToggleableState]
                println("$name reopened cash=$cash note=$restoredNote selection=$toggle calls=" + repo.received.size)
                capture("$name-reopened", true)
                target.assertIsOff()
                allocation.assertDoesNotExist()
                remaining.assertDoesNotExist()
                assertEquals("", restoredNote)
                assertEquals("480.00", cash)
                // DocumentPreviewText keeps the logical string, and paints a non-breaking token.
                val title = lang.tr("رصيد الحساب بعد الدفعة", "Account after payment")
                balance.whole().assertTextEquals("$title \u20660.00 ₪\u2069")
                val layout = balance.readable()
                val drawn = layout.layoutInput.text.text
                assertEquals("$title \u20660.00\u00A0₪\u2069", drawn)
                assertEquals(layout.getLineForOffset(drawn.indexOf("0.00")), layout.getLineForOffset(drawn.indexOf('₪')))
                assertTrue(layout.getBoundingBox(drawn.indexOf("0.00")).left < layout.getBoundingBox(drawn.indexOf('₪')).left)
                target.tap()
                apply("100.00", "380.00")
            }
            "direct" -> apply("100.00", "380.00")
            "correction" -> {
                allocation.performScrollTo().performTextReplacement("500.00")
                submit.assertIsNotEnabled()
                remaining.assertDoesNotExist()
                balance.assertDoesNotExist()
                val error = rule.onNodeWithTag("target_error_invoice_1048", useUnmergedTree = true)
                error.performScrollTo().whole().assertTextContains("480.00", substring = true)
                untouched()
                capture("$name-invalid", true)
                apply("١٠٠٫٥٠", "379.50")
                error.assertDoesNotExist()
            }
        }
        assertEquals(amount.toPlainString(), editor("payment_amount_input"))
        capture("$name-ready", true)
        val key = vm.uiState.value.draftCustomerPaymentOperationId
        assertTrue(key.isNotBlank())
        val countBefore = repo.getCustomerTransactions().size
        assertEquals(0, countBefore)
        submit.assertHeightIsAtLeast(48.dp).tap()
        fun trace(step: String) {
            val current = vm.uiState.value
            println("$name $step received=" + repo.received.size + " stored=" + repo.getCustomerTransactions().size +
                " shown=" + current.customerTransactions.size + " open=" + current.isPaymentCollectionDialogOpen +
                " submitting=" + current.isCustomerPaymentSubmitting + " error=" + current.customerPaymentError)
        }
        trace("after click")
        try {
            rule.waitUntil(15000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                val current = vm.uiState.value
                !current.isPaymentCollectionDialogOpen && current.customerTransactions.size == 1
            }
        } finally { trace("after main dispatch") }
        submit.assertDoesNotExist()
        val call = repo.received.single()
        assertEquals(Fixture.Submission(repo.customer.id, amount, "", key,
            listOf(PaymentAllocationInput("invoice", "1048", amount))), call)
        val tx = vm.uiState.value.customerTransactions.single()
        assertEquals(countBefore + 1, repo.getCustomerTransactions().size)
        assertEquals(tx, repo.getCustomerTransactions().single())
        assertEquals(amount, tx.allocatedAmountExact)
        assertEquals(BigDecimal("0.00"), tx.unallocatedAmountExact)
        assertEquals(expected, tx.runningBalanceExact)
        assertEquals(expected, vm.uiState.value.selectedCustomerForDetail?.balanceExact)
        assertEquals(expected, vm.uiState.value.invoices.single().remainingDebitExact)
        detail.assertTextContains(expected.toPlainString(), substring = true)
        capture("$name-recorded")
        action.performScrollTo().tap()
        target.assertIsOff()
        val refreshed = vm.uiState.value.customerSettlementTargets.single()
        assertEquals(expected, refreshed.remainingAmountExact)
        assertEquals(BigDecimal("800.00") + amount, refreshed.allocatedAmountExact)
        assertEquals(1, repo.received.size)
        assertEquals(countBefore + 1, repo.getCustomerTransactions().size)
        assertEquals(tx, repo.getCustomerTransactions().single())
        println("$name initial=480.00 payment=$amount remaining=$expected submissions=1")
    }

    @Test fun keyboardEnglish() = collectKeys(AppLanguage.EN, "cancel")
    @Test fun keyboardArabic() = collectKeys(AppLanguage.AR, "cancel")
    @Test fun escapeEnglish() = collectKeys(AppLanguage.EN, "escape")
    @Test fun escapeArabic() = collectKeys(AppLanguage.AR, "escape")
    @Test fun backEnglish() = collectKeys(AppLanguage.EN, "back")
    @Test fun backArabic() = collectKeys(AppLanguage.AR, "back")

    // The dialog has its own Android view and input mode, separate from the host.
    private fun dialogKeyboard() {
        rule.runOnIdle {
            val window = requireNotNull(ShadowDialog.getLatestDialog().window)
            val root = window.decorView
            val view = root.findFocus() ?: root
            println("Dialog before keyboard type=" + view.javaClass.simpleName + " touch=" + view.isInTouchMode)
            view.requestFocusFromTouch()
        }
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.focus() =
        performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus).assertIsFocused()

    private fun SemanticsNodeInteraction.key(key: Key) =
        assertIsFocused().performKeyInput { keyDown(key); keyUp(key) }

    private fun collectKeys(lang: AppLanguage, method: String) {
        val repo = Fixture(lang)
        val vm = TraderViewModel(repo, lang)
        vm.selectCustomerForDetail(repo.customer)
        lateinit var input: InputModeManager
        rule.setContent {
            input = LocalInputModeManager.current
            SmallTraderApp(vm)
        }
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val trigger = node("collect_payment_button").performScrollTo().whole().focus()
        val bounds = trigger.getBoundsInRoot()
        trigger.key(Key.Enter)
        val cash = node("payment_amount_input")
        val submit = node("confirm_customer_payment_button")
        val cancel = rule.onNodeWithText(lang.tr("إلغاء", "Cancel"))
        dialogKeyboard()
        cash.focus().performTextReplacement("")
        submit.assertIsNotEnabled()
        println("J38 $lang $method blankError=" + cash.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))
        cash.performTextReplacement("0")
        submit.assertIsNotEnabled()
        val correction = rule.onNodeWithTag("payment_amount_precision_error", useUnmergedTree = true)
        correction.assertIsDisplayed()
        val announced = cash.fetchSemanticsNode().config[SemanticsProperties.Error]
        assertTrue(announced.isNotBlank())
        correction.assertTextEquals(announced)
        cash.performTextReplacement("100.00")
        correction.assertDoesNotExist()
        submit.assertIsEnabled()
        val operation = vm.uiState.value.draftCustomerPaymentOperationId
        when (method) {
            "cancel" -> {
                val note = node("payment_note_input").focus()
                note.performTextReplacement("first")
                note.key(Key.Enter)
                assertEquals("first\n", editor("payment_note_input"))
                note.key(Key.Tab)
                cancel.whole().assertIsFocused()
                assertEquals("first\n", editor("payment_note_input"))
                cancel.performKeyInput { keyDown(Key.ShiftLeft); keyDown(Key.Tab); keyUp(Key.Tab); keyUp(Key.ShiftLeft) }
                note.assertIsFocused().key(Key.Tab)
                assertEquals("first\n", editor("payment_note_input"))
                cancel.whole().key(Key.Enter)
            }
            "escape" -> cash.focus().key(Key.Escape)
            "back" -> rule.runOnIdle {
                (ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog)
                    .onBackPressedDispatcher.onBackPressed()
            }
        }
        rule.waitForIdle()
        capture("j42-$method-$lang", vm.uiState.value.isPaymentCollectionDialogOpen)
        assertTrue(repo.received.isEmpty())
        submit.assertDoesNotExist()
        trigger.whole().assertIsFocused()
        assertEquals(bounds, trigger.getBoundsInRoot())
        assertEquals(TraderScreen.CUSTOMER_DETAIL, vm.uiState.value.currentScreen)
        trigger.key(Key.Enter)
        assertEquals(operation, vm.uiState.value.draftCustomerPaymentOperationId)
        assertEquals(if (method == "cancel") "480.00" else "100.00", editor("payment_amount_input"))
        assertEquals("", editor("payment_note_input"))
        assertTrue(repo.received.isEmpty())
    }

    @Test fun supplierEnglish() = supplierCancel(AppLanguage.EN)
    @Test fun supplierArabic() = supplierCancel(AppLanguage.AR)
    private fun supplierCancel(lang: AppLanguage) {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val payments = repo.getSupplierPayments()
        val vm = TraderViewModel(repo, lang)
        vm.selectSupplierForDetail(supplier)
        rule.setContent { SmallTraderApp(vm) }
        val trigger = node("open_pay_supplier_dialog_button")
        val submit = node("confirm_supplier_payment_button")
        trigger.performScrollTo().tap()
        val operation = vm.uiState.value.draftSupplierPaymentOperationId
        val cash = editor("supplier_pay_amount_input")
        node("supplier_pay_amount_input").performTextReplacement("21.50")
        node("supplier_pay_note_input").performScrollTo().performTextReplacement("discard")
        submit.assertIsEnabled()
        capture("j15-supplier-$lang-edit", true)
        rule.onNodeWithText(lang.tr("إلغاء", "Cancel")).tap()
        submit.assertDoesNotExist()
        trigger.performScrollTo().tap()
        submit.assertExists()
        capture("j15-supplier-$lang-reopen", true)
        val restored = editor("supplier_pay_amount_input")
        val note = editor("supplier_pay_note_input")
        println("J15 supplier $lang initial=$cash reopened=$restored note=$note")
        assertEquals(payments, repo.getSupplierPayments())
        assertEquals(supplier, repo.getSuppliers().first())
        assertEquals(operation, vm.uiState.value.draftSupplierPaymentOperationId)
        assertEquals(cash, restored)
        assertEquals("", note)
        dialogKeyboard()
        val noteInput = node("supplier_pay_note_input").focus()
        noteInput.performTextReplacement("check")
        noteInput.key(Key.Tab)
        assertEquals("check", editor("supplier_pay_note_input"))
        rule.onNodeWithText(lang.tr("إلغاء", "Cancel")).whole().key(Key.Enter)
        submit.assertDoesNotExist()
        assertEquals(payments, repo.getSupplierPayments())
        assertEquals(supplier, repo.getSuppliers().first())
    }

    @Test fun pickerEnglish() = picker(AppLanguage.EN)
    @Test fun pickerArabic() = picker(AppLanguage.AR)
    private fun picker(lang: AppLanguage) {
        val vm = TraderViewModel(OfflineDemoTraderRepository(), lang)
        val oil = vm.uiState.value.products.first()
        vm.addProductToBasket(oil, 1)
        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
        val basket = vm.uiState.value.basket
        val original = vm.uiState.value.selectedCustomerId
        lateinit var input: InputModeManager
        rule.setContent {
            input = LocalInputModeManager.current
            SmallTraderApp(vm)
        }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("select_customer_button"))
        rule.runOnIdle { input.requestInputMode(InputMode.Keyboard) }
        val trigger = node("select_customer_button").whole().focus()
        val bounds = trigger.getBoundsInRoot()
        trigger.key(Key.Enter)
        val search = node("customer_picker_search_input")
        val close = rule.onNodeWithContentDescription(lang.tr("إغلاق","Close"))
        dialogKeyboard()
        close.focus().key(Key.Tab)
        search.assertIsFocused().performTextReplacement("0000000000001")
        capture("j42-picker-$lang", true)
        close.focus().key(Key.Enter)
        node("customer_picker_sheet").assertDoesNotExist()
        trigger.whole().assertIsFocused()
        assertEquals(bounds, trigger.getBoundsInRoot())
        assertEquals(original, vm.uiState.value.selectedCustomerId)
        assertEquals(basket, vm.uiState.value.basket)
        assertEquals(TraderScreen.INVOICE_REVIEW, vm.uiState.value.currentScreen)
    }
}

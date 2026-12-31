package com.example.ui.screens

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.PurchaseHistoryStatus
import com.example.data.OfflineDemoTraderRepository
import com.example.data.ProductionTraderRepository.ReceiptDraft
import com.example.data.ProductionTraderRepository.ReceiptHistory
import com.example.model.*
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ReceiptSession
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class BillDetailUiTest {
    @get:Rule val ui = createComposeRule()
    private val repo = OfflineDemoTraderRepository()
    private val product = repo.getProducts().first { it.isStockTracked }
    private val line = PurchaseLineItem(id = "done", productId = product.id, quantityExact = BigDecimal.ONE,
        receivedQuantityExact = BigDecimal.ONE, receiptComplete = true)
    private val summary = PurchaseBill(id = "bill", supplierId = "s", billNumber = "1",
        totalExact = BigDecimal.TEN, summaryOnly = true)
    private val state = TraderUiState(language = AppLanguage.EN, products = listOf(product),
        purchaseBills = listOf(summary), currentSession = repo.getCurrentSession().copy(isDemoSession = false,
            permissions = setOf("vendors.view", "purchasing.cost.view", "purchasing.purchase.view", "inventory.stock.transfer")))

    @Test fun postedSupplierCostsAndAuthoritativeTotalsSurviveReopeningUntilAccessEnds() {
        val supplier = repo.getSuppliers().first()
        val posted = summary.copy(
            supplierId = supplier.id, currency = "JOD", currencyMinorUnits = 3, summaryOnly = false,
            totalExact = BigDecimal("123.457"), paidExact = BigDecimal("23.001"),
            returnedExact = BigDecimal("0.002"), serverOutstandingExact = BigDecimal("100.454"),
            lines = listOf(line.copy(
                productNameEn = "Rice", productNameAr = "أرز", documentUnitName = "kg",
                quantity = 100, quantityExact = BigDecimal("100.000000"), receivedQuantityExact = BigDecimal("100"),
                unitCostExact = BigDecimal("1.234567")
            ))
        )
        val current = mutableStateOf(state.copy(suppliers = listOf(supplier), selectedSupplierForDetail = supplier,
            purchaseBills = listOf(posted)))
        var reads = 0
        val reader: suspend (PurchaseBill) -> PurchaseBill = { reads++; posted }
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = current.value.language.isRtl) {
                CompositionLocalProvider(LocalBillReader provides reader) {
                    SupplierDetailScreen(current.value, onBack = {}, onOpenReceivePurchaseDialog = {})
                }
            }
        }
        val cost = "\u20661.23 JOD\u2069 (exactly \u20661.234567 JOD\u2069)"
        ui.onNode(hasScrollAction()).performScrollToNode(hasTestTag("open_bill_bill"))
        ui.onNodeWithText("Quantity \u2066100\u2069 kg").assertExists()
        ui.onNodeWithText(cost).performScrollTo().assertIsDisplayed()
        val inDetail = hasAnyAncestor(hasTestTag("purchase_bill_detail_bill"))
        repeat(2) { index ->
            ui.onNodeWithTag("open_bill_bill").performScrollTo().performClick()
            ui.onNode(inDetail and hasText(cost)).performScrollTo().assertIsDisplayed()
            ui.onNode(inDetail and hasText("\u2066123.46 JOD\u2069 (exactly \u2066123.457 JOD\u2069)")).assertExists()
            for (raw in listOf("23.001", "0.002", "100.454")) {
                ui.onNode(inDetail and hasText("exactly \u2066$raw JOD\u2069", substring = true)).assertExists()
            }
            if (index == 0) ui.onNodeWithTag("back_from_bill_detail_button").performClick()
        }
        ui.runOnIdle {
            assertEquals(2, reads)
            current.value = current.value.copy(language = AppLanguage.AR)
        }
        ui.onNode(inDetail and hasText("\u20661.23 JOD\u2069 (بالضبط \u20661.234567 JOD\u2069)")).assertExists()
        ui.runOnIdle {
            val session = current.value.currentSession
            current.value = current.value.copy(currentSession = session.copy(permissions = session.permissions.orEmpty() - "purchasing.cost.view"))
        }
        ui.onNodeWithTag("purchase_bill_detail_bill").assertDoesNotExist()
        ui.onAllNodesWithText("1.234567", substring = true).assertCountEquals(0)
    }

    @Test fun supplierManagerCanSeeSavesWithoutPaymentAccessInBothLanguages() {
        val vm = TraderViewModel(repo)
        assertTrue(vm.saveSupplier(null, "Sana", "Grocery", "0598445566"))
        val role = state.currentSession.copy(permissions = setOf("vendors.view", "vendors.manage"))
        val current = mutableStateOf(vm.uiState.value.copy(language = AppLanguage.AR, currentSession = role))
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = current.value.language == AppLanguage.AR) {
                SuppliersScreen(current.value, {}, {})
            }
        }
        ui.onNodeWithText("تمت إضافة المورد", substring = true).assertExists()
        ui.runOnIdle { current.value = current.value.copy(language = AppLanguage.EN) }
        ui.onNodeWithText("Added supplier Sana", substring = true).assertExists()
        ui.runOnIdle { current.value = current.value.copy(currentSession = state.currentSession) }
        ui.onNodeWithText("Added supplier", substring = true).assertDoesNotExist()
    }

    @Test fun receiverSeesOnlyTheReceiptForThatBillInBothLanguages() {
        val vm = TraderViewModel(repo)
        assertTrue(vm.confirmPhysicalGoodsReceipt("pb_03", "p_rice_medium", 12, "LOT-RICE-GRN303"))
        val receipt = vm.uiState.value.copy(currentSession = state.currentSession)
        val bill = mutableStateOf(receipt.purchaseBills.single { it.id == "pb_03" })
        val language = mutableStateOf(AppLanguage.AR)
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = language.value == AppLanguage.AR) {
                PurchaseBillDetailView(bill.value, null, receipt, language.value, {}, {}, null)
            }
        }
        ui.onNodeWithText("تم اعتماد سند الاستلام المخزني").assertExists()
        ui.runOnIdle { language.value = AppLanguage.EN }
        ui.onNodeWithText("Physical Goods Receipt confirmed").assertExists()
        ui.runOnIdle { bill.value = bill.value.copy(id = "unrelated") }
        ui.onNodeWithTag("purchase_receipt_feedback").assertDoesNotExist()
    }

    @Test fun purchaseWriterGetsConfirmationWithoutAccessToVendorStatements() {
        val vm = TraderViewModel(repo)
        val role = state.currentSession.copy(permissions = state.currentSession.permissions.orEmpty() +
            setOf("purchasing.purchase.create", "purchasing.purchase.post"))
        val input = PurchaseLineItem(productId = "p_olive_oil", quantity = 2, unitCostIls = 10.0)
        val posted = vm.recordStructuredPurchaseBill(repo.getSuppliers().first().id, listOf(input), BigDecimal.ZERO).getOrThrow()
        val current = mutableStateOf(vm.uiState.value.copy(currentSession = role, language = AppLanguage.AR))
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = current.value.language == AppLanguage.AR) {
                PurchasesScreen(current.value, {}, {})
            }
        }
        ui.onNodeWithText("تم اعتماد فاتورة الشراء #" + posted.billNumber, substring = true).assertExists()
        ui.runOnIdle { current.value = current.value.copy(language = AppLanguage.EN) }
        ui.onNodeWithText("Purchase bill #" + posted.billNumber, substring = true).assertExists()
        ui.runOnIdle { current.value = current.value.copy(currentSession = state.currentSession) }
        ui.onNodeWithText("Purchase bill #", substring = true).assertDoesNotExist()
    }

    @Test fun incompleteHistoryKeepsRowsAndWithholdsTotalsUntilComplete() {
        val current = mutableStateOf(state.copy(purchaseHistoryStatus = PurchaseHistoryStatus.INCOMPLETE))
        var retries = 0
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                PurchasesScreen(current.value, {}, {}, onRetryPurchaseHistory = { retries++ })
            }
        }
        ui.onNodeWithTag("purchase_bill_bill").assertHasClickAction()
        ui.onNodeWithTag("purchases_metric_open_payables").assertDoesNotExist()
        ui.onNodeWithText("All").assertExists()
        ui.onNodeWithTag("retry_purchase_history").performClick()
        ui.runOnIdle {
            assertEquals(1, retries)
            current.value = state.copy(purchaseHistoryStatus = PurchaseHistoryStatus.LOADING, purchaseBills = emptyList())
        }
        ui.onNodeWithText("Loading purchase history…").assertExists()
        ui.onNodeWithTag("retry_purchase_history").assertDoesNotExist()
        ui.onNodeWithText("No purchase bills", substring = true).assertDoesNotExist()
        ui.runOnIdle { current.value = state }
        ui.onNodeWithTag("purchases_metric_open_payables").assertExists()
        ui.onNodeWithTag("purchase_history_notice").assertDoesNotExist()
    }

    @Test fun failedSupplierHistoryAllowsArabicRetryOnlyWithAccess() {
        val failed = state.copy(language = AppLanguage.AR, selectedSupplierForDetail = repo.getSuppliers().first(),
            purchaseHistoryStatus = PurchaseHistoryStatus.FAILED, purchaseBills = emptyList())
        val current = mutableStateOf(failed)
        var retries = 0
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                SupplierDetailScreen(current.value, {}, onOpenReceivePurchaseDialog = {}, onRetryPurchaseHistory = { retries++ })
            }
        }
        ui.onNode(hasScrollAction()).performScrollToNode(hasTestTag("retry_purchase_history"))
        ui.onNodeWithText("إعادة المحاولة").performClick()
        ui.onNodeWithText("لا توجد فواتير", substring = true).assertDoesNotExist()
        ui.runOnIdle {
            assertEquals(1, retries)
            assertFalse(failed.copy(isScopeInvalidated = true).canRetryPurchaseHistory)
            current.value = failed.copy(currentSession = failed.currentSession.copy(permissions = setOf("vendors.view")))
        }
        ui.onNodeWithTag("purchase_history_notice").assertDoesNotExist()
        ui.onNodeWithTag("retry_purchase_history").assertDoesNotExist()
    }

    @Test fun mixedBillLoadsOnClickRetriesAndLocksOriginalLine() {
        var reads = 0
        val reader: suspend (PurchaseBill) -> PurchaseBill = {
            if (++reads == 1) error("offline")
            it.copy(summaryOnly = false, lines = listOf(
                line.copy(id = "open", receiptComplete = false, receivedQuantityExact = BigDecimal.ZERO), line))
        }
        val session = ReceiptSession(CoroutineScope(Dispatchers.Unconfined)) { bill, id ->
            check(bill == "bill" && id == "done")
            ReceiptHistory(pending = ReceiptDraft("original", BigDecimal("0.500001"), "saved", "2026-01-01", "warehouse"))
        }
        val sends = mutableListOf<List<String>>()
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CompositionLocalProvider(LocalBillReader provides reader, LocalReceiptSession provides session) {
                    PurchasesScreen(state, {}, {}, onConfirmPhysicalGoodsReceiptWithResult =
                        { bill, _, qty, note, operation, id, _ ->
                            sends.add(listOf(bill, qty.toPlainString(), note, operation, checkNotNull(id)))
                        })
                }
            }
        }
        ui.runOnIdle { assertEquals(0, reads) }
        ui.onNodeWithTag("purchase_bill_bill").performClick()
        ui.onNodeWithText("Retry").performClick()
        ui.onNodeWithTag("receive_goods_button").assertExists()
        ui.onNodeWithTag("review_grn_done").performScrollTo().performClick()
        ui.onNodeWithTag("grn_line_chip_open").assertDoesNotExist()
        ui.onNodeWithTag("grn_qty_input").assertDoesNotExist()
        ui.onNodeWithTag("grn_note_input").assertDoesNotExist()
        ui.onNodeWithTag("grn_original_quantity").assertTextContains("0.500001", substring = true)
        ui.onNodeWithTag("grn_original_note").assertTextEquals("saved")
        ui.onNodeWithTag("confirm_grn_submit_button").performClick()
        ui.runOnIdle {
            assertEquals(2, reads)
            assertEquals(listOf(listOf("bill", "0.500001", "saved", "original", "done")), sends)
        }
    }

    @Test fun completedBillCanReviewOriginalOutsideLoadedProductPage() {
        val session = ReceiptSession(CoroutineScope(Dispatchers.Unconfined)) { _, _ ->
            ReceiptHistory(pending = ReceiptDraft("original", BigDecimal.ONE, "saved", "2026-01-01", "warehouse"))
        }
        val reader: suspend (PurchaseBill) -> PurchaseBill = {
            it.copy(summaryOnly = false, isReceived = true, lines = listOf(line))
        }
        val sent = mutableListOf<String>()
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CompositionLocalProvider(LocalBillReader provides reader, LocalReceiptSession provides session) {
                    PurchasesScreen(state.copy(products = emptyList()), {}, {}, onConfirmPhysicalGoodsReceiptWithResult =
                        { _, sku, _, _, operation, id, _ -> sent.addAll(listOf(sku, operation, checkNotNull(id))) })
                }
            }
        }
        ui.onNodeWithTag("purchase_bill_bill").performClick()
        ui.onNodeWithTag("receive_goods_button").assertDoesNotExist()
        ui.onNodeWithTag("review_grn_done").performScrollTo().performClick()
        ui.onNodeWithTag("confirm_grn_submit_button").performClick()
        ui.runOnIdle { assertEquals(listOf(product.id, "original", "done"), sent) }
    }

    @Test fun completedWithoutOriginalCannotSend() {
        val session = ReceiptSession(CoroutineScope(Dispatchers.Unconfined)) { _, _ -> ReceiptHistory() }
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                CompositionLocalProvider(LocalReceiptSession provides session) {
                    PhysicalGoodsReceiptDialog(summary.copy(isReceived = true, summaryOnly = false, lines = listOf(line)),
                        listOf(product), AppLanguage.AR, {}, reviewLineId = line.id,
                        onConfirmGrnExactWithResult = { _, _, _, _, _, _ -> fail("new receipt") })
                }
            }
        }
        ui.onNodeWithTag("confirm_grn_submit_button").assertIsNotEnabled()
        ui.onNodeWithTag("grn_qty_input").assertDoesNotExist()
    }

    @Test fun completedHistoryCannotStartAnotherReceipt() {
        val session = ReceiptSession(CoroutineScope(Dispatchers.Unconfined)) { _, _ ->
            ReceiptHistory(completed = mapOf("GRN-1" to ReceiptDraft(
                "original", BigDecimal.ONE, "saved", "2026-01-01", "warehouse"
            )))
        }
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                CompositionLocalProvider(LocalReceiptSession provides session) {
                    PhysicalGoodsReceiptDialog(summary.copy(isReceived = true, summaryOnly = false, lines = listOf(line)),
                        listOf(product), AppLanguage.AR, {}, reviewLineId = line.id,
                        onConfirmGrnExactWithResult = { _, _, _, _, _, _ -> fail("new receipt") })
                }
            }
        }
        ui.onNodeWithText("GRN-1", substring = true).assertExists()
        ui.onNodeWithTag("grn_review_confirmed").assertDoesNotExist()
        ui.onNodeWithTag("confirm_grn_submit_button").assertIsNotEnabled()
        ui.onNodeWithTag("grn_qty_input").assertDoesNotExist()
    }

    @Test fun restartPartialOutsideCatalogPurchases() = outsideCatalog(false, recovery = true)

    @Test fun restartPartialOutsideCatalogSupplier() = outsideCatalog(true, recovery = true)

    @Test fun listedReceiptEnglish() = listedReceipt(AppLanguage.EN)
    @Test fun listedReceiptArabic() = listedReceipt(AppLanguage.AR)

    private fun listedReceipt(language: AppLanguage) {
        val bill = summary.copy(summaryOnly = false, lines = listOf(
            line.copy(receiptComplete = false, receivedQuantityExact = BigDecimal.ZERO, documentUnitName = "box")))
        val sent = mutableListOf<List<String>>()
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = language == AppLanguage.AR) {
                PhysicalGoodsReceiptDialog(bill, listOf(product), language, {},
                    onConfirmGrnExactWithResult = { _, sku, qty, _, row, _ ->
                        sent.add(listOf(sku, qty.toPlainString(), checkNotNull(row)))
                    })
            }
        }
        ui.onNodeWithTag("confirm_grn_submit_button").assertIsEnabled()
        ui.onNodeWithTag("grn_qty_input").performTextReplacement("0.500001")
        ui.onNodeWithTag("confirm_grn_submit_button").performClick()
        ui.runOnIdle { assertEquals(listOf(listOf(product.id, "0.500001", line.id)), sent) }
    }

    @Test fun freshOutsideCatalogPurchasesEnglishLarge() = outsideCatalog(false, recovery = false)
    @Test fun freshOutsideCatalogSupplierArabicLarge() = outsideCatalog(true, recovery = false)

    @Test fun changingReceiptSessionEnglishLarge() = changingReceiptSession(AppLanguage.EN)
    @Test fun changingReceiptSessionArabicLarge() = changingReceiptSession(AppLanguage.AR)

    @Config(qualifiers = "w320dp-h470dp")
    @Test fun changingReceiptSessionArabicCompact() = changingReceiptSession(AppLanguage.AR)

    @Config(qualifiers = "w320dp-h470dp")
    @Test fun changingReceiptSessionDropsOldProductAndFailsClosed() = changingReceiptSession(AppLanguage.EN)

    private fun changingReceiptSession(language: AppLanguage) {
        val bill = summary.copy(summaryOnly = false, lines = listOf(
            line.copy(receiptComplete = false, receivedQuantityExact = BigDecimal.ZERO)))
        fun session(read: suspend (String) -> Product?) =
            ReceiptSession(CoroutineScope(Dispatchers.Unconfined), read) { _, _ -> ReceiptHistory() }
        val active = mutableStateOf(session { product })
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = language == AppLanguage.AR) {
                CompositionLocalProvider(LocalReceiptSession provides active.value) {
                    PhysicalGoodsReceiptDialog(bill, emptyList(), language, {},
                        onConfirmGrnExactWithResult = { _, _, _, _, _, _ -> fail("unexpected submission") })
                }
            }
        }
        ui.onNodeWithTag("confirm_grn_submit_button").assertIsEnabled()
        for (replacement in listOf(session { throw SecurityException() }, session { null },
            session { product.copy(isStockTracked = false) }, session { product.copy(id = "wrong") })) {
            ui.runOnIdle { active.value = replacement }
            ui.onNodeWithTag("confirm_grn_submit_button").assertIsNotEnabled()
            ui.onNodeWithTag("grn_qty_input").assertDoesNotExist()
            val warning = if (language == AppLanguage.AR) "تعذر التحقق من تتبع مخزون الصنف" else "Cannot verify stock tracking"
            ui.onNodeWithText(warning, substring = true).assertExists()
        }
    }

    @Config(qualifiers = "w320dp-h470dp")
    @Test fun freshOutsideCatalogPurchasesEnglish() = outsideCatalog(false, recovery = false)
    @Config(qualifiers = "w320dp-h470dp")
    @Test fun freshOutsideCatalogSupplierArabic() = outsideCatalog(true, recovery = false)

    private fun outsideCatalog(fromSupplier: Boolean, recovery: Boolean) {
        val supplier = repo.getSuppliers().first()
        val bill = summary.copy(supplierId = supplier.id)
        val screen = state.copy(
            products = List(50) { product.copy(id = "other-$it") }, suppliers = listOf(supplier), selectedSupplierForDetail = supplier,
            purchaseBills = listOf(bill), language = if (fromSupplier) AppLanguage.AR else AppLanguage.EN
        )
        val reads = mutableListOf<String>()
        val response = CompletableDeferred<Product?>()
        val session = ReceiptSession(CoroutineScope(Dispatchers.Unconfined), readProduct = {
            reads.add(it)
            response.await()
        }) { billId, lineId ->
            check(billId == bill.id && lineId == line.id)
            if (!recovery) ReceiptHistory() else ReceiptHistory(pending = ReceiptDraft("original", BigDecimal("0.4"), "saved", "2026-01-01", "warehouse"))
        }
        val reader: suspend (PurchaseBill) -> PurchaseBill = {
            it.copy(summaryOnly = false, lines = listOf(line.copy(
                receiptComplete = false, receivedQuantityExact = if (recovery) BigDecimal("0.4") else BigDecimal.ZERO,
                remainingQuantityExact = if (recovery) BigDecimal("0.6") else BigDecimal.ONE, documentUnitName = "box"
            )))
        }
        val sent = mutableListOf<List<String>>()
        val send: (String, String, BigDecimal, String, String, String?, (Result<StockMovement>) -> Unit) -> Unit =
            { id, sku, qty, note, op, row, _ ->
                sent.add(listOf(id, sku, qty.toPlainString(), note, op, checkNotNull(row)))
            }
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = fromSupplier) {
                CompositionLocalProvider(LocalBillReader provides reader, LocalReceiptSession provides session) {
                    if (fromSupplier) SupplierDetailScreen(
                        screen, onBack = {}, onOpenReceivePurchaseDialog = {}, onConfirmGoodsReceiptWithResult = send
                    ) else PurchasesScreen(screen, {}, {}, onConfirmPhysicalGoodsReceiptWithResult = send)
                }
            }
        }
        if (fromSupplier) {
            ui.onNodeWithTag("supplier_ledger").performScrollToKey(bill.id)
            ui.onNodeWithTag("open_bill_bill").performScrollTo().performClick()
        } else ui.onNodeWithTag("purchase_bill_bill").performClick()
        ui.runOnIdle { assertTrue(reads.isEmpty()) }
        ui.onNodeWithTag("receive_goods_button").performClick()
        if (!recovery) {
            ui.onNodeWithTag("confirm_grn_submit_button").assertIsNotEnabled()
            ui.runOnIdle {
                assertEquals(listOf(product.id), reads)
                response.complete(product)
            }
            ui.onNodeWithTag("grn_qty_label").assertTextEquals("0 box")
            ui.onNodeWithTag("grn_qty_input").performTextReplacement("0.500001")
            ui.onNodeWithTag("confirm_grn_submit_button").performClick()
            ui.runOnIdle {
                assertEquals(listOf(product.id), reads)
                val row = sent.single()
                assertEquals(listOf(bill.id, product.id, "0.500001"), row.take(3))
                assertEquals(line.id, row.last())
                assertEquals(session.state.value?.operation, row[4])
            }
            return
        }
        ui.runOnIdle { assertTrue(reads.isEmpty()) }
        ui.onNodeWithTag("grn_original_quantity").assertTextContains("0.4", substring = true)
        ui.onNodeWithTag("grn_original_note").assertTextEquals("saved")
        ui.onNodeWithTag("grn_qty_input").assertDoesNotExist()
        ui.onNodeWithTag("grn_note_input").assertDoesNotExist()
        ui.onNodeWithTag("confirm_grn_submit_button").performClick().assertIsNotEnabled()
        ui.runOnIdle {
            assertEquals(listOf(listOf(bill.id, product.id, "0.4", "saved", "original", line.id)), sent)
        }
    }

    @Test
    fun supplierAccountIsNeverInferredFromOneBillOrShownWithoutAccess() {
        val supplier = Supplier("s", "المورّد", "Supplier", balanceOwedExact = BigDecimal("251.90"), advancesExact = BigDecimal("150"))
        val party = mutableStateOf<Supplier?>(null)
        val allowed = mutableStateOf(true)
        val grants = state.currentSession.permissions.orEmpty() + "money.vendor_payment.create"
        ui.setContent {
            val session = state.currentSession.copy(permissions = if (allowed.value) grants else grants - "vendors.view")
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                PurchaseBillDetailView(
                    bill = summary.copy(summaryOnly = false), supplier = party.value, state = state.copy(currentSession = session),
                    lang = AppLanguage.EN, onBack = {}, onSupplier = {}, onConfirmPhysicalGoodsReceipt = null
                )
            }
        }
        ui.onNodeWithText("Balance unavailable", substring = true).assertExists()
        ui.runOnIdle { party.value = supplier.copy(id = "other") }
        ui.onNodeWithText("Balance unavailable", substring = true).assertExists()
        ui.onNodeWithText("101.90", substring = true).assertDoesNotExist()
        ui.runOnIdle { party.value = supplier }
        ui.onNodeWithText("101.90", substring = true).assertExists()
        ui.runOnIdle { allowed.value = false }
        ui.onNodeWithText("101.90", substring = true).assertDoesNotExist()
        ui.onNodeWithText("150.00", substring = true).assertDoesNotExist()
    }

    @Test fun clearedReturnEnglish() = clearedReturn(AppLanguage.EN)
    @Test fun clearedReturnArabic() = clearedReturn(AppLanguage.AR)

    private fun clearedReturn(language: AppLanguage) {
        val paid = mutableStateOf(BigDecimal.ZERO)
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = language == AppLanguage.AR) {
                PurchaseBillDetailView(
                    bill = summary.copy(summaryOnly = false, totalExact = BigDecimal("100"),
                        paidExact = paid.value, returnedExact = BigDecimal("100") - paid.value,
                        serverOutstandingExact = BigDecimal.ZERO),
                    state = state.copy(language = language), lang = language, supplier = null,
                    onBack = {}, onSupplier = {}, onConfirmPhysicalGoodsReceipt = null
                )
            }
        }
        for (value in listOf(BigDecimal.ZERO, BigDecimal("30"))) {
            ui.runOnIdle { paid.value = value }
            ui.onNodeWithText(language.tr("لا يوجد مبلغ مستحق", "No balance due")).assertExists()
            ui.onNodeWithText(language.tr("نقدي مسدد بالكامل", "Cash (Fully Settled)")).assertDoesNotExist()
        }
    }

    @Test fun futureBillWithoutPaymentsDoesNotClaimSettlement() {
        val future = summary.copy(date = "2099-01-01", serverOutstandingExact = BigDecimal.ZERO)
        val reader: suspend (PurchaseBill) -> PurchaseBill = { it.copy(summaryOnly = false, lines = listOf(line)) }
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CompositionLocalProvider(LocalBillReader provides reader) {
                    PurchasesScreen(state.copy(purchaseBills = listOf(future)), {}, {})
                }
            }
        }
        ui.onNodeWithText("Nothing due", useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Fully Paid", useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithTag("purchase_bill_bill").performClick()
        ui.onNodeWithText("Nothing due", useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Paid", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun replacedReaderDiscardsLateResponse() {
        val late = CompletableDeferred<PurchaseBill>()
        val read = mutableStateOf<suspend (PurchaseBill) -> PurchaseBill>({ withContext(NonCancellable) { late.await() } })
        ui.setContent {
            CompositionLocalProvider(LocalBillReader provides read.value) {
                BillDialog(summary, state, {}) { androidx.compose.material3.Text(it.itemsSummary) }
            }
        }
        ui.onNodeWithText("Loading bill details…").assertExists()
        ui.runOnIdle { read.value = { it.copy(itemsSummary = "new") } }
        ui.onNodeWithText("new").assertExists()
        ui.runOnIdle { late.complete(summary.copy(itemsSummary = "old")) }
        ui.onNodeWithText("old").assertDoesNotExist()
        ui.onNodeWithText("new").assertExists()
    }

    @Test fun draftIsHistoryOnlyAndDoesNotCountAsPaid() {
        val row = summary.copy(status = "draft", date = state.todayDate, paidExact = BigDecimal("5.001"))
        val ledger = state.copy(purchaseBills = listOf(row))
        assertEquals(0.0, ledger.shiftSupplierDisbursementsIls, 0.0)
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                PurchasesScreen(ledger, {}, {})
            }
        }
        ui.onNodeWithTag("purchase_bill_bill").assertIsNotEnabled()
        ui.onNodeWithText("Draft", useUnmergedTree = true).assertExists()
        ui.onNodeWithText("Open bill for receipt details", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun supplierVoidHasNoOpenAction() {
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                PurchaseBillRow(summary.copy(status = "void"), AppLanguage.AR) { fail() }
            }
        }
        ui.onNodeWithText("ملغاة").assertExists()
        ui.onNodeWithTag("open_bill_bill").assertDoesNotExist()
    }

    @Test fun staleStatusOffersCloseWithoutRetry() {
        val reader: suspend (PurchaseBill) -> PurchaseBill = {
            throw com.example.data.ProductionTraderRepository.BillNoLongerPosted("void")
        }
        ui.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CompositionLocalProvider(LocalBillReader provides reader) {
                    PurchasesScreen(state, {}, {})
                }
            }
        }
        ui.onNodeWithTag("purchase_bill_bill").performClick()
        ui.onNodeWithText("Void").assertExists()
        ui.onNodeWithText("Retry").assertDoesNotExist()
        ui.onNodeWithText("Close").performClick()
        ui.onNodeWithTag("purchase_bill_bill").assertExists()
    }
}

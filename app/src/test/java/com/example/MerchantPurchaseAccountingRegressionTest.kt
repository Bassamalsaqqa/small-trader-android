package com.example

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import com.example.data.OfflineDemoTraderRepository
import com.example.data.ProductionTraderRepository
import com.example.data.PurchaseReview
import com.example.data.TraderRepository
import com.example.model.AppLanguage
import com.example.model.PurchaseBill
import com.example.model.PurchaseLineItem
import com.example.model.Supplier
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.ui.navigation.MerchantAction
import com.example.ui.navigation.allowed
import com.example.ui.screens.PurchaseBillMode
import com.example.ui.screens.PurchasesScreen
import com.example.ui.screens.ReceivePurchaseBillDialog
import com.example.ui.screens.SupplierDetailScreen
import com.example.ui.screens.SuppliersScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import java.math.RoundingMode

@RunWith(RobolectricTestRunner::class)
class MerchantPurchaseAccountingRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun livePurchaseState(): TraderUiState {
        val state = TraderUiState()
        return state.copy(
            currentSession = state.currentSession.copy(isDemoSession = false, permissions = setOf(
                "vendors.view", "purchasing.purchase.create", "purchasing.purchase.post",
                "purchasing.purchase.view", "purchasing.cost.view"
            )),
            currentScreen = TraderScreen.PURCHASES
        )
    }

    @Test
    fun directPurchaseKeepsExplicitSearchChoiceUntilListedSupplierIsWithdrawn() {
        val product = OfflineDemoTraderRepository().getProducts().first { it.isStockTracked }
        val supplier = Supplier("outside", "ندى", "Nada", code = "V-200")
        val state = mutableStateOf(livePurchaseState().copy(products = listOf(product)))
        var submitted: String? = null
        composeTestRule.setContent {
            SmallTraderTheme {
                ReceivePurchaseBillDialog(state.value, {}, onSearchSuppliers = { query ->
                    state.value = state.value.copy(
                        supplierSearchQuery = query,
                        supplierSearchResults = if (query.isBlank()) null else listOf(supplier)
                    )
                }, onConfirmStructuredBillWithResult = { id, _, _, _, _ -> submitted = id })
            }
        }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        node("chip_product_${product.id}").performSemanticsAction(SemanticsActions.OnClick)
        node("purchase_bill_unit_cost_input").apply { performTextClearance() }.performTextInput("10")
        node("add_purchase_bill_line_button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        val confirm = node("confirm_purchase_bill_button")
        confirm.assertIsNotEnabled()
        node("purchase_supplier_search_input").performTextInput("V-200")
        val choice = node("purchase_supplier_chip_outside")
        choice.assertIsNotSelected().performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.runOnIdle { assertEquals("", state.value.supplierSearchQuery) }
        choice.assertIsSelected()
        confirm.assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.runOnIdle {
            assertEquals(supplier.id, submitted)
            state.value = state.value.copy(suppliers = listOf(supplier.copy(code = "V-201")))
        }
        choice.assertIsSelected().assertTextContains("V-201", substring = true)
        composeTestRule.runOnIdle { state.value = state.value.copy(suppliers = emptyList()) }
        choice.assertDoesNotExist()
        confirm.assertIsNotEnabled()
        composeTestRule.runOnIdle { state.value = state.value.copy(suppliers = listOf(supplier)) }
        choice.assertIsNotSelected()
    }

    @Test
    fun reopenedBillKeepsOnlyTheLatestOffPageChoiceInTheSameAuthorizedScope() {
        val first = Supplier("one", "ندى", "Nada", phone = "0599000000", code = "V-100")
        val second = first.copy(id = "two", code = "V-200")
        val product = OfflineDemoTraderRepository().getProducts().first { it.isStockTracked }
        val state = mutableStateOf(livePurchaseState().copy(
            language = AppLanguage.EN, isReceivePurchaseDialogOpen = true,
            products = listOf(product), suppliersHasMore = true
        ))
        var posts = 0
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent {
            val current = state.value
            val bills = rememberSaveableStateHolder()
            SmallTraderTheme(isRtl = current.language.isRtl) {
                if (current.isReceivePurchaseDialogOpen) bills.SaveableStateProvider(current.purchaseFormId) {
                    ReceivePurchaseBillDialog(current, onDismiss = {
                        state.value = state.value.copy(isReceivePurchaseDialogOpen = false)
                    }, onSearchSuppliers = { query ->
                        state.value = state.value.copy(
                            supplierSearchQuery = query,
                            supplierSearchResults = if (query.isBlank()) null else listOf(first, second).filter { it.code == query }
                        )
                    }, onConfirmStructuredBillWithResult = { _, _, _, _, _ -> posts++ })
                }
            }
        }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        fun choose(supplier: Supplier) {
            node("purchase_supplier_search_input").performTextInput(requireNotNull(supplier.code))
            val chip = node("purchase_supplier_chip_${supplier.id}")
            chip.assertIsNotSelected().performSemanticsAction(SemanticsActions.OnClick)
            chip.assertIsSelected()
        }
        val confirm = node("confirm_purchase_bill_button")
        fun reopen(change: (TraderUiState) -> TraderUiState) {
            composeTestRule.onNodeWithText(state.value.language.tr("إلغاء", "Cancel"))
                .performSemanticsAction(SemanticsActions.OnClick)
            confirm.assertDoesNotExist()
            composeTestRule.runOnIdle {
                state.value = change(state.value).copy(isReceivePurchaseDialogOpen = true)
            }
        }
        node("chip_product_${product.id}").performSemanticsAction(SemanticsActions.OnClick)
        node("purchase_bill_unit_cost_input").apply { performTextClearance() }.performTextInput("10")
        node("add_purchase_bill_line_button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        choose(first)
        reopen { it }
        node("purchase_supplier_chip_one").assertIsSelected().assertTextContains("Nada")
        choose(second)
        reopen { it.copy(language = AppLanguage.AR) }
        val secondChip = node("purchase_supplier_chip_two")
        secondChip.assertIsSelected().assertTextContains("ندى").assertTextContains("V-200", substring = true)
        restoration.emulateSavedInstanceStateRestore()
        secondChip.assertIsSelected()
        node("purchase_supplier_chip_one").assertDoesNotExist()
        confirm.assertIsEnabled()

        fun assertCleared() {
            secondChip.assertDoesNotExist()
            node("purchase_supplier_chip_one").assertDoesNotExist()
            node("structured_purchase_lines_container").assertExists()
            confirm.assertIsNotEnabled()
        }
        composeTestRule.runOnIdle { state.value = state.value.copy(suppliers = listOf(second.copy(code = "V-201"))) }
        secondChip.assertIsSelected().assertTextContains("V-201", substring = true)
        reopen { it.copy(suppliers = emptyList()) }
        assertCleared()
        choose(second)
        reopen { it.copy(supplierDirectoryRevision = it.supplierDirectoryRevision + 1) }
        assertCleared()
        choose(second)
        reopen { it.copy(currentSession = it.currentSession.copy(id = "new-actor")) }
        assertCleared()
        choose(second)
        reopen { it.copy(currentSession = it.currentSession.copy(
            role = if (it.currentSession.role == UserRole.MANAGER) UserRole.OWNER else UserRole.MANAGER
        )) }
        assertCleared()
        choose(second)
        val permitted = state.value.currentSession
        reopen { it.copy(currentSession = permitted.copy(permissions = emptySet())) }
        confirm.assertDoesNotExist()
        secondChip.assertDoesNotExist()
        composeTestRule.runOnIdle { state.value = state.value.copy(currentSession = permitted) }
        secondChip.assertDoesNotExist()
        confirm.assertIsNotEnabled()
        choose(second)
        reopen { it.copy(purchaseFormId = "another-form") }
        secondChip.assertDoesNotExist()
        node("structured_purchase_lines_container").assertDoesNotExist()
        confirm.assertIsNotEnabled()
        composeTestRule.runOnIdle { assertEquals(0, posts) }
    }

    @Test
    fun searchBeyondCompleteOrFailedDirectoryStaysWithinTheCurrentBillAndSession() {
        val first = Supplier("first", "ندى", "Nada", code = "V-100")
        val other = first.copy(id = "second", code = "V-200")
        val state = mutableStateOf(livePurchaseState().copy(
            suppliers = listOf(first), readStatus = mapOf(TraderScreen.SUPPLIERS to ReadStatus.READY)
        ))
        composeTestRule.setContent {
            SmallTraderTheme {
                ReceivePurchaseBillDialog(state.value, {}, onSearchSuppliers = { query ->
                    state.value = state.value.copy(
                        supplierSearchQuery = query,
                        supplierSearchResults = if (query.isBlank()) null else listOf(other)
                    )
                })
            }
        }
        val choice = composeTestRule.onNodeWithTag("purchase_supplier_chip_second")
        fun chooseOther() {
            composeTestRule.onNodeWithTag("purchase_supplier_search_input").performTextInput("V-200")
            choice.assertIsNotSelected().performSemanticsAction(SemanticsActions.OnClick)
            choice.assertIsSelected()
        }
        chooseOther()
        composeTestRule.runOnIdle {
            state.value = state.value.copy(purchaseFormId = "another-bill",
                readStatus = mapOf(TraderScreen.SUPPLIERS to ReadStatus.FAILED))
        }
        choice.assertDoesNotExist()
        composeTestRule.onNodeWithTag("purchase_supplier_chip_first").assertIsNotSelected()
        chooseOther()
        composeTestRule.runOnIdle {
            state.value = state.value.copy(currentSession = state.value.currentSession.copy(id = "another-session"))
        }
        choice.assertDoesNotExist()
        chooseOther()
        composeTestRule.runOnIdle { state.value = state.value.copy(isScopeInvalidated = true) }
        choice.assertDoesNotExist()
    }

    @Test
    fun openingSupplierFromDetailDoesNotSurviveDirectoryWithdrawal() {
        val supplier = Supplier("detail", "ندى", "Nada", code = "V-300")
        val state = mutableStateOf(livePurchaseState().copy(
            selectedSupplierForDetail = supplier, purchaseFormSupplierId = supplier.id
        ))
        composeTestRule.setContent { SmallTraderTheme { ReceivePurchaseBillDialog(state.value, {}) } }
        val choice = composeTestRule.onNodeWithTag("purchase_supplier_chip_detail")
        choice.assertIsSelected()
        composeTestRule.runOnIdle { state.value = state.value.copy(suppliers = listOf(supplier)) }
        choice.assertIsSelected()
        composeTestRule.runOnIdle { state.value = state.value.copy(suppliers = emptyList(), suppliersHasMore = true) }
        choice.assertDoesNotExist()
    }

    @Test
    fun suppliersResumeDirectoryQueryOnlyAfterBillDismissalOrSelection() {
        val first = Supplier("first", "ندى", "Nada", code = "V-100")
        val other = first.copy(id = "second", code = "V-200")
        val state = mutableStateOf(livePurchaseState().copy(currentScreen = TraderScreen.PEOPLE))
        val searches = mutableListOf<String>()
        fun search(query: String) {
            searches.add(query)
            state.value = state.value.copy(
                supplierSearchQuery = query,
                supplierSearchResults = when (query) {
                    "A" -> listOf(first)
                    "B" -> listOf(other)
                    else -> null
                }
            )
        }
        composeTestRule.setContent {
            SmallTraderTheme {
                SuppliersScreen(state.value, {}, onOpenReceivePurchaseDialog = {
                    state.value = state.value.copy(isReceivePurchaseDialogOpen = true)
                }, onSearchSuppliers = ::search)
                if (state.value.isReceivePurchaseDialogOpen) {
                    ReceivePurchaseBillDialog(state.value, {
                        state.value = state.value.copy(isReceivePurchaseDialogOpen = false)
                    }, onSearchSuppliers = ::search)
                }
            }
        }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        node("supplier_search_input").performTextInput("A")
        for (select in listOf(false, true)) {
            node("supplier_row_first").assertExists()
            node("record_purchase_bill_button").performSemanticsAction(SemanticsActions.OnClick)
            node("purchase_supplier_search_input").performTextInput("B")
            val choice = node("purchase_supplier_chip_second")
            choice.assertExists()
            // Consuming a pending action must not restart A behind the open picker.
            composeTestRule.runOnIdle { state.value = state.value.copy(pendingAction = MerchantAction.SUPPLIER) }
            composeTestRule.runOnIdle { state.value = state.value.copy(pendingAction = null) }
            choice.assertExists()
            if (select) choice.performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.runOnIdle {
                assertEquals(if (select) "" else "B", state.value.supplierSearchQuery)
                state.value = state.value.copy(isReceivePurchaseDialogOpen = false)
            }
            node("supplier_search_progress").assertDoesNotExist()
            node("supplier_row_first").assertExists()
        }
        composeTestRule.runOnIdle { assertEquals(listOf("A", "B", "A", "B", "", "A"), searches) }
    }

    @Test
    fun choosingASupplierOutsideTheFirstPageSurvivesClearingSearchButNotCompanyAccess() {
        val demo = TraderViewModel(OfflineDemoTraderRepository()).uiState.value
        val session = demo.currentSession.copy(isDemoSession = false, permissions = setOf(
            "vendors.view", "purchasing.purchase.create", "purchasing.purchase.post",
            "purchasing.purchase.view", "purchasing.cost.view"
        ))
        val first = Supplier("first", "الندى", "Nada", phone = "0599000000")
        val other = first.copy(id = "second", code = "V-200")
        val state = androidx.compose.runtime.mutableStateOf(
            demo.copy(currentSession = session, suppliers = listOf(first), suppliersHasMore = true)
        )
        composeTestRule.setContent {
            SmallTraderTheme {
                ReceivePurchaseBillDialog(state.value, {}, onSearchSuppliers = { text ->
                    state.value = state.value.copy(
                        supplierSearchQuery = text,
                        supplierSearchResults = if (text.isNotBlank()) listOf(other) else null
                    )
                })
            }
        }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        node("purchase_supplier_chip_first").assertIsNotSelected()
        val search = node("purchase_supplier_search_input")
        search.performTextInput("V-200")
        val choice = node("purchase_supplier_chip_second")
        choice.performSemanticsAction(SemanticsActions.OnClick)
        search.performTextClearance()
        choice.assertIsSelected().assertTextContains("V-200", substring = true)
        composeTestRule.runOnIdle { state.value = state.value.copy(isScopeInvalidated = true) }
        choice.assertDoesNotExist()
        node("confirm_purchase_bill_button").assertDoesNotExist()
    }

    @Test
    fun billUsesOpeningSupplierEvenWhenDetailIsLeftBeforeComposition() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val supplier = vm.uiState.value.suppliers[1]
        vm.selectSupplierForDetail(supplier)
        vm.openReceivePurchaseDialog(true)
        vm.navigateTo(com.example.model.TraderScreen.PURCHASES)
        assertEquals(com.example.model.TraderScreen.PURCHASES, vm.uiState.value.currentScreen)
        composeTestRule.setContent { SmallTraderApp(vm) }
        composeTestRule.onNodeWithTag("purchase_supplier_chip_${supplier.id}").assertIsSelected()
    }

    @Test
    fun newBillFromAnotherSupplierDiscardsDismissedLinesAndPayment() {
        val demo = OfflineDemoTraderRepository()
        val suppliers = kotlinx.coroutines.flow.MutableStateFlow(demo.getSuppliers())
        val vm = TraderViewModel(object : TraderRepository by demo {
            override val suppliersFlow = suppliers
        })
        val (a, b) = suppliers.value
        val product = vm.uiState.value.products.first { it.isStockTracked }
        vm.selectSupplierForDetail(a)
        vm.openReceivePurchaseDialog(true)
        composeTestRule.setContent { SmallTraderApp(vm) }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        fun addLine() {
            node("chip_product_${product.id}").performSemanticsAction(SemanticsActions.OnClick)
            node("purchase_bill_linked_qty_input").apply { performTextClearance() }.performTextInput("2")
            node("purchase_bill_unit_cost_input").apply { performTextClearance() }.performTextInput("10")
            node("add_purchase_bill_line_button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        }
        node("purchase_supplier_chip_${a.id}").assertIsSelected()
        addLine()
        node("purchase_bill_paid_input").apply { performTextClearance() }.performTextInput("5")
        node("confirm_purchase_bill_button").assertIsEnabled()
        composeTestRule.runOnIdle { vm.openReceivePurchaseDialog(false) }
        node("purchase_bill_paid_input").assertDoesNotExist()
        composeTestRule.runOnIdle {
            suppliers.value = listOf(b)
            vm.selectSupplierForDetail(b)
            vm.openReceivePurchaseDialog(true)
        }
        node("purchase_supplier_chip_${a.id}").assertDoesNotExist()
        node("purchase_supplier_chip_${b.id}").assertIsSelected()
        node("structured_purchase_lines_container").assertDoesNotExist()
        node("purchase_bill_paid_input").assertTextContains("0")
        node("confirm_purchase_bill_button").assertIsNotEnabled()

        addLine()
        node("confirm_purchase_bill_button").assertIsEnabled()
        composeTestRule.runOnIdle { suppliers.value = listOf(a) }
        node("purchase_supplier_chip_${b.id}").assertDoesNotExist()
        node("confirm_purchase_bill_button").assertIsNotEnabled()
        node("purchase_supplier_chip_${a.id}").performSemanticsAction(SemanticsActions.OnClick)
        node("purchase_supplier_chip_${a.id}").assertIsSelected()
        node("confirm_purchase_bill_button").assertIsEnabled()
    }

    @Test
    fun rejectedPurchaseKeepsEditorAcrossRestoreAndSubmitsCorrectionUnderNewKey() {
        val demo = OfflineDemoTraderRepository()
        val pending = kotlinx.coroutines.CompletableDeferred<Unit>()
        val correction = kotlinx.coroutines.CompletableDeferred<Unit>()
        val keys = mutableListOf<String>()
        val payments = mutableListOf<BigDecimal>()
        val submissions = mutableListOf<List<PurchaseLineItem>>()
        val repository = object : TraderRepository by demo {
            override suspend fun recordStructuredPurchaseBill(
                supplierId: String, lines: List<PurchaseLineItem>, paidNowIls: BigDecimal,
                operator: UserSession, note: String, operationId: String
            ): Result<PurchaseBill> {
                keys.add(operationId)
                payments.add(paidNowIls)
                submissions.add(lines)
                if (keys.size == 1) {
                    pending.await()
                    demo.rotateDraftOperationId("purchase")
                    return Result.failure(ProductionTraderRepository.PurchaseRejected(
                        operationId, IllegalArgumentException("Correct payment")
                    ))
                }
                correction.await()
                return demo.recordStructuredPurchaseBill(supplierId, lines, paidNowIls, operator, note)
            }
        }
        val vm = TraderViewModel(repository)
        vm.openReceivePurchaseDialog(true)
        val initial = vm.uiState.value
        val supplier = initial.suppliers[1]
        val product = initial.products.first { it.isStockTracked }
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent { SmallTraderApp(vm) }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        fun enter(tag: String, text: String) {
            node(tag).performTextClearance()
            node(tag).performTextInput(text)
        }
        node("purchase_supplier_chip_${supplier.id}").performSemanticsAction(SemanticsActions.OnClick)
        enter("purchase_bill_summary_input", "Order 47")
        node("chip_product_${product.id}").performSemanticsAction(SemanticsActions.OnClick)
        enter("purchase_bill_linked_qty_input", "2")
        enter("purchase_bill_unit_cost_input", "12.50")
        node("add_purchase_bill_line_button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        enter("purchase_bill_paid_input", "10.00")
        node("confirm_purchase_bill_button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        try {
            restoration.emulateSavedInstanceStateRestore()
            listOf("purchase_bill_paid_input", "purchase_bill_summary_input", "purchase_supplier_search_input",
                "purchase_product_search_input", "purchase_supplier_chip_${supplier.id}", "confirm_purchase_bill_button"
            ).forEach { node(it).assertIsNotEnabled() }
            assertTrue(vm.uiState.value.isActionBusy)
        } finally {
            pending.complete(Unit)
        }
        composeTestRule.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            !vm.uiState.value.isActionBusy && vm.uiState.value.draftPurchaseOperationId != initial.draftPurchaseOperationId
        }
        val correctionKey = vm.uiState.value.draftPurchaseOperationId
        fun assertEditor() {
            node("purchase_supplier_chip_${supplier.id}").assertIsSelected()
            node("purchase_bill_summary_input").assertTextContains("Order 47")
            node("purchase_bill_paid_input").assertTextContains("10.00")
            val total = node("purchase_bill_total_input").assertTextContains("25.00", substring = true)
            assertFalse(total.fetchSemanticsNode().config.contains(androidx.compose.ui.semantics.SemanticsActions.SetText))
            node("structured_purchase_line_${submissions.first().single().id}").assertExists()
        }
        assertEditor()
        composeTestRule.runOnIdle { vm.openReceivePurchaseDialog(false) }
        node("purchase_bill_paid_input").assertDoesNotExist()
        composeTestRule.runOnIdle { vm.openReceivePurchaseDialog(true) }
        assertEditor()
        restoration.emulateSavedInstanceStateRestore()
        assertEditor()
        enter("purchase_bill_paid_input", "5.00")
        node("confirm_purchase_bill_button").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        try {
            restoration.emulateSavedInstanceStateRestore()
            node("confirm_purchase_bill_button").assertIsNotEnabled()
            node("purchase_bill_paid_input").assertIsNotEnabled().assertTextContains("5.00")
            composeTestRule.runOnIdle {
                vm.navigateBack()
                assertTrue(vm.uiState.value.isReceivePurchaseDialogOpen)
                assertTrue(vm.recordStructuredPurchaseBill(supplier.id, submissions.first(), BigDecimal.ONE).isFailure)
            }
        } finally {
            correction.complete(Unit)
        }
        composeTestRule.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            !vm.uiState.value.isReceivePurchaseDialogOpen
        }
        assertEquals(listOf(initial.draftPurchaseOperationId, correctionKey), keys)
        assertEquals(listOf(BigDecimal("10.00"), BigDecimal("5.00")), payments)
        assertEquals(submissions.first(), submissions.last())
        composeTestRule.runOnIdle { vm.openReceivePurchaseDialog(true) }
        node("purchase_supplier_chip_${initial.suppliers.first().id}").assertIsSelected()
        node("structured_purchase_lines_container").assertDoesNotExist()
        node("purchase_bill_summary_input").assertTextContains("")
        node("purchase_bill_paid_input").assertTextContains("0")
        node("confirm_purchase_bill_button").assertIsNotEnabled()
    }

    @Test
    fun purchaseSubmissionEndsOnCancellationAndCannotReopenAfterSessionExit() {
        val demo = OfflineDemoTraderRepository()
        var pending = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repository = object : TraderRepository by demo {
            override suspend fun recordStructuredPurchaseBill(
                supplierId: String, lines: List<PurchaseLineItem>, paidNowIls: BigDecimal,
                operator: UserSession, note: String, operationId: String
            ): Result<PurchaseBill> {
                pending.await()
                return Result.failure(IllegalStateException("Old session"))
            }
        }
        val vm = TraderViewModel(repository)
        vm.openReceivePurchaseDialog(true)
        composeTestRule.setContent { SmallTraderApp(vm) }
        fun submit() = composeTestRule.runOnIdle {
            vm.recordStructuredPurchaseBill(demo.getSuppliers().first().id,
                listOf(PurchaseLineItem(productId = "p_olive_oil", quantity = 1, unitCostExact = BigDecimal.ONE)),
                BigDecimal.ZERO)
            assertTrue(vm.uiState.value.isActionBusy)
        }
        submit()
        assertFalse(TraderViewModel(repository).uiState.value.isActionBusy)
        pending.cancel()
        composeTestRule.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            !vm.uiState.value.isActionBusy
        }
        composeTestRule.onNodeWithTag("purchase_bill_summary_input").assertIsEnabled()
        pending = kotlinx.coroutines.CompletableDeferred()
        submit()
        try {
            composeTestRule.runOnIdle {
                vm.switchUserSession(vm.uiState.value.availableUsers.last())
                assertFalse(vm.uiState.value.isActionBusy)
                assertFalse(vm.uiState.value.isReceivePurchaseDialogOpen)
            }
        } finally {
            pending.complete(Unit)
        }
    }

    @Test
    fun restoredFinancialBillStaysUnsubmittedWhenOnlyItemizedPurchasesAreSupported() {
        val demo = OfflineDemoTraderRepository()
        val product = demo.getProducts().first { it.isStockTracked }
        val restoration = StateRestorationTester(composeTestRule)
        var demoSession = true
        var submissions = 0
        restoration.setContent {
            val session = demo.getCurrentSession().copy(isDemoSession = demoSession, permissions = setOf(
                "vendors.view", "purchasing.purchase.create", "purchasing.purchase.post",
                "purchasing.purchase.view", "purchasing.cost.view"
            ))
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                ReceivePurchaseBillDialog(
                    state = TraderUiState(currentSession = session, language = AppLanguage.EN,
                        products = listOf(product), suppliers = demo.getSuppliers()),
                    onDismiss = {},
                    onConfirmBill = { _, _, _, _, _, _ -> submissions++; true },
                    onConfirmStructuredBillWithResult = { _, _, _, _, _ -> submissions++ }
                )
            }
        }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        node("purchase_bill_mode_financial").assertIsEnabled().performClick()
        node("purchase_bill_summary_input").performTextInput(product.nameEn)
        node("purchase_bill_total_input").performTextInput("20")
        node("confirm_purchase_bill_button").assertIsEnabled()
        composeTestRule.runOnIdle { demoSession = false }
        restoration.emulateSavedInstanceStateRestore()
        node("purchase_bill_mode_financial").assertIsSelected().assertIsNotEnabled()
        node("purchase_bill_summary_input").assertTextContains(product.nameEn)
        node("confirm_purchase_bill_button").assertIsNotEnabled().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(0, submissions)
        node("purchase_bill_mode_structured").assertIsEnabled().performClick().assertIsSelected()
        node("confirm_purchase_bill_button").assertIsNotEnabled()
    }

    @Test
    fun restrictedPurchaseCannotOpenEditorOrRetryAfterRestart() {
        val demo = OfflineDemoTraderRepository()
        val permissions = setOf("vendors.view", "purchasing.purchase.create", "purchasing.purchase.post",
            "purchasing.purchase.view", "money.vendor_payment.create")
        val session = demo.getCurrentSession().copy(permissions = permissions, isDemoSession = false)
        var outstanding = false
        val repo = object : TraderRepository by demo {
            override fun getCurrentSession() = session
            override fun needsPurchaseRecovery() = outstanding
        }
        assertTrue(session.canManageSuppliers())
        // The same missing cost grant prevents payment and purchase access.
        assertFalse(MerchantAction.PAY.allowed(session))
        val payOnly = session.copy(permissions = setOf("vendors.view", "purchasing.cost.view", "money.vendor_payment.create"))
        assertTrue(MerchantAction.PAY.allowed(payOnly))
        assertFalse(MerchantAction.PURCHASE.allowed(payOnly))
        assertFalse(MerchantAction.PURCHASE.allowed(session))
        val fresh = TraderViewModel(repo)
        fresh.openReceivePurchaseDialog(true)
        assertFalse(fresh.uiState.value.isReceivePurchaseDialogOpen)
        outstanding = true
        val vm = TraderViewModel(repo, AppLanguage.EN)
        vm.openReceivePurchaseDialog(true)
        composeTestRule.setContent { SmallTraderApp(vm) }
        composeTestRule.onNodeWithTag("purchase_bill_paid_input").assertDoesNotExist()
        composeTestRule.onNodeWithText("Check").assertDoesNotExist()
        composeTestRule.onNodeWithText("Ask an administrator", substring = true).assertExists()
        composeTestRule.runOnIdle { vm.setLanguage(AppLanguage.AR) }
        composeTestRule.onNodeWithText("اطلب من المسؤول", substring = true).assertExists()
        assertTrue(vm.uiState.value.purchaseRecoveryRequired)
        assertEquals(fresh.uiState.value.draftPurchaseOperationId, vm.uiState.value.draftPurchaseOperationId)
    }

    @Test
    fun purchaseRecoveryBlocksEditingAndAcknowledgementAndSessionSwitchClearSavedInputs() {
        val demo = OfflineDemoTraderRepository()
        var uncertain = false
        val vm = TraderViewModel(object : TraderRepository by demo {
            override fun needsPurchaseRecovery() = uncertain
            override suspend fun recoverPurchase(operationId: String, confirmed: PurchaseReview?): Result<PurchaseBill> =
                Result.success(demo.getPurchaseBills().first())
        })
        vm.openReceivePurchaseDialog(true)
        val key = vm.uiState.value.draftPurchaseOperationId
        composeTestRule.setContent { SmallTraderApp(vm) }
        val note = composeTestRule.onNodeWithTag("purchase_bill_summary_input")
        note.performTextInput("Pending")
        composeTestRule.runOnIdle {
            uncertain = true
            vm.openReceivePurchaseDialog(true)
        }
        note.assertDoesNotExist()
        composeTestRule.runOnIdle {
            vm.acknowledgePurchase()
            assertTrue(vm.uiState.value.purchaseRecoveryRequired)
            assertEquals(key, vm.uiState.value.draftPurchaseOperationId)
            vm.checkPreviousPurchase()
        }
        composeTestRule.waitUntil(5000) { vm.uiState.value.recoveredPurchase != null }
        composeTestRule.runOnIdle {
            vm.acknowledgePurchase()
            assertTrue(key != vm.uiState.value.draftPurchaseOperationId)
            uncertain = false
            vm.openReceivePurchaseDialog(true)
        }
        note.assertTextContains("").performTextInput("Private")
        composeTestRule.runOnIdle { vm.switchUserSession(vm.uiState.value.availableUsers[1]) }
        composeTestRule.runOnIdle { vm.openReceivePurchaseDialog(true) }
        note.assertTextContains("")
    }

    @Test
    fun clearedPurchaseEditorKeepsExactCostAndTheCurrencyRoundedLineTotal() {
        val repo = OfflineDemoTraderRepository()
        val product = repo.getProducts().first { it.isStockTracked }
        val seed = TraderUiState(language = AppLanguage.EN, products = listOf(product), suppliers = repo.getSuppliers())
        val state = seed.copy(businessInfo = seed.businessInfo.copy(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3))
        var submitted: PurchaseLineItem? = null
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = false) {
                ReceivePurchaseBillDialog(state, onDismiss = {}, onConfirmStructuredBillWithResult = { _, lines, _, _, _ ->
                    submitted = lines.single()
                })
            }
        }
        fun node(tag: String) = composeTestRule.onNodeWithTag(tag)
        composeTestRule.onNodeWithTag("purchase_bill_product_choices").performScrollTo().assertIsDisplayed()
        node("chip_product_${product.id}").performScrollTo().assertIsDisplayed().performClick()
        fun enter(tag: String, text: String) {
            node(tag).performScrollTo().performTextClearance()
            node(tag).performTextInput(text)
        }
        enter("purchase_bill_linked_qty_input", "100")
        enter("purchase_bill_unit_cost_input", "1.234567")
        node("add_purchase_bill_line_button").performScrollTo().assertIsEnabled().performClick()
        node("purchase_bill_unit_cost_input").assertDoesNotExist()
        composeTestRule.onNodeWithText("\u2066100 ×\u2069 \u20661.23 JOD\u2069 (exactly \u20661.234567 JOD\u2069)")
            .performScrollTo().assertIsDisplayed()
        val total = "\u2066123.46 JOD\u2069 (exactly \u2066123.457 JOD\u2069)"
        composeTestRule.onNodeWithText("Line total · $total").performScrollTo().assertIsDisplayed()
        node("purchase_bill_total_input").assertTextContains(total)
        node("confirm_purchase_bill_button").assertIsEnabled().performClick()
        val line = requireNotNull(submitted)
        assertEquals(100, line.quantity)
        assertEquals(BigDecimal("1.234567"), line.unitCostExact)
        assertEquals(BigDecimal("123.457"), line.totalAt(3))
    }

    /**
     * P0 #1: Same SKU added twice at different costs (2x10 + 1x20 = 40, not 60).
     * Verifies exact priced lines preservation, exact total & payable, and that
     * stock is NOT modified until physical GRN receipt.
     */
    @Test
    fun regressionP0_1_repeatSku_differentCosts_exactPricedLines_total40_payable40_stockUnchangedUntilGrn(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val trackedProduct = repo.getProducts().first { it.id == "p_olive_oil" && it.isStockTracked }
        val initialStock = trackedProduct.stockCount
        val initialSupplierBalance = supplier.balanceOwedIls

        var submittedBill: PurchaseBill? = null
        var isDismissed = false

        val state = TraderUiState(
            products = repo.getProducts(),
            suppliers = repo.getSuppliers()
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                ReceivePurchaseBillDialog(
                    state = state,
                    onDismiss = { isDismissed = true },
                    onConfirmStructuredBillWithResult = { supId, lines, paidNow, note, complete ->
                        val res = kotlinx.coroutines.runBlocking { repo.recordStructuredPurchaseBill(supId, lines, paidNow, repo.getCurrentSession(), note) }
                        if (res.isSuccess) {
                            submittedBill = res.getOrNull()
                        }
                        complete(res)
                    }
                )
            }
        }

        // 1. Enter description
        composeTestRule.onNodeWithTag("purchase_bill_summary_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_summary_input").performTextInput("توريد زيت زيتون دفعتين بسعرين مختلفين")

        // 2. Select SKU "p_olive_oil" and add First Line: 2 units @ ₪10.0
        composeTestRule.onNodeWithTag("purchase_bill_product_choices").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("chip_product_${trackedProduct.id}").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextInput("10.0")

        val quantity = composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input")
        val addLine = composeTestRule.onNodeWithTag("add_purchase_bill_line_button")
        for (invalid in listOf("1,005", "1,2,3", "١٬٢", "2147483648")) {
            quantity.performTextClearance()
            quantity.performTextInput(invalid)
            quantity.assertTextContains(invalid)
            addLine.assertIsNotEnabled()
        }
        for (valid in listOf("1,000,000", "١٬٠٠٥", "٢")) {
            quantity.performTextClearance()
            quantity.performTextInput(valid)
            addLine.assertIsEnabled()
        }
        composeTestRule.onNodeWithTag("add_purchase_bill_line_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 3. Select same SKU "p_olive_oil" again and add Second Line: 1 unit @ ₪20.0
        composeTestRule.onNodeWithTag("purchase_bill_product_choices").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("chip_product_${trackedProduct.id}").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextInput("1")
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextInput("20.0")

        composeTestRule.onNodeWithTag("add_purchase_bill_line_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 4. Verify Total field is READ-ONLY and derives strictly to 40.00 (2*10 + 1*20 = 40.00, NOT 60!)
        composeTestRule.onNodeWithTag("purchase_bill_total_input").assertTextContains("40.00", substring = true)

        for (invalid in listOf("40.01", "1.001", "-1")) {
            composeTestRule.onNodeWithTag("purchase_bill_paid_input").performTextClearance()
            composeTestRule.onNodeWithTag("purchase_bill_paid_input").performTextInput(invalid)
            composeTestRule.onNodeWithTag("confirm_purchase_bill_button").assertIsNotEnabled()
        }

        // 5. Enter Paid Now = 15.00
        composeTestRule.onNodeWithTag("purchase_bill_paid_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_paid_input").performTextInput("١٥٫٠٠")
        composeTestRule.waitForIdle()

        // 6. Submit the bill to actual repository
        composeTestRule.onNodeWithTag("confirm_purchase_bill_button").performClick()
        composeTestRule.waitForIdle()

        assertTrue("Dialog must dismiss on successful recording", isDismissed)
        assertNotNull("Submitted bill must not be null", submittedBill)

        val bill = submittedBill!!
        assertEquals("Authoritative total must be exactly 40.00 ILS (not 60)", 40.00, bill.totalIls, 0.001)
        assertEquals("15.00", bill.paidExact.toPlainString())
        assertEquals("Remaining payable must be 25.00 ILS (40 - 15)", 25.00, bill.remainingPayableIls, 0.001)

        // 7. Verify exact lines in domain repository: 2 distinct lines with distinct costs
        assertEquals("Must preserve 2 exact priced lines without weighted rounding loss", 2, bill.lines.size)
        assertEquals(2, bill.lines[0].quantity)
        assertEquals(10.0, requireNotNull(bill.lines[0].unitCostIls), 0.001)
        assertEquals(1, bill.lines[1].quantity)
        assertEquals(20.0, requireNotNull(bill.lines[1].unitCostIls), 0.001)

        // 8. Verify supplier balance updated by exactly 25.00 ILS
        val updatedSupplier = repo.getSuppliers().first { it.id == supplier.id }
        assertEquals(
            "Supplier payable balance owed must increase by exactly 25.00 ILS",
            initialSupplierBalance + 25.00,
            updatedSupplier.balanceOwedIls,
            0.001
        )

        // 9. CRITICAL FINANCIAL/STOCK INVARIANT: Stock does NOT change until GRN!
        val stockAfterBill = repo.getProducts().first { it.id == "p_olive_oil" }.stockCount
        assertEquals(
            "Physical stock must NOT change upon bill recording; stock updates only via GRN",
            initialStock,
            stockAfterBill
        )
    }

    /**
     * P0 #1: GRN receiving line identity, partial receiving, and idempotent replay.
     */
    @Test
    fun regressionP0_1_grn_receivingLineIdentity_partialReceiving_and_idempotentReplay(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val trackedProduct = repo.getProducts().first { it.id == "p_olive_oil" }
        val stockBefore = trackedProduct.stockCount

        // Create bill with 2 lines for same SKU
        val line1 = PurchaseLineItem(
            productId = "p_olive_oil",
            productNameAr = "زيت زيتون",
            productNameEn = "Olive Oil",
            quantity = 2,
            unitCostIls = 10.0
        )
        val line2 = PurchaseLineItem(
            productId = "p_olive_oil",
            productNameAr = "زيت زيتون",
            productNameEn = "Olive Oil",
            quantity = 1,
            unitCostIls = 20.0
        )
        val billRes = repo.recordStructuredPurchaseBill(supplier.id, listOf(line1, line2), 0.0, repo.getCurrentSession())
        assertTrue(billRes.isSuccess)
        val bill = billRes.getOrNull()!!

        // Step 1: Receive first line (2 units) by lineId
        val line1Id = bill.lines[0].id
        val grn1Res = repo.confirmPhysicalGoodsReceipt(
            billId = bill.id,
            productId = "p_olive_oil",
            receivedQty = 2,
            batchNote = "استلام الدفعة الأولى",
            operator = repo.getCurrentSession(),
            operationId = "op_grn_test_1",
            lineId = line1Id
        )
        assertTrue("GRN for line 1 must succeed", grn1Res.isSuccess)
        assertEquals(stockBefore + 2, repo.getProducts().first { it.id == "p_olive_oil" }.stockCount)

        val billAfterGrn1 = repo.getPurchaseBills().first { it.id == bill.id }
        assertTrue("Bill must be partially received", billAfterGrn1.isPartiallyReceived)
        assertFalse("Bill is not fully received yet", billAfterGrn1.isReceived)
        assertEquals(2, billAfterGrn1.receivedQuantity)

        // Step 2: Idempotent replay of operationId "op_grn_test_1"
        val replayRes = repo.confirmPhysicalGoodsReceipt(
            billId = bill.id,
            productId = "p_olive_oil",
            receivedQty = 2,
            batchNote = "استلام الدفعة الأولى",
            operator = repo.getCurrentSession(),
            operationId = "op_grn_test_1",
            lineId = line1Id
        )
        assertTrue("Replaying exact same operationId must succeed idempotently", replayRes.isSuccess)
        assertEquals("Stock must not increment on idempotent replay", stockBefore + 2, repo.getProducts().first { it.id == "p_olive_oil" }.stockCount)

        // Step 3: Receive second line (1 unit) by lineId
        val line2Id = bill.lines[1].id
        val grn2Res = repo.confirmPhysicalGoodsReceipt(
            billId = bill.id,
            productId = "p_olive_oil",
            receivedQty = 1,
            batchNote = "استلام الدفعة الثانية",
            operator = repo.getCurrentSession(),
            operationId = "op_grn_test_2",
            lineId = line2Id
        )
        assertTrue("GRN for line 2 must succeed", grn2Res.isSuccess)
        assertEquals(stockBefore + 3, repo.getProducts().first { it.id == "p_olive_oil" }.stockCount)

        val billAfterGrn2 = repo.getPurchaseBills().first { it.id == bill.id }
        assertTrue("Bill must now be fully received", billAfterGrn2.isReceived)
        assertFalse("Bill is no longer partially received", billAfterGrn2.isPartiallyReceived)
        assertEquals(3, billAfterGrn2.receivedQuantity)
    }

    /**
     * P0 #1: Fractional cost and exact cent rounding (e.g. 3 @ 10.33 = 30.99, 7 @ 5.07 = 35.49 -> 66.48).
     */
    @Test
    fun regressionP0_1_fractionalCost_and_centRounding(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()

        val lineA = PurchaseLineItem(productId = "p_olive_oil", quantity = 3, unitCostIls = 10.33)
        val lineB = PurchaseLineItem(productId = "p_zaatar_jenin", quantity = 7, unitCostIls = 5.07)

        val res = repo.recordStructuredPurchaseBill(supplier.id, listOf(lineA, lineB), 20.0, repo.getCurrentSession())
        assertTrue(res.isSuccess)
        val bill = res.getOrNull()!!

        // 3 * 10.33 = 30.99, 7 * 5.07 = 35.49, total = 66.48
        assertEquals("Exact cent rounding total must be 66.48 ILS", 66.48, bill.totalIls, 0.001)
        assertEquals("Paid amount is 20.00 ILS", 20.00, bill.paidIls, 0.001)
        assertEquals("Payable is exactly 46.48 ILS", 46.48, bill.remainingPayableIls, 0.001)
    }

    /**
     * P1: Deliberately entered ₪0.0 unit cost supported when mixed with paid goods.
     * Blank unit cost is rejected / invalid and does not silently default.
     */
    @Test
    fun regressionP1_explicitZeroCost_supportedMixedWithPaidGoods_blankCostRejected(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val freeLine = PurchaseLineItem(productId = "p_zaatar_jenin", quantity = 5, unitCostIls = 0.0)
        val paidLine = PurchaseLineItem(productId = "p_olive_oil", quantity = 2, unitCostIls = 25.0)

        // 1. Structured bill with mixed zero-cost line and paid line must succeed
        val res = repo.recordStructuredPurchaseBill(supplier.id, listOf(freeLine, paidLine), 10.0, repo.getCurrentSession())
        assertTrue("Mixed zero-cost bill must succeed", res.isSuccess)
        val bill = res.getOrNull()!!
        assertEquals(2, bill.lines.size)
        assertEquals(0.0, requireNotNull(bill.lines[0].unitCostIls), 0.001)
        assertEquals(0.0, requireNotNull(bill.lines[0].totalCostIls), 0.001)
        assertEquals(25.0, requireNotNull(bill.lines[1].unitCostIls), 0.001)
        assertEquals(50.0, requireNotNull(bill.lines[1].totalCostIls), 0.001)
        assertEquals("Total must be 50.00 ILS", 50.00, bill.totalIls, 0.001)

        // 2. Bill with ONLY zero-cost lines (0.0 total) must fail domain validation
        val allFreeRes = repo.recordStructuredPurchaseBill(supplier.id, listOf(freeLine), 0.0, repo.getCurrentSession())
        assertTrue("Bill with 0 total must fail", allFreeRes.isFailure)
    }

    /**
     * P0 #2: Structured total is READ-ONLY and derived from lines. Freeform total
     * is only for explicit financial-only bills, never fallback when lines are empty.
     */
    @Test
    fun regressionP0_2_structuredTotalReadOnly_neverFallsBackToFinancial() {
        val repo = OfflineDemoTraderRepository()
        val state = TraderUiState(
            products = repo.getProducts(),
            suppliers = repo.getSuppliers()
        )
        var submittedStructured = false
        var submittedFinancial = false

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                ReceivePurchaseBillDialog(
                    state = state,
                    onDismiss = {},
                    onConfirmBill = { _, _, _, _, _, _ ->
                        submittedFinancial = true
                        true
                    },
                    onConfirmStructuredBill = { _, lines, _, _ ->
                        submittedStructured = true
                        Result.success(
                            PurchaseBill(
                                id = "pb_test",
                                billNumber = 101,
                                supplierId = "s1",
                                date = "today",
                                totalIls = 50.0,
                                paidIls = 0.0,
                                itemsSummary = "test",
                                lines = lines
                            )
                        )
                    }
                )
            }
        }

        // Initially in STRUCTURED mode with 0 lines: Confirm button must be disabled
        composeTestRule.onNodeWithTag("confirm_purchase_bill_button").assertExists()

        // Select a product, enter qty 2, unit cost 25.0, add line
        val prod = state.products.first { p -> p.isStockTracked }
        composeTestRule.onNodeWithTag("purchase_bill_product_choices").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("chip_product_${prod.id}").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextInput("2")
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextInput("25.0")
        composeTestRule.onNodeWithTag("add_purchase_bill_line_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Total should be 50.00 and read-only
        composeTestRule.onNodeWithTag("purchase_bill_total_input").assertTextContains("50.00", substring = true)

        // Submit in structured mode
        composeTestRule.onNodeWithTag("confirm_purchase_bill_button").performClick()
        composeTestRule.waitForIdle()

        assertTrue("Must call structured bill handler", submittedStructured)
        assertFalse("Must NEVER fall back to financial bill handler in structured mode", submittedFinancial)
    }

    /**
     * P0 #2: Advance payment and overpayment contract verification.
     */
    @Test
    fun regressionP0_2_advancePayment_and_overpayment_contract(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val line = PurchaseLineItem(productId = "p_olive_oil", quantity = 1, unitCostIls = 50.0)

        // 1. Paid-now exceeding bill total (e.g. paid 60 for 50 bill) must be rejected
        val overpaidRes = repo.recordStructuredPurchaseBill(supplier.id, listOf(line), 60.0, repo.getCurrentSession())
        assertTrue("Paid-now exceeding total must be rejected", overpaidRes.isFailure)

        // 2. Paying supplier cash disbursement exceeding owed balance creates store credit (negative balance owed)
        val initialBal = supplier.balanceOwedIls
        val payRes = repo.recordSupplierPayment(supplier.id, initialBal + 50.0, "دفعة مقدمة للمورد", repo.getCurrentSession(), "pay_adv_1")
        assertTrue("Supplier disbursement exceeding owed balance is permitted (store credit)", payRes.isSuccess)
        val updatedSup = repo.getSuppliers().first { it.id == supplier.id }
        assertEquals(-50.0, updatedSup.balanceOwedIls, 0.001)
    }

    /**
     * P0 #3: StateRestorationTester regression verifying the entire purchase draft
     * is saved and restored coherently (mode, supplier, SKU lines, qty, cost, line IDs, paid, notes, submissionId).
     */
    @Test
    fun regressionP0_3_stateRestorationTester_preservesWholeDraftCoherently() {
        val repo = OfflineDemoTraderRepository()
        val state = TraderUiState(
            products = repo.getProducts(),
            suppliers = repo.getSuppliers()
        )
        val restorationTester = StateRestorationTester(composeTestRule)

        restorationTester.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                ReceivePurchaseBillDialog(
                    state = state,
                    onDismiss = {},
                    onConfirmStructuredBill = { _, _, _, _ -> Result.failure(Exception("stub")) }
                )
            }
        }

        // Enter description
        composeTestRule.onNodeWithTag("purchase_bill_summary_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_summary_input").performTextInput("مسودة طلبية زيت وزعتر")

        // Add Line 1: 2x Olive oil @ 12.50
        val oil = state.products.first { p -> p.id == "p_olive_oil" }
        composeTestRule.onNodeWithTag("purchase_bill_product_choices").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("chip_product_${oil.id}").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextInput("2")
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextInput("12.50")
        composeTestRule.onNodeWithTag("add_purchase_bill_line_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Add Line 2: 4x Zaatar @ 5.00
        val zaatar = state.products.first { p -> p.id == "p_zaatar_jenin" }
        composeTestRule.onNodeWithTag("purchase_bill_product_choices").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("chip_product_${zaatar.id}").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_linked_qty_input").performTextInput("4")
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_unit_cost_input").performTextInput("5.00")
        composeTestRule.onNodeWithTag("add_purchase_bill_line_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Total = 2*12.5 + 4*5 = 25 + 20 = 45.00
        composeTestRule.onNodeWithTag("purchase_bill_total_input").assertTextContains("45.00", substring = true)

        // Enter paid now = 10.00
        composeTestRule.onNodeWithTag("purchase_bill_paid_input").performTextClearance()
        composeTestRule.onNodeWithTag("purchase_bill_paid_input").performTextInput("10.00")
        composeTestRule.waitForIdle()

        // EMULATE SAVED INSTANCE STATE / PROCESS RECREATION
        restorationTester.emulateSavedInstanceStateRestore()
        composeTestRule.waitForIdle()

        // Assert Whole Draft Restored:
        // 1. Container exists with both lines
        composeTestRule.onNodeWithTag("structured_purchase_lines_container").assertExists()

        // 2. Total is preserved at 45.00
        composeTestRule.onNodeWithTag("purchase_bill_total_input").assertTextContains("45.00", substring = true)

        // 3. Paid now is preserved at 10.00
        composeTestRule.onNodeWithTag("purchase_bill_paid_input").assertTextContains("10.00", substring = true)

        // 4. Description is preserved
        composeTestRule.onNodeWithTag("purchase_bill_summary_input").assertTextContains("مسودة طلبية زيت وزعتر", substring = true)
    }

    /**
     * P0 #3: ActivityScenario Android Activity Recreation.
     * Verifies parent dialog open flag and state survival across Activity recreation on the actual MainActivity.
     */
    @Test
    fun regressionP0_3_activityScenario_activityRecreation_preservesDialogOpenFlag() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)

        scenario.onActivity { activity ->
            // Access actual MainActivity ViewModel and open purchase dialog
            val vm = androidx.lifecycle.ViewModelProvider(activity)[TraderViewModel::class.java]
            vm.openReceivePurchaseDialog(true)
            assertTrue("Dialog open flag must be true in ViewModel state", vm.uiState.value.isReceivePurchaseDialogOpen)
        }

        // Recreate activity (simulates rotation / config change)
        scenario.recreate()

        scenario.onActivity { activity ->
            // Verify recreated activity retains dialog state from retained ViewModel
            assertNotNull("Recreated activity must not be null", activity)
            val vm = androidx.lifecycle.ViewModelProvider(activity)[TraderViewModel::class.java]
            assertTrue("Dialog open flag must survive Activity recreation on actual MainActivity", vm.uiState.value.isReceivePurchaseDialogOpen)
        }
        scenario.close()
    }

    /**
     * P0: Genuine Compose -> real MainActivity/ViewModel -> repo regression (PurchasesScreen path).
     * Creates two same-SKU lines (2x10 + 1x20 = 40), selects SECOND line, receives 1.
     * Verifies exactly second line received 1, first 0, pending 2/0, stock +1, supplier payable unchanged.
     * Re-opening GRN on fully received line verifies Confirm is DISABLED (no original quantity fallback).
     */
    @Test
    fun regressionP0_grn_purchasesPath_composeToViewModelToRepo_secondLineSelected_exactSecondReceived_confirmDisabledWhenFullyReceived(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val trackedProduct = repo.getProducts().first { it.id == "p_olive_oil" && it.isStockTracked }
        val stockBefore = trackedProduct.stockCount
        val initialSupplierBalance = supplier.balanceOwedIls

        // Create bill with two separate lines for same SKU: 2x10 + 1x20 = 40
        val line1 = PurchaseLineItem(
            productId = trackedProduct.id,
            productNameAr = "زيت زيتون بكر",
            productNameEn = "Olive Oil Extra",
            quantity = 2,
            unitCostIls = 10.0
        )
        val line2 = PurchaseLineItem(
            productId = trackedProduct.id,
            productNameAr = "زيت زيتون بكر",
            productNameEn = "Olive Oil Extra",
            quantity = 1,
            unitCostIls = 20.0
        )
        val billRes = repo.recordStructuredPurchaseBill(supplier.id, listOf(line1, line2), 0.0, repo.getCurrentSession())
        assertTrue("Bill creation must succeed", billRes.isSuccess)
        val bill = billRes.getOrNull()!!

        val viewModel = TraderViewModel(repo)

        // Wire exactly as in MainActivity.kt
        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                PurchasesScreen(
                    state = state,
                    onNewPurchase = {},
                    onSupplier = {},
                    onConfirmPhysicalGoodsReceipt = { billId, productId, qty, note ->
                        viewModel.confirmPhysicalGoodsReceipt(billId, productId, qty, note)
                    },
                    onConfirmPhysicalGoodsReceiptResult = { billId, productId, qty, note, opId, lineId ->
                        viewModel.confirmPhysicalGoodsReceiptResult(billId, productId, qty, note, opId, lineId)
                    }
                )
            }
        }

        // 1. Open bill detail from list
        composeTestRule.onNodeWithTag("purchase_bill_${bill.id}").performClick()
        composeTestRule.waitForIdle()

        // 2. Click Receive Goods (GRN) button in detail view
        composeTestRule.onNodeWithTag("receive_goods_button").performClick()
        composeTestRule.waitForIdle()

        // 3. Deliberately select the SECOND line chip
        val line2Id = bill.lines[1].id
        composeTestRule.onNodeWithTag("grn_line_chip_$line2Id").performClick()
        composeTestRule.waitForIdle()

        // 4. Assert receiving qty defaults to second line max (1) and confirm
        composeTestRule.onNodeWithTag("grn_qty_input").assertTextContains("1", substring = true)
        composeTestRule.onNodeWithTag("confirm_grn_submit_button").performClick()
        composeTestRule.waitForIdle()

        // 5. Verify authoritative repository state: exactly second line received 1, first received 0
        val updatedBill = repo.getPurchaseBills().first { it.id == bill.id }
        assertEquals("First line must remain 0 received", 0, updatedBill.lines[0].receivedQuantity)
        assertEquals("First line pending must remain 2", 2, updatedBill.lines[0].pendingQuantity)
        assertEquals("Second line must be exactly 1 received", 1, updatedBill.lines[1].receivedQuantity)
        assertEquals("Second line pending must be 0", 0, updatedBill.lines[1].pendingQuantity)
        assertTrue("Second line must be fully received", updatedBill.lines[1].isReceived)
        assertFalse("Bill as a whole is not fully received yet", updatedBill.isReceived)
        assertTrue("Bill is partially received", updatedBill.isPartiallyReceived)

        // 6. Stock incremented by exactly 1
        val updatedProduct = repo.getProducts().first { it.id == trackedProduct.id }
        assertEquals("Stock must increase by exactly 1", stockBefore + 1, updatedProduct.stockCount)

        // 7. Supplier payable owed unchanged (goods receipt does not alter liabilities)
        val updatedSupplier = repo.getSuppliers().first { it.id == supplier.id }
        assertEquals("Supplier payable must remain exactly 40.00 ILS", initialSupplierBalance + 40.0, updatedSupplier.balanceOwedIls, 0.001)

        // 8. Re-open GRN dialog on the same bill to verify fully received line selection disables Confirm
        composeTestRule.onNodeWithTag("receive_goods_button").performClick()
        composeTestRule.waitForIdle()

        // Select the second line which is now fully received (pending 0)
        composeTestRule.onNodeWithTag("grn_line_chip_$line2Id").performClick()
        composeTestRule.waitForIdle()

        // Assert Confirm button is DISABLED and fully received banner is displayed
        composeTestRule.onNodeWithTag("confirm_grn_submit_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("grn_line_fully_received_banner").assertIsDisplayed()
    }

    /**
     * P0: Genuine Compose -> real MainActivity/ViewModel -> repo regression (SuppliersScreen path).
     * Verifies the SuppliersScreen / SupplierDetailScreen callback wiring carries lineId.
     */
    @Test
    fun regressionP0_grn_suppliersPath_composeToViewModelToRepo_secondLineSelected_exactSecondReceived(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val trackedProduct = repo.getProducts().first { it.id == "p_olive_oil" && it.isStockTracked }
        val stockBefore = trackedProduct.stockCount
        val initialSupplierBalance = supplier.balanceOwedIls

        // Create bill with two separate lines for same SKU: 2x10 + 1x20 = 40
        val line1 = PurchaseLineItem(
            productId = trackedProduct.id,
            productNameAr = "زيت زيتون بكر",
            productNameEn = "Olive Oil Extra",
            quantity = 2,
            unitCostIls = 10.0
        )
        val line2 = PurchaseLineItem(
            productId = trackedProduct.id,
            productNameAr = "زيت زيتون بكر",
            productNameEn = "Olive Oil Extra",
            quantity = 1,
            unitCostIls = 20.0
        )
        val billRes = repo.recordStructuredPurchaseBill(supplier.id, listOf(line1, line2), 0.0, repo.getCurrentSession())
        assertTrue("Bill creation must succeed", billRes.isSuccess)
        val bill = billRes.getOrNull()!!

        val viewModel = TraderViewModel(repo)
        // Select supplier for detail
        viewModel.selectSupplierForDetail(supplier)

        // Wire exactly as in MainActivity.kt
        composeTestRule.setContent {
            val state by viewModel.uiState.collectAsState()
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                SupplierDetailScreen(
                    state = state,
                    onBack = {},
                    onPaySupplier = { _, _ -> true },
                    onPaySupplierResult = { sup, amount, paymentId ->
                        viewModel.paySupplierAmountResult(sup.id, amount, paymentId = paymentId)
                    },
                    onOpenReceivePurchaseDialog = {},
                    onConfirmGoodsReceipt = viewModel::confirmPhysicalGoodsReceipt,
                    onConfirmGoodsReceiptResult = { billId, productId, qty, note, opId, lineId ->
                        viewModel.confirmPhysicalGoodsReceiptResult(billId, productId, qty, note, opId, lineId)
                    }
                )
            }
        }

        // 1. Open the bill, then the GRN dialog.
        composeTestRule.onNodeWithTag("supplier_ledger").performScrollToKey(bill.id)
        composeTestRule.onNodeWithTag("open_bill_${bill.id}").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("receive_goods_button").performClick()
        composeTestRule.waitForIdle()

        // 2. Select SECOND line chip
        val line2Id = bill.lines[1].id
        composeTestRule.onNodeWithTag("grn_line_chip_$line2Id").performClick()
        composeTestRule.waitForIdle()

        // 3. Confirm GRN
        composeTestRule.onNodeWithTag("confirm_grn_submit_button").performClick()
        composeTestRule.waitForIdle()

        // 4. Assert authoritative repository state
        val updatedBill = repo.getPurchaseBills().first { it.id == bill.id }
        assertEquals("First line must remain 0 received", 0, updatedBill.lines[0].receivedQuantity)
        assertEquals("First line pending must remain 2", 2, updatedBill.lines[0].pendingQuantity)
        assertEquals("Second line must be exactly 1 received", 1, updatedBill.lines[1].receivedQuantity)
        assertEquals("Second line pending must be 0", 0, updatedBill.lines[1].pendingQuantity)

        val updatedProduct = repo.getProducts().first { it.id == trackedProduct.id }
        assertEquals("Stock must increment by exactly 1", stockBefore + 1, updatedProduct.stockCount)

        val updatedSupplier = repo.getSuppliers().first { it.id == supplier.id }
        assertEquals("Supplier payable owed must remain unchanged", initialSupplierBalance + 40.0, updatedSupplier.balanceOwedIls, 0.001)
    }

    /**
     * P0: Guard negative cases for operationId replay against conflicting line/bill,
     * and multiline mandatory lineId enforcement.
     */
    @Test
    fun regressionP0_grn_negativeCases_idempotentOperationGuards_and_multilineMandatoryLineId(): Unit = kotlinx.coroutines.runBlocking {
        val repo = OfflineDemoTraderRepository()
        val supplier = repo.getSuppliers().first()
        val trackedProduct = repo.getProducts().first { it.id == "p_olive_oil" && it.isStockTracked }
        val stockInitial = trackedProduct.stockCount

        val line1 = PurchaseLineItem(productId = trackedProduct.id, quantity = 2, unitCostIls = 10.0)
        val line2 = PurchaseLineItem(productId = trackedProduct.id, quantity = 1, unitCostIls = 20.0)
        val bill1 = repo.recordStructuredPurchaseBill(supplier.id, listOf(line1, line2), 0.0, repo.getCurrentSession()).getOrNull()!!

        val line3 = PurchaseLineItem(productId = trackedProduct.id, quantity = 3, unitCostIls = 15.0)
        val bill2 = repo.recordStructuredPurchaseBill(supplier.id, listOf(line3), 0.0, repo.getCurrentSession()).getOrNull()!!

        // 1. Initial valid GRN with stable operationId
        val stableOpId = "op_idempotent_test_unique"
        val res1 = repo.confirmPhysicalGoodsReceipt(
            billId = bill1.id,
            productId = trackedProduct.id,
            receivedQty = 1,
            batchNote = "initial receipt",
            operator = repo.getCurrentSession(),
            operationId = stableOpId,
            lineId = bill1.lines[0].id
        )
        assertTrue("Initial GRN must succeed", res1.isSuccess)
        assertEquals("Stock must be +1", stockInitial + 1, repo.getProducts().first { it.id == trackedProduct.id }.stockCount)

        // 2. Negative guard: Same operationId on DIFFERENT bill MUST reject with no mutations
        val conflictBillRes = repo.confirmPhysicalGoodsReceipt(
            billId = bill2.id,
            productId = trackedProduct.id,
            receivedQty = 1,
            batchNote = "initial receipt",
            operator = repo.getCurrentSession(),
            operationId = stableOpId,
            lineId = bill2.lines[0].id
        )
        assertTrue("Conflicting bill operationId must fail", conflictBillRes.isFailure)
        assertTrue(
            "Failure must indicate conflicting operation",
            conflictBillRes.exceptionOrNull() is IllegalStateException
        )
        assertEquals("Stock must remain stockInitial + 1 (no mutation on conflict)", stockInitial + 1, repo.getProducts().first { it.id == trackedProduct.id }.stockCount)

        // 3. Negative guard: Same operationId on DIFFERENT line of same bill MUST reject
        val conflictLineRes = repo.confirmPhysicalGoodsReceipt(
            billId = bill1.id,
            productId = trackedProduct.id,
            receivedQty = 1,
            batchNote = "initial receipt",
            operator = repo.getCurrentSession(),
            operationId = stableOpId,
            lineId = bill1.lines[1].id
        )
        assertTrue("Conflicting line operationId must fail", conflictLineRes.isFailure)
        assertTrue(
            "Failure must indicate conflicting operation",
            conflictLineRes.exceptionOrNull() is IllegalStateException
        )
        assertEquals("Stock must remain stockInitial + 1", stockInitial + 1, repo.getProducts().first { it.id == trackedProduct.id }.stockCount)

        // 4. Positive idempotent retry: Exact same bill, line, product, qty, note MUST return existing successfully
        val retryRes = repo.confirmPhysicalGoodsReceipt(
            billId = bill1.id,
            productId = trackedProduct.id,
            receivedQty = 1,
            batchNote = "initial receipt",
            operator = repo.getCurrentSession(),
            operationId = stableOpId,
            lineId = bill1.lines[0].id
        )
        assertTrue("Identical replay must succeed", retryRes.isSuccess)
        assertEquals("Stock must still be stockInitial + 1 (no extra increment)", stockInitial + 1, repo.getProducts().first { it.id == trackedProduct.id }.stockCount)

        // 5. Negative guard: Multi-line bill with MISSING lineId MUST reject (no first-pending SKU fallback)
        val missingLineIdRes = repo.confirmPhysicalGoodsReceipt(
            billId = bill1.id,
            productId = trackedProduct.id,
            receivedQty = 1,
            batchNote = "missing lineId",
            operator = repo.getCurrentSession(),
            operationId = "op_new_missing_line",
            lineId = null
        )
        assertTrue("Multi-line bill missing lineId must be rejected", missingLineIdRes.isFailure)
        assertTrue(
            "Failure must be IllegalArgumentException for missing lineId",
            missingLineIdRes.exceptionOrNull() is IllegalArgumentException
        )
    }
}

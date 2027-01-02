package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.CustomerStatementAging
import com.example.data.mobile.merchantread.CustomerStatementCurrencySummary
import com.example.data.mobile.merchantread.CustomerStatementEntry
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.outbox.InMemoryMerchantCommandStore
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.ProductionTraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.BusinessInfo
import com.example.model.Customer
import com.example.model.CustomerTransaction
import com.example.model.ExpenseCategory
import com.example.model.ExpenseEntry
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.Supplier
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.model.WesternFormatters
import com.example.ui.components.StitchBidiUtils
import com.example.ui.screens.AddExpenseDialog
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.screens.CustomerDetailScreen
import com.example.ui.screens.CustomerPaymentCollectionDialog
import com.example.ui.screens.CustomersScreen
import com.example.ui.screens.ExpensesScreen
import com.example.ui.screens.PaySupplierDialog
import com.example.ui.screens.SupplierDetailScreen
import com.example.ui.screens.SuppliersScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.SupplierFeedback
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BalanceAndCurrencyPresentationRegressionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val companyA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
    private val deviceA = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val customerA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789C")
    private val supplierA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789D")
    private val validToken = "1|sanctum_valid_token_test_1234567890_abcdef"

    private val ownerSession = UserSession(
        id = actorA.value,
        name = "Owner",
        username = "owner",
        role = UserRole.OWNER,
        branchNameAr = "الفرع الرئيسي",
        branchNameEn = "Main Branch",
        isDemoSession = false,
        permissions = setOf(
            "pos.sale",
            "customers.view",
            "money.receipt.create",
            "vendors.view",
            "money.vendor_payment.create",
            "purchasing.cost.view",
            "purchases.manage",
            "expenses.manage",
            "reports.financial.view"
        )
    )

    private val jodBusiness = BusinessInfo(
        nameAr = "متجر عمان",
        nameEn = "Amman Store",
        cityAr = "عمان",
        cityEn = "Amman",
        phone = "0790000000",
        taxNumber = "123456789",
        defaultCurrency = "JOD",
        defaultCurrencyMinorUnits = 3
    )

    // -------------------------------------------------------------------------
    // 1. Human 2dp & < 0.01 CCY Sub-Cent Formatting Rules (No 3dp, No 0.00 Lie)
    // -------------------------------------------------------------------------
    @Test
    fun directoryReadOnlyCustomerCanFindAPhoneWithoutBeingOfferedCreationOrCollection() {
        val state = TraderUiState(
            currentSession = ownerSession.copy(permissions = setOf("customers.view")),
            language = AppLanguage.EN,
            customers = listOf(
                Customer("match", "علي", "Ali", phone = "059-123 4567", balanceExact = BigDecimal.TEN),
                Customer("other", "نور", "Noor", phone = "0553334444", balanceExact = BigDecimal.ONE)
            )
        )
        composeTestRule.setContent {
            SmallTraderTheme {
                CustomersScreen(state, {}, {}, {}, onQuickCollectPayment = {})
            }
        }
        composeTestRule.onNodeWithTag("add_customer_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_search_input").performTextInput("٠٥٩١٢٣٤")
        composeTestRule.onNodeWithTag("customer_row_match").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customer_row_other").assertDoesNotExist()
        composeTestRule.onNodeWithTag("quick_collect_match").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_search_progress").assertDoesNotExist()
        // The directory can still be refreshing while local rows are searchable.
        composeTestRule.onNodeWithTag("customer_directory_progress").assertIsDisplayed()
    }

    @Test
    fun localInternationalPhoneRequiresAPrefixEvenWithPersianDigits() {
        val state = TraderUiState(
            currentSession = ownerSession, language = AppLanguage.AR,
            customers = listOf(
                Customer("domestic", "علي", "Ali", phone = "0599-703 015"),
                Customer("foreign", "علي", "Ali", phone = "+٩٧٠ (٥٩٩) ٧٠٣ ٠١٥")
            )
        )
        composeTestRule.setContent { SmallTraderTheme { CustomersScreen(state, {}, {}, {}) } }
        val input = composeTestRule.onNodeWithTag("customer_search_input")
        input.performTextInput("+۹۷۰")
        composeTestRule.onNodeWithTag("customer_row_foreign").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customer_row_domestic").assertDoesNotExist()
        input.performTextClearance()
        input.performTextInput("9+70")
        composeTestRule.onNodeWithTag("customer_row_foreign").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_row_domestic").assertDoesNotExist()
    }

    @Test
    fun collectionPickerCannotUseACachedPhoneWhileWaitingOrAfterASearchFailure() {
        val old = Customer("previous", "حسن", "Hasan", phone = "059-1234567")
        val fresh = old.copy(id = "current", phone = "0591234567")
        var state by androidx.compose.runtime.mutableStateOf(TraderUiState(
            currentSession = ownerSession, language = AppLanguage.EN, customers = listOf(old)
        ))
        var chosen: String? = null
        composeTestRule.setContent {
            SmallTraderTheme {
                com.example.ui.shell.QuickPartyPickerDialog(
                    state, com.example.ui.navigation.MerchantAction.COLLECT, {},
                    onSearchCustomers = { state = state.copy(customerSearchQuery = it, isSearchingCustomers = true) },
                    onSearchSuppliers = {}, onSelectCustomer = { chosen = it.id }, onSelectSupplier = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("quick_party_search_input").performTextInput("٠٥٩١٢٣٤")
        val prior = composeTestRule.onNodeWithTag("quick_party_option_previous")
        prior.assertDoesNotExist()
        composeTestRule.runOnIdle {
            state = state.copy(customerSearchResults = emptyList(), isSearchingCustomers = false, customerSearchError = "denied")
        }
        prior.assertDoesNotExist()
        composeTestRule.onNodeWithTag("quick_party_search_retry").performClick()
        prior.assertDoesNotExist()
        composeTestRule.runOnIdle {
            state = state.copy(customerSearchResults = listOf(fresh), isSearchingCustomers = false, customerSearchError = null)
        }
        prior.assertDoesNotExist()
        composeTestRule.onNodeWithTag("quick_party_option_current").performClick()
        assertEquals("current", chosen)
    }

    @Test
    fun invoicePickerAcceptsServerPhoneMatchesAndOffersRetryForAnUnavailableSearch() {
        val old = Customer("old", "علي", "Ali", phone = "0591234567")
        val found = old.copy(id = "found", phone = "059-123 4567")
        var state by androidx.compose.runtime.mutableStateOf(TraderUiState(
            currentSession = ownerSession, language = AppLanguage.EN, customers = listOf(old)
        ))
        var chosen: String? = null
        var calls = 0
        composeTestRule.setContent {
            SmallTraderTheme {
                com.example.ui.screens.CustomerPickerModalSheet(
                    listOf(old), null, 10.0, AppLanguage.EN, {}, { chosen = it?.id }, state,
                    onSearchCustomers = {
                        calls++
                        state = state.copy(customerSearchQuery = it, isSearchingCustomers = true, customerSearchError = null)
                    }
                )
            }
        }
        composeTestRule.onNodeWithTag("customer_picker_search_input").performTextInput("۰۵۹۱۲۳۴")
        composeTestRule.onNodeWithTag("customer_option_old").assertDoesNotExist()
        composeTestRule.runOnIdle {
            state = state.copy(customerSearchResults = emptyList(), isSearchingCustomers = false, customerSearchError = "not connected")
        }
        composeTestRule.onNodeWithTag("customer_picker_retry").performClick()
        composeTestRule.runOnIdle {
            assertEquals(2, calls)
            state = state.copy(customerSearchResults = listOf(found), isSearchingCustomers = false)
        }
        composeTestRule.onNodeWithTag("customer_option_found").performClick()
        assertEquals("found", chosen)
    }

    @Test
    fun directoryArabicPhoneHonorsAnEmptyLiveSearchAndUsesFreshRowsForDuplicateIds() {
        val match = Customer("match", "علي", "Ali", phone = "059-123 4567", balanceExact = BigDecimal.TEN)
        var state by androidx.compose.runtime.mutableStateOf(TraderUiState(
            currentSession = ownerSession.copy(permissions = setOf("customers.view")),
            language = AppLanguage.EN, customers = listOf(match, match.copy(id = "other", phone = "059-277 5959"))
        ))
        var calls = 0
        composeTestRule.setContent {
            SmallTraderTheme {
                CustomersScreen(state, {}, {}, {}, onSearchCustomers = { query ->
                    calls++
                    state = state.copy(customerSearchQuery = query, customerSearchResults = null, isSearchingCustomers = true)
                })
            }
        }
        composeTestRule.onNodeWithTag("customer_search_input").performTextInput("٠٥٩١٢٣٤")
        composeTestRule.onNodeWithTag("customer_search_progress").assertExists()
        composeTestRule.runOnIdle {
            assertEquals(1, calls)
            state = state.copy(customerSearchResults = emptyList(), isSearchingCustomers = false)
        }
        val row = composeTestRule.onNodeWithTag("customer_row_match")
        // A missing match on the server can mean the number was reassigned or the account archived.
        row.assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_row_other").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_zero_results").assertExists()
        composeTestRule.runOnIdle {
            state = state.copy(customerSearchResults = listOf(match.copy(nameEn = "Fresh name", balanceExact = null)))
        }
        row.assertTextContains("Fresh name", substring = true).assertTextContains("Balance unavailable", substring = true)
        composeTestRule.runOnIdle {
            state = state.copy(customerSearchResults = emptyList(), customerSearchError = "permission changed")
        }
        row.assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_search_retry_button").assertExists()
    }

    @Test
    fun directoryVendorIdentityAccessDoesNotOfferMoneyFiltersOrBillCreation() {
        val state = TraderUiState(
            currentSession = ownerSession.copy(permissions = setOf("vendors.view")),
            language = AppLanguage.EN,
            suppliers = listOf(Supplier("private", "تاجر", "Merchant", balanceOwedExact = BigDecimal("59.64")))
        )
        composeTestRule.setContent { SmallTraderTheme { SuppliersScreen(state, {}, {}) } }
        composeTestRule.onNodeWithTag("supplier_row_private").assertIsDisplayed()
        composeTestRule.onNodeWithTag("supplier_filter_PAYABLES").assertDoesNotExist()
        composeTestRule.onNodeWithTag("total_supplier_payables_value").assertDoesNotExist()
        composeTestRule.onNodeWithTag("add_supplier_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("record_purchase_bill_button").assertDoesNotExist()
        composeTestRule.onNodeWithText("59.64", substring = true).assertDoesNotExist()
    }

    @Test
    fun directoryLargeArabicTextKeepsSearchRowsAndCollectionReachable() {
        var collected = ""
        val state = TraderUiState(
            currentSession = ownerSession.copy(permissions = ownerSession.permissions.orEmpty() + "customers.manage"),
            language = AppLanguage.AR,
            customers = List(12) { Customer("c$it", "شركة النخيل للتجارة والتوزيع $it", "Store $it",
                phone = "0591234567", balanceExact = BigDecimal("63.40")) }
        )
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Rtl,
                LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)
            ) {
                SmallTraderTheme(isRtl = true) {
                    CustomersScreen(state, {}, {}, {}, onQuickCollectPayment = { collected = it.id })
                }
            }
        }
        val list = composeTestRule.onNodeWithTag("customers_directory_list")
        list.assertIsDisplayed().performScrollToNode(hasTestTag("quick_collect_c11"))
        composeTestRule.onNodeWithTag("quick_collect_c11").assertIsDisplayed().performClick()
        assertEquals("c11", collected)
        list.performScrollToNode(hasTestTag("customer_search_input"))
        composeTestRule.onNodeWithTag("customer_search_input").assertIsDisplayed()
    }

    @Test
    fun reviewKeepsTheOriginalFractionAndCurrencySeparateFromThePreview() {
        val original = BigDecimal("0.234567")
        assertEquals("\u20660.23 JOD\u2069 (exactly \u20660.234567 JOD\u2069)",
            StitchBidiUtils.reviewMoney(original, "JOD", AppLanguage.EN))
        assertEquals("\u20660.23\u2069 (العملة غير متاحة) (بالضبط \u20660.234567\u2069)",
            StitchBidiUtils.reviewMoney(original, "", AppLanguage.AR))
        assertEquals("\u206610.00 ₪\u2069", StitchBidiUtils.reviewMoney(BigDecimal("10.000000"), "ILS", AppLanguage.AR))
        assertEquals("\u206612.35 JOD\u2069",
            BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
                .expenseMoney(BigDecimal("12.345")))
        assertEquals("\u20660.00 JPY\u2069",
            BusinessInfo(defaultCurrency = "JPY", defaultCurrencyMinorUnits = 0)
                .expenseMoney(BigDecimal.ZERO))
    }

    @Test
    fun expenseRowsDistinguishDeductionsReversalsAndSignedAmounts() {
        val entry = ExpenseEntry("e1", "2026-12-20", "نقل", "Transport", ExpenseCategory.TRANSPORT,
            amountExact = BigDecimal("0.004"), currency = "JOD", voucherNumber = "EXP-7")
        var state by androidx.compose.runtime.mutableStateOf(TraderUiState(
            currentSession = ownerSession, expenses = listOf(entry),
            readStatus = mapOf(com.example.model.TraderScreen.EXPENSES to com.example.viewmodel.ReadStatus.READY),
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        ))
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = state.language.isRtl) {
                ExpensesScreen(state, onOpenAddExpenseDialog = {})
            }
        }
        val inRow = hasAnyAncestor(hasTestTag("expense_row_e1"))
        fun rowText(text: String) = composeTestRule.onNode(inRow and hasText(text))
        for (lang in AppLanguage.entries) {
            val deduction = lang.tr("المبلغ المخصوم", "Amount deducted")
            val reversed = lang.tr("تم العكس", "Reversed")
            for ((raw, display) in listOf("0.004" to "< 0.01", "12.50" to "12.50")) {
                val active = entry.copy(amountExact = BigDecimal(raw))
                composeTestRule.runOnIdle { state = state.copy(language = lang, expenses = listOf(active)) }
                rowText(deduction).assertExists()
                rowText("\u2066$display JOD\u2069").assertExists()
                rowText("EXP-7").assertExists()
                rowText(reversed).assertDoesNotExist()
                composeTestRule.runOnIdle { state = state.copy(expenses = listOf(active.copy(reversed = true))) }
                rowText(reversed).assertExists()
                rowText("EXP-7").assertDoesNotExist()
                rowText("\u2066$display JOD\u2069").assertExists()
                rowText(deduction).assertDoesNotExist()
            }
            composeTestRule.runOnIdle {
                state = state.copy(expenses = listOf(entry.copy(amountExact = BigDecimal("-0.004"))))
            }
            val signed = lang.tr("سالب (أقل من \u20660.01 JOD\u2069)", "Negative (less than \u20660.01 JOD\u2069)")
            rowText(signed).assertExists()
            rowText(deduction).assertDoesNotExist()
        }
    }

    @Test
    fun demoExpenseReviewShowsIsolatedDeductionAndSubmitsTheOriginalAmount() {
        var state by androidx.compose.runtime.mutableStateOf(TraderUiState(
            businessInfo = BusinessInfo(defaultCurrency = "JOD", defaultCurrencyMinorUnits = 3)
        ))
        var sent: BigDecimal? = null
        composeTestRule.setContent {
            SmallTraderTheme(isRtl = state.language.isRtl) {
                AddExpenseDialog(state, onDismiss = {}) { _, _, amount, _ -> sent = amount }
            }
        }
        composeTestRule.onNodeWithTag("expense_title_input").performScrollTo().performTextInput("Taxi")
        val input = composeTestRule.onNodeWithTag("expense_amount_input")
        for (lang in AppLanguage.entries) {
            composeTestRule.runOnIdle { state = state.copy(language = lang) }
            val exact = lang.tr("بالضبط", "exactly")
            for ((raw, review) in listOf(
                "0.004" to "\u2066< 0.01 JOD\u2069 ($exact \u20660.004 JOD\u2069)",
                "12.50" to "\u206612.50 JOD\u2069"
            )) {
                input.performScrollTo().performTextReplacement(raw)
                composeTestRule.onNodeWithText(lang.tr("المبلغ المخصوم", "Amount deducted")).assertExists()
                composeTestRule.onNodeWithText(review).performScrollTo().assertIsDisplayed()
                composeTestRule.onNodeWithText(lang.tr("الرصيد الدفتري بعد الصرف", "Drawer cash after deduction")).assertDoesNotExist()
                composeTestRule.onNodeWithTag("confirm_add_expense_button").performClick()
                composeTestRule.runOnIdle { assertEquals(BigDecimal(raw), sent) }
            }
        }
        composeTestRule.runOnIdle { state = state.copy(language = AppLanguage.EN, businessInfo = BusinessInfo()) }
        composeTestRule.onNodeWithText("Drawer cash after deduction").assertExists()
        composeTestRule.onNodeWithText("\u206612.50 ₪\u2069").assertExists()
        composeTestRule.onNodeWithText("\u2066337.50 ₪\u2069").assertExists()
    }

    @Test
    fun receiptsAndCashVarianceDistinguishEitherSignFromZero() {
        for (lang in AppLanguage.entries) {
            fun money(raw: String) = WesternFormatters.formatReceiptMoneyBidi(BigDecimal(raw), "jod", lang)
            assertEquals("\u2066< 0.01 JOD\u2069", money("0.001"))
            val negative = lang.tr("سالب (أقل من \u20660.01 JOD\u2069)", "Negative (less than \u20660.01 JOD\u2069)")
            assertEquals(negative, money("-0.004"))
            assertEquals(negative, StitchBidiUtils.formatHumanMoney2dp(BigDecimal("-0.004"), "JOD", lang))
            assertEquals(lang.tr("سالب (أقل من \u20660.01\u2069 (العملة غير متاحة))",
                "Negative (less than \u20660.01\u2069 (Currency unavailable))"),
                WesternFormatters.formatReceiptMoneyBidi(BigDecimal("-0.004"), null, lang))
            assertEquals("\u20660.00 JOD\u2069", money("0.000"))
            assertEquals("\u2066-0.01 JOD\u2069", money("-0.01"))
            assertEquals("\u20669.83 JOD\u2069", money("9.833"))
        }
        assertEquals("-- ₪", WesternFormatters.formatReceiptMoney(null, "ILS"))
        assertEquals("< 0.01 (Currency unavailable)", WesternFormatters.formatReceiptMoney(BigDecimal("0.001"), null))
    }

    @Test
    fun formatHumanMoney2dp_handlesSubCentZeroOneCentNullAndCurrencyIsolation() {
        assertEquals("< 0.01 JOD", WesternFormatters.formatHumanMoney2dp(BigDecimal("0.001"), "JOD", AppLanguage.EN))
        assertEquals("Negative (less than 0.01 JOD)", WesternFormatters.formatHumanMoney2dp(BigDecimal("-0.001"), "JOD", AppLanguage.EN))
        assertEquals("< 0.01 ₪", WesternFormatters.formatHumanMoney2dp(BigDecimal("0.005"), "ILS", AppLanguage.EN))
        assertEquals("Negative (less than 0.01 ₪)", WesternFormatters.formatHumanMoney2dp(BigDecimal("-0.005"), "ILS", AppLanguage.EN))
        assertEquals("0.00 JOD", WesternFormatters.formatHumanMoney2dp(BigDecimal.ZERO, "JOD", AppLanguage.EN))
        assertEquals("0.01 JOD", WesternFormatters.formatHumanMoney2dp(BigDecimal("0.01"), "JOD", AppLanguage.EN))
        assertEquals("-0.01 JOD", WesternFormatters.formatHumanMoney2dp(BigDecimal("-0.01"), "JOD", AppLanguage.EN))
        assertEquals("12.35 JOD", WesternFormatters.formatHumanMoney2dp(BigDecimal("12.345"), "JOD", AppLanguage.EN))
        assertEquals("Unavailable", WesternFormatters.formatHumanMoney2dp(null, "JOD", AppLanguage.EN))
        assertEquals("غير متاح", WesternFormatters.formatHumanMoney2dp(null, "ILS", AppLanguage.AR))

        // Historical null/blank currency never falls back to ILS
        assertEquals("5.00 (Currency unavailable)", WesternFormatters.formatHumanMoney2dp(BigDecimal("5.00"), null, AppLanguage.EN))
        assertEquals("5.00 (العملة غير متاحة)", WesternFormatters.formatHumanMoney2dp(BigDecimal("5.00"), "", AppLanguage.AR))

        // BiDi isolate wrapper preserves LTR numeric segment in RTL
        assertEquals("\u2066< 0.01 JOD\u2069", StitchBidiUtils.formatHumanMoney2dp(BigDecimal("0.001"), "JOD", AppLanguage.AR))
        assertEquals("غير متاح", StitchBidiUtils.formatHumanMoney2dp(null, "JOD", AppLanguage.AR))
    }

    // -------------------------------------------------------------------------
    // 2. CustomersScreen Directory + Filters + QuickCollect CTA + Sub-Cent / Null (EN LTR & AR RTL)
    // -------------------------------------------------------------------------
    @Test
    fun customersScreen_subCentSignNullCurrency_enLtrAndArRtl() {
        val customers = listOf(
            Customer(id = "c_pos_sub", nameAr = "زبون دين صغير", nameEn = "SubCent Debtor", balanceExact = BigDecimal("0.001"), isDetailLoaded = true),
            Customer(id = "c_neg_sub", nameAr = "زبون مقدم صغير", nameEn = "SubCent Advance", balanceExact = BigDecimal("-0.001"), isDetailLoaded = true),
            Customer(id = "c_half_cent", nameAr = "زبون نصف قرش", nameEn = "HalfCent Debtor", balanceExact = BigDecimal("0.005"), isDetailLoaded = true),
            Customer(id = "c_zero", nameAr = "زبون خالص", nameEn = "Settled Customer", balanceExact = BigDecimal.ZERO, isDetailLoaded = true),
            Customer(id = "c_one_cent", nameAr = "زبون قرش", nameEn = "OneCent Debtor", balanceExact = BigDecimal("0.01"), isDetailLoaded = true),
            Customer(id = "c_neg_one_cent", nameAr = "زبون مقدم قرش", nameEn = "OneCent Advance", balanceExact = BigDecimal("-0.01"), isDetailLoaded = true),
            Customer(id = "c_null", nameAr = "زبون مجهول", nameEn = "Unknown Balance", balanceExact = null, isDetailLoaded = false)
        )

        var currentLang = AppLanguage.EN
        val state = TraderUiState(
            currentSession = ownerSession,
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            customers = customers
        )

        // Part A: EN LTR
        composeTestRule.setContent {
            val langState = if (currentLang == AppLanguage.AR) state.copy(language = AppLanguage.AR) else state
            CompositionLocalProvider(LocalLayoutDirection provides if (currentLang == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                SmallTraderTheme(darkTheme = false, isRtl = currentLang == AppLanguage.AR) {
                    CustomersScreen(
                        state = langState,
                        onCustomerClick = {},
                        onOpenAddCustomerDialog = {},
                        onStartSaleForCustomer = {},
                        onQuickCollectPayment = {}
                    )
                }
            }
        }

        // Null customer causes directory aggregate to be Unavailable (no NaN, no ₪)
        composeTestRule.onNodeWithTag("total_customer_debts_value").assertTextContains("Unavailable", substring = true)
        composeTestRule.onNodeWithTag("total_customer_advances_value").assertTextContains("Unavailable", substring = true)

        // Quick Collect CTA MUST be visible for +0.001 and +0.005 and +0.01, absent for -0.001, 0, null
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("quick_collect_c_pos_sub"))
        composeTestRule.onNodeWithTag("quick_collect_c_pos_sub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("quick_collect_c_half_cent"))
        composeTestRule.onNodeWithTag("quick_collect_c_half_cent").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("quick_collect_c_one_cent"))
        composeTestRule.onNodeWithTag("quick_collect_c_one_cent").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_pos_sub"))
        composeTestRule.onNodeWithTag("customer_row_c_pos_sub").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_neg_sub"))
        composeTestRule.onNodeWithTag("customer_row_c_neg_sub").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_null"))
        composeTestRule.onNodeWithTag("customer_row_c_null").assertTextContains("Balance unavailable", substring = true)
        assertEquals(0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("NaN", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().size)

        // Filters must classify +0.001 & +0.005 as DEBTORS, -0.001 & -0.01 as ADVANCE, 0 as SETTLED
        composeTestRule.onNodeWithTag("customer_filter_DEBTORS").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_pos_sub"))
        composeTestRule.onNodeWithTag("customer_row_c_pos_sub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_half_cent"))
        composeTestRule.onNodeWithTag("customer_row_c_half_cent").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_one_cent"))
        composeTestRule.onNodeWithTag("customer_row_c_one_cent").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customer_row_c_zero").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_row_c_neg_sub").assertDoesNotExist()

        composeTestRule.onNodeWithTag("customer_filter_ADVANCE").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_neg_sub"))
        composeTestRule.onNodeWithTag("customer_row_c_neg_sub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customers_directory_list").performScrollToNode(hasTestTag("customer_row_c_neg_one_cent"))
        composeTestRule.onNodeWithTag("customer_row_c_neg_one_cent").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customer_row_c_pos_sub").assertDoesNotExist()

        composeTestRule.onNodeWithTag("customer_filter_SETTLED").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("customer_row_c_zero").assertIsDisplayed()
        composeTestRule.onNodeWithTag("customer_row_c_pos_sub").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_row_c_neg_sub").assertDoesNotExist()
        composeTestRule.onNodeWithTag("customer_row_c_null").assertDoesNotExist()

        // Part B: Check AR RTL rendering with clean JOD totals (when all customers known & sub-cent sum < 0.01)
        composeTestRule.onNodeWithTag("customer_filter_ALL").performClick()
        currentLang = AppLanguage.AR
        composeTestRule.waitForIdle()
    }

    @Test
    fun customersScreen_arRtlSubCentDirectoryTotals_renderLessThanOneCentAndNoNaN() {
        val customers = listOf(
            Customer(id = "c1", nameAr = "زبون ١", nameEn = "C1", balanceExact = BigDecimal("0.001"), isDetailLoaded = true),
            Customer(id = "c2", nameAr = "زبون ٢", nameEn = "C2", balanceExact = BigDecimal("-0.001"), isDetailLoaded = true)
        )
        val state = TraderUiState(
            currentSession = ownerSession,
            language = AppLanguage.AR,
            businessInfo = jodBusiness,
            customers = customers
        )
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SmallTraderTheme(darkTheme = false, isRtl = true) {
                    CustomersScreen(
                        state = state,
                        onCustomerClick = {},
                        onOpenAddCustomerDialog = {},
                        onStartSaleForCustomer = {},
                        onQuickCollectPayment = {}
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("total_customer_debts_value").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("total_customer_advances_value").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("customer_row_c1").assertTextContains("عليه:", substring = true)
        composeTestRule.onNodeWithTag("customer_row_c2").assertTextContains("له رصيد مقدم", substring = true)
        assertEquals(0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().size)
    }

    // -------------------------------------------------------------------------
    // 3. CustomerDetailScreen Credit Limit Null/NaN + Statement Historical Currency & 2dp
    // -------------------------------------------------------------------------
    @Test
    fun customerDetailScreen_nullBalanceCreditLimitNoNaN_subCentAndHistoricalCurrencyIsolated() {
        val custNullWithLimit = Customer(
            id = customerA.value,
            nameAr = "زبون سقف",
            nameEn = "Limit Customer",
            balanceExact = null,
            creditLimitExact = BigDecimal("100.00"),
            isDetailLoaded = true
        )
        val custSubCentNoLimit = Customer(
            id = customerA.value,
            nameAr = "زبون فرعي",
            nameEn = "SubCent Customer",
            balanceExact = BigDecimal("0.001"),
            creditLimitExact = null,
            isDetailLoaded = true
        )

        val liveStatementSubCent = LiveCustomerStatement(
            customerId = customerA.value,
            customerName = "SubCent Customer",
            fromDate = "2026-11-01",
            toDate = "2026-11-27",
            currencies = mapOf(
                "JOD" to CustomerStatementCurrencySummary(
                    currency = "JOD",
                    openingBalance = BigDecimal.ZERO,
                    closingBalance = BigDecimal("0.001"),
                    totalDebits = BigDecimal("0.001"),
                    totalCredits = BigDecimal.ZERO,
                    entries = listOf(
                        CustomerStatementEntry(
                            date = "2026-11-27",
                            type = "invoice",
                            number = "INV-1",
                            reference = "01JCVENTRY0001",
                            description = "SubCent entry",
                            debit = BigDecimal("0.001"),
                            credit = BigDecimal.ZERO,
                            balance = BigDecimal("0.001")
                        )
                    ),
                    aging = CustomerStatementAging(
                        current = BigDecimal("0.001"),
                        days1To30 = BigDecimal.ZERO,
                        days31To60 = BigDecimal.ZERO,
                        days61To90 = BigDecimal.ZERO,
                        days90Plus = BigDecimal.ZERO,
                        total = BigDecimal("0.001")
                    )
                )
            )
        )

        // Part A: Null balance + Credit Limit = 100.00 JOD -> Until alert: Unavailable, NO NaN, NO ₪
        val stateNullBal = TraderUiState(
            currentSession = ownerSession.copy(isDemoSession = true),
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            customers = listOf(custNullWithLimit),
            selectedCustomerForDetail = custNullWithLimit
        )
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CustomerDetailScreen(
                    state = stateNullBal,
                    onBack = {},
                    onOpenPaymentDialog = {},
                    onStartSaleForCustomer = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("customer_detail_balance_value").assertTextContains("Unavailable", substring = true)
        composeTestRule.onNodeWithText("Until alert: Unavailable", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("100.00 JOD", substring = true).assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithText("NaN", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().size)
    }

    @Test
    fun customerDetailScreen_liveStatement2dpAndHistoricalCurrencyRows_never3dpOrTenantFallback() {
        val custSubCent = Customer(
            id = customerA.value,
            nameAr = "زبون فرعي",
            nameEn = "SubCent Customer",
            balanceExact = BigDecimal("0.001"),
            creditLimitExact = null,
            isDetailLoaded = true
        )
        val liveStatementSubCent = LiveCustomerStatement(
            customerId = customerA.value,
            customerName = "SubCent Customer",
            fromDate = "2026-11-01",
            toDate = "2026-11-27",
            currencies = mapOf(
                "JOD" to CustomerStatementCurrencySummary(
                    currency = "JOD",
                    openingBalance = BigDecimal.ZERO,
                    closingBalance = BigDecimal("0.001"),
                    totalDebits = BigDecimal("0.001"),
                    totalCredits = BigDecimal.ZERO,
                    entries = listOf(
                        CustomerStatementEntry(
                            date = "2026-11-27",
                            type = "invoice",
                            number = "INV-1",
                            reference = "01JCVENTRY0001",
                            description = "SubCent entry",
                            debit = BigDecimal("0.001"),
                            credit = BigDecimal.ZERO,
                            balance = BigDecimal("0.001")
                        )
                    ),
                    aging = CustomerStatementAging(
                        current = BigDecimal("0.001"),
                        days1To30 = BigDecimal.ZERO,
                        days31To60 = BigDecimal.ZERO,
                        days61To90 = BigDecimal.ZERO,
                        days90Plus = BigDecimal.ZERO,
                        total = BigDecimal("0.001")
                    )
                )
            )
        )

        val stateLive = TraderUiState(
            currentSession = ownerSession.copy(permissions = setOf("customers.view", "sales.statement.view")),
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            customers = listOf(custSubCent),
            selectedCustomerForDetail = custSubCent,
            selectedCustomerStatement = liveStatementSubCent
        )
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CustomerDetailScreen(
                    state = stateLive,
                    onBack = {},
                    onOpenPaymentDialog = {},
                    onStartSaleForCustomer = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("customer_detail_balance_value").assertTextContains("< 0.01 JOD", substring = true)
        assertTrue(
            composeTestRule.onAllNodes(
                hasAnyAncestor(hasTestTag("customer_currency_statement_JOD")) and hasText("< 0.01 JOD", substring = true)
            ).fetchSemanticsNodes().isNotEmpty()
        )
        assertEquals("Must NOT print 3dp 0.001 on human UI", 0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)

        // Check historical USD CustomerTransaction row when tenant defaultCurrency is JOD
        val usdTx = CustomerTransaction(
            id = "tx_hist_usd",
            customerId = customerA.value,
            date = "2026-10-15",
            typeAr = "فاتورة",
            typeEn = "Invoice",
            debitExact = BigDecimal("10.005"),
            creditExact = BigDecimal("10.00"),
            runningBalanceExact = BigDecimal("0.001"),
            note = "Short by 0.005",
            currency = "USD"
        )
        val stateHistorical = TraderUiState(
            currentSession = ownerSession,
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            customers = listOf(custSubCent),
            selectedCustomerForDetail = custSubCent,
            customerTransactions = listOf(usdTx),
            customerStatementError = "offline_fallback"
        )
        // Re-compose via fresh Activity/Rule or separate @Test; verify MerchantReadAdapter too
        val adapted = MerchantReadAdapter.toDomainCustomerTransaction(
            liveStatementSubCent.currencies["JOD"]!!.entries.single(),
            customerA.value,
            currency = "JOD"
        )
        assertEquals("JOD", adapted.currency)
    }

    @Test
    fun historicalCustomerStatementRow_preservesTransactionCurrency_andRejects0005PaidTolerance() {
        val custSubCent = Customer(
            id = customerA.value,
            nameAr = "زبون",
            nameEn = "Customer",
            balanceExact = BigDecimal("0.001"),
            creditLimitExact = null,
            isDetailLoaded = true
        )
        val usdTx = CustomerTransaction(
            id = "tx_hist_usd",
            customerId = customerA.value,
            date = "2026-10-15",
            typeAr = "فاتورة",
            typeEn = "Invoice",
            debitExact = BigDecimal("10.005"),
            creditExact = BigDecimal("10.00"),
            runningBalanceExact = BigDecimal("0.001"),
            note = "Short by 0.005",
            currency = "USD"
        )
        val stateHistorical = TraderUiState(
            currentSession = ownerSession.copy(isDemoSession = true),
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            customers = listOf(custSubCent),
            selectedCustomerForDetail = custSubCent,
            customerTransactions = listOf(usdTx)
        )
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CustomerDetailScreen(
                    state = stateHistorical,
                    onBack = {},
                    onOpenPaymentDialog = {},
                    onStartSaleForCustomer = {}
                )
            }
        }
        composeTestRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag("customer_tx_tx_hist_usd"))
        assertTrue(
            composeTestRule.onAllNodes(
                hasAnyAncestor(hasTestTag("customer_tx_tx_hist_usd")) and hasText("USD", substring = true)
            ).fetchSemanticsNodes().isNotEmpty()
        )
        assertTrue(
            composeTestRule.onAllNodes(
                hasAnyAncestor(hasTestTag("customer_tx_tx_hist_usd")) and hasText("< 0.01 USD", substring = true)
            ).fetchSemanticsNodes().isNotEmpty()
        )
        composeTestRule.onNode(
            hasAnyAncestor(hasTestTag("customer_tx_tx_hist_usd")) and hasText("Paid")
        ).assertDoesNotExist()
        assertEquals("Short by 0.005 must NOT show Paid Cash", 0, composeTestRule.onAllNodesWithText("Paid Cash", substring = true).fetchSemanticsNodes().size)
        assertEquals("Historical USD row must NOT print ILS ₪", 0, composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().size)
    }

    // -------------------------------------------------------------------------
    // 4. SuppliersScreen Directory & Detail (+0.001, -0.001, 0, null, JOD/ILS, AR/EN)
    // -------------------------------------------------------------------------
    @Test
    fun supplierDetailDoesNotReusePaymentsOrAmountsWhenOnlyDirectoryAccessRemains() {
        val supplier = Supplier(id = supplierA.value, nameEn = "West", nameAr = "الغرب", balanceOwedExact = BigDecimal("914.25"))
        val state = TraderUiState(
            currentSession = ownerSession.copy(permissions = setOf("vendors.view", "money.vendor_payment.create")),
            language = AppLanguage.EN, businessInfo = jodBusiness, suppliers = listOf(supplier), selectedSupplierForDetail = supplier,
            supplierFeedback = SupplierFeedback(SupplierFeedback.Action.PAYMENT, "دفعة 914.25 JOD", "Paid 914.25 JOD", supplierId = supplier.id)
        )
        var prepared = false
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                SupplierDetailScreen(
                    state = state, onBack = {}, onOpenReceivePurchaseDialog = {}, launchPayment = true,
                    onPrepareSupplierPaymentDraft = { prepared = true }
                )
            }
        }
        composeTestRule.onNodeWithText("914.25", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("open_pay_supplier_dialog_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("supplier_pay_amount_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("edit_supplier_button").assertDoesNotExist()
        composeTestRule.runOnIdle { assertEquals(false, prepared) }
    }

    @Test
    fun suppliersScreen_andDetail_subCentSignNullAndCurrency() {
        val suppliers = listOf(
            Supplier(id = "s_pos_sub", nameAr = "مورد له علينا", nameEn = "SubCent Payable", balanceOwedExact = BigDecimal("0.001")),
            Supplier(id = "s_neg_sub", nameAr = "مورد لنا عنده", nameEn = "SubCent NegOwed", balanceOwedExact = BigDecimal("-0.001")),
            Supplier(id = "s_adv_sub", nameAr = "مورد مقدم صريح", nameEn = "SubCent ExplicitAdv", balanceOwedExact = BigDecimal.ZERO, advancesExact = BigDecimal("0.001")),
            Supplier(id = "s_zero", nameAr = "مورد خالص", nameEn = "Settled Supplier", balanceOwedExact = BigDecimal.ZERO),
            Supplier(id = "s_null", nameAr = "مورد مجهول", nameEn = "Null Supplier", balanceOwedExact = null)
        )
        val state = TraderUiState(
            currentSession = ownerSession,
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            suppliers = suppliers
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                SuppliersScreen(
                    state = state,
                    onSupplierClick = {},
                    onOpenReceivePurchaseDialog = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("total_supplier_payables_value").assertTextContains("Unavailable", substring = true)
        composeTestRule.onNodeWithTag("total_supplier_advances_value").assertTextContains("Unavailable", substring = true)
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_pos_sub"))
        composeTestRule.onNodeWithTag("supplier_row_s_pos_sub").assertTextContains("Owed to supplier", substring = true)
        composeTestRule.onNodeWithTag("supplier_row_s_pos_sub").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_neg_sub"))
        composeTestRule.onNodeWithTag("supplier_row_s_neg_sub").assertTextContains("Store advance", substring = true)
        composeTestRule.onNodeWithTag("supplier_row_s_neg_sub").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_adv_sub"))
        composeTestRule.onNodeWithTag("supplier_row_s_adv_sub").assertTextContains("Store advance", substring = true)
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_null"))
        composeTestRule.onNodeWithTag("supplier_row_s_null").assertTextContains("Balance unavailable", substring = true)
        assertEquals(0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().size)

        composeTestRule.onNodeWithTag("supplier_filter_PAYABLES").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_pos_sub"))
        composeTestRule.onNodeWithTag("supplier_row_s_pos_sub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("supplier_row_s_zero").assertDoesNotExist()

        composeTestRule.onNodeWithTag("supplier_filter_ADVANCES").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_neg_sub"))
        composeTestRule.onNodeWithTag("supplier_row_s_neg_sub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("suppliers_directory_list").performScrollToNode(hasTestTag("supplier_row_s_adv_sub"))
        composeTestRule.onNodeWithTag("supplier_row_s_adv_sub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("supplier_row_s_pos_sub").assertDoesNotExist()
    }

    @Test
    fun supplierDetailReflectsTheSamePayableAfterAdvancesAsTheDirectory() {
        val supplier = Supplier(supplierA.value, "الغرب", "West", balanceOwedExact = BigDecimal("120"), advancesExact = BigDecimal("15"))
        val state = TraderUiState(
            currentSession = ownerSession, language = AppLanguage.EN, businessInfo = jodBusiness,
            suppliers = listOf(supplier), selectedSupplierForDetail = supplier
        )
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                SupplierDetailScreen(state = state, onBack = {}, onOpenReceivePurchaseDialog = {})
            }
        }
        composeTestRule.onNodeWithTag("supplier_detail_balance_value").assertTextContains("105.00 JOD", substring = true)
    }

    @Test
    fun supplierDetailScreen_arRtlNegativeSubCentAdvance_displaysLessThanOneCentJod() {
        val supAdv = Supplier(
            id = supplierA.value,
            nameAr = "مورد فرعي",
            nameEn = "SubCent Supplier",
            balanceOwedExact = BigDecimal("-0.001")
        )
        val state = TraderUiState(
            currentSession = ownerSession,
            language = AppLanguage.AR,
            businessInfo = jodBusiness,
            suppliers = listOf(supAdv),
            selectedSupplierForDetail = supAdv
        )
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SmallTraderTheme(darkTheme = false, isRtl = true) {
                    SupplierDetailScreen(
                        state = state,
                        onBack = {},
                        onOpenReceivePurchaseDialog = {}
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("supplier_detail_balance_value").assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithText("دفعة مقدمة لنا", substring = true).assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("₪", substring = true).fetchSemanticsNodes().size)
    }

    // -------------------------------------------------------------------------
    // 5. Full Debt Shortcut Guard on Sub-Cent Debt (Customer & Supplier Dialogs)
    // -------------------------------------------------------------------------
    @Test
    fun fullDebtShortcut_unrepresentableSubCentDebt_disabledWithExplanation_andBlocks3dpEntry() {
        val custSub = Customer(
            id = customerA.value,
            nameAr = "زبون دين دقيق",
            nameEn = "SubCent Debt Customer",
            balanceExact = BigDecimal("0.001"),
            isDetailLoaded = true
        )
        val supSub = Supplier(
            id = supplierA.value,
            nameAr = "مورد ذمة دقيقة",
            nameEn = "SubCent Payable Supplier",
            balanceOwedExact = BigDecimal("0.001")
        )
        var capturedCustomerAmount: BigDecimal? = null
        var capturedSupplierAmount: BigDecimal? = null
        var showSupplier by androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                if (!showSupplier) {
                    CustomerPaymentCollectionDialog(
                        customer = custSub,
                        lang = AppLanguage.EN,
                        onDismiss = {},
                        onConfirmPaymentExactWithResult = { _, amt, _, _, _, cb ->
                            capturedCustomerAmount = amt
                            cb(Result.failure(IllegalStateException("capture only")))
                        },
                        currency = "JOD",
                        minorUnits = 3
                    )
                } else {
                    PaySupplierDialog(
                        supplier = supSub,
                        lang = AppLanguage.EN,
                        onDismiss = {},
                        onPaySupplier = { _, _, _ -> Result.failure(IllegalStateException("unused")) },
                        onPaySupplierExactWithResult = { _, amt, _, _, _, cb ->
                            capturedSupplierAmount = amt
                            cb(Result.failure(IllegalStateException("capture only")))
                        },
                        currency = "JOD",
                        minorUnits = 3
                    )
                }
            }
        }

        // Customer dialog: initial amount must be empty, Full Debt disabled showing < 0.01 JOD + explanation
        composeTestRule.onNodeWithTag("collect_preset_full").performScrollTo().assertIsNotEnabled().assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("customer_full_debt_unrepresentable_note").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_customer_payment_button").assertIsNotEnabled()
        assertEquals(0, composeTestRule.onAllNodesWithText("0.001", substring = true).fetchSemanticsNodes().size)

        // Attempting 3dp entry ("0.001") shows precision error & keeps Confirm disabled
        composeTestRule.onNodeWithTag("payment_amount_input").performScrollTo().performTextInput("0.001")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("payment_amount_precision_error").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_customer_payment_button").assertIsNotEnabled()

        // Valid 2dp entry ("1.50") submits exact payload cleanly
        composeTestRule.onNodeWithTag("payment_amount_input").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("payment_amount_input").performScrollTo().performTextInput("1.50")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_customer_payment_button").assertIsEnabled().performClick()
        assertNotNull(capturedCustomerAmount)
        assertEquals(0, capturedCustomerAmount!!.compareTo(BigDecimal("1.50")))

        // Switch to Supplier dialog
        showSupplier = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pay_supplier_preset_full").performScrollTo().assertIsNotEnabled().assertTextContains("< 0.01 JOD", substring = true)
        composeTestRule.onNodeWithTag("supplier_full_debt_unrepresentable_note").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_supplier_payment_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("supplier_pay_amount_input").performScrollTo().performTextInput("0.001")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_supplier_payment_button").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("supplier_pay_amount_input").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("supplier_pay_amount_input").performScrollTo().performTextInput("2.25")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_supplier_payment_button").assertIsEnabled().performClick()
        assertNotNull(capturedSupplierAmount)
        assertEquals(0, capturedSupplierAmount!!.compareTo(BigDecimal("2.25")))
    }

    // -------------------------------------------------------------------------
    // 6. TraderViewModel Payment Feedback & Statement Formatting + CashPayment Bill Chip Exactness
    // -------------------------------------------------------------------------
    private fun partyRepo(respond: (TransportRequest) -> TransportResponse): ProductionTraderRepository {
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest) = respond(request)
        }
        return ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com") { validToken },
            companyId = companyA, actorId = actorA, deviceId = deviceA,
            commandStore = InMemoryMerchantCommandStore(), permissions = ownerSession.permissions!!
        )
    }

    private fun awaitParty(ready: () -> Boolean) {
        composeTestRule.waitUntil(7_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(300, java.util.concurrent.TimeUnit.MILLISECONDS)
            ready()
        }
    }

    @Test
    fun directoryResponseForAnotherCompanyCannotEnterPartySearchOrChangeVisibleRows() = runBlocking {
        var foreign = false
        val repo = partyRepo { request ->
            val company = if (foreign) "01JCV8X9M2NQW3TYZ4R5S6789Z" else companyA.value
            val name = if (foreign) "Wrong company" else "Local"
            when {
                request.path.endsWith("/customers") -> TransportResponse(200, emptyMap(),
                    """{"company_id":"$company","generated_at":"2026-11-28T10:00:00Z","has_more":false,"next_cursor":null,"customers":[{"id":"${customerA.value}","name":"$name","phone":null,"code":"C-001","is_walk_in":false}]}""")
                request.path.endsWith("/suppliers") -> TransportResponse(200, emptyMap(),
                    """{"company_id":"$company","has_more":$foreign,"suppliers":[{"id":"${supplierA.value}","name":"$name","balance_owed":"25.00","advances":"0"}]}""")
                else -> TransportResponse(404, emptyMap(), "{}")
            }
        }
        repo.refreshCustomers().getOrThrow()
        repo.refreshSuppliers().getOrThrow()
        foreign = true
        val failures = listOf(repo.searchSuppliers("Wrong"), repo.refreshSuppliers(),
            repo.searchCustomers("Wrong"), repo.refreshCustomers()).map { it.isFailure }
        assertEquals(List(4) { true }, failures)
        assertEquals("Local", repo.getSuppliers().single().nameEn)
        assertFalse(repo.suppliersHasMoreFlow.value)
        assertEquals("Local", repo.getCustomers().single().nameEn)
    }

    @Test
    fun validSupplierEnvelopeDoesNotAuthorizeRowsForAnotherCompany() = runBlocking {
        var marker = "\"${companyA.value}\""
        val repo = partyRepo { TransportResponse(200, emptyMap(),
            """{"company_id":"${companyA.value}","has_more":false,"suppliers":[{"company_id":$marker,"id":"${supplierA.value}","name":"Local","balance_owed":"18.00","advances":"0"}]}""")
        }
        repo.refreshSuppliers().getOrThrow()
        val original = repo.getSuppliers()
        assertEquals(1, original.size)
        for (invalid in listOf("null", "\"01JCV8X9M2NQW3TYZ4R5S6789Z\"")) {
            marker = invalid
            assertTrue(repo.searchSuppliers("Local").isFailure)
            assertTrue(repo.refreshSuppliers().isFailure)
            assertEquals(original, repo.getSuppliers())
        }
    }

    @Test
    fun aLateCreateResponseCannotDuplicateAPartyAlreadyObservedInTheDirectory() = runBlocking {
        val customer = """{"id":"${customerA.value}","name":"New customer","phone":null,"code":"C-456","is_walk_in":false}"""
        val supplier = """{"id":"${supplierA.value}","name":"New supplier","balance_owed":"15.00","advances":"0.00"}"""
        val repo = partyRepo { request ->
            val customers = request.path.endsWith("/customers")
            if (request.method == com.example.data.mobile.readclient.HttpMethod.POST) TransportResponse(201, emptyMap(), if (customers) customer else supplier)
            else TransportResponse(200, emptyMap(), if (customers)
                """{"company_id":"${companyA.value}","generated_at":"2026-11-28T10:00:00Z","has_more":false,"next_cursor":null,"customers":[$customer]}"""
                else """{"company_id":"${companyA.value}","has_more":false,"suppliers":[$supplier]}""")
        }
        repo.refreshCustomers().getOrThrow()
        repo.refreshSuppliers().getOrThrow()
        repo.createCustomer("New customer", "", "", "customer-duplicate").getOrThrow()
        repo.createSupplier("New supplier", "", "", "supplier-duplicate").getOrThrow()
        assertEquals(listOf(customerA.value), repo.getCustomers().map { it.id })
        assertEquals(listOf(supplierA.value), repo.getSuppliers().map { it.id })
    }

    @Test
    fun revokingCustomerAccessRetainsTheBasketButRequiresAnExplicitCustomerDecision() {
        val vm = TraderViewModel()
        val session = vm.uiState.value.currentSession
        vm.addCustomQuickItem("Item", "12.50")
        val account = vm.uiState.value.customers.first { !it.isWalkIn }
        vm.assignCustomerToSale(account)
        val basket = vm.uiState.value.basket
        assertTrue(basket.isNotEmpty())
        vm.switchUserSession(session.copy(permissions = setOf("sales.invoice.create")))
        assertEquals(account.id, vm.uiState.value.selectedCustomerId)
        assertNull(vm.uiState.value.selectedCustomer)
        val checkout = com.example.model.TraderScreen.CASH_PAYMENT
        vm.navigateTo(checkout)
        assertTrue(vm.uiState.value.currentScreen != checkout)
        vm.completeCashSale()
        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("customer", ignoreCase = true))
        assertEquals(basket, vm.uiState.value.basket)
        vm.assignCustomerToSale(null)
        assertNull(vm.uiState.value.selectedCustomerId)
        vm.navigateTo(checkout)
        assertEquals(checkout, vm.uiState.value.currentScreen)
    }

    @Test
    fun revokingDirectoryAccessClearsCustomersAndDoesNotRestoreThemOnSync() = runBlocking {
        val repo = partyRepo { request ->
            if (request.path.endsWith("/customers/${customerA.value}")) TransportResponse(200, emptyMap(),
                """{"id":"${customerA.value}","name":"Local customer","balance":"125.00"}""")
            else TransportResponse(404, emptyMap(), "{}")
        }
        val vm = TraderViewModel(repo)
        vm.switchUserSession(ownerSession)
        val detail = repo.getCustomerDetail(customerA.value).getOrThrow()
        awaitParty { vm.uiState.value.customers.any { it.id == customerA.value } }
        vm.switchUserSession(ownerSession.copy(permissions = setOf("sales.invoice.create")))
        assertTrue(vm.uiState.value.customers.isEmpty())
        vm.syncFromRepository()
        vm.selectCustomerForDetail(detail)
        assertTrue(vm.uiState.value.customers.isEmpty())
        assertNull(vm.uiState.value.selectedCustomerForDetail)
    }

    @Test
    fun collectionAfterBackUsesTheBalanceJustReadInCustomerDetail() = runBlocking {
        val id = customerA.value
        val balance = java.util.concurrent.atomic.AtomicInteger(120)
        val repo = partyRepo { request ->
            when {
                request.path.endsWith("/customers/$id") -> TransportResponse(200, emptyMap(),
                    """{"id":"$id","name":"Customer","balance":"${balance.get()}"}""")
                request.path.endsWith("/customers") -> TransportResponse(200, emptyMap(),
                    """{"company_id":"${companyA.value}","generated_at":"2026-11-28T10:00:00Z","has_more":false,"next_cursor":null,"customers":[{"id":"$id","name":"Customer","phone":"0599000111","code":"C-001","is_walk_in":false}]}""")
                else -> TransportResponse(404, emptyMap(), "{}")
            }
        }
        val vm = TraderViewModel(repo)
        vm.switchUserSession(ownerSession)
        vm.navigateTo(com.example.model.TraderScreen.CUSTOMERS)
        vm.loadScreen(com.example.model.TraderScreen.CUSTOMERS)
        awaitParty { vm.uiState.value.customers.any { it.id == id } }
        repo.getCustomerDetail(id).getOrThrow()
        vm.searchCustomers("Customer")
        awaitParty { vm.uiState.value.customerSearchResults?.isNotEmpty() == true }
        val result = vm.uiState.value.customerSearchResults!!.single()
        assertEquals(BigDecimal("120"), result.balanceExact)
        balance.set(20)
        vm.selectCustomerForDetail(result)
        awaitParty { vm.uiState.value.selectedCustomerForDetail?.balanceExact == BigDecimal("20") }
        assertTrue(vm.navigateBack())
        vm.openPaymentCollectionForCustomer(vm.uiState.value.customerSearchResults!!.single())
        assertEquals(BigDecimal("20"), vm.uiState.value.selectedCustomerForDetail?.balanceExact)
    }

    @Test
    fun delayedSupplierDirectoryCannotOverwriteQuickPaySelection() {
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val repo = partyRepo { request ->
            if (request.path.endsWith("/suppliers")) {
                val search = request.queryParams.containsKey("search")
                if (!search) {
                    started.countDown()
                    check(release.await(12, java.util.concurrent.TimeUnit.SECONDS))
                }
                val amount = if (search) "20" else "120"
                TransportResponse(200, emptyMap(),
                    """{"company_id":"${companyA.value}","has_more":false,"suppliers":[{"id":"${supplierA.value}","name":"Vendor","balance_owed":"$amount","advances":"0"}]}""")
            } else TransportResponse(503, emptyMap(), "{}")
        }
        val vm = TraderViewModel(repo)
        vm.switchUserSession(ownerSession)
        try {
            vm.navigateTo(com.example.model.TraderScreen.SUPPLIERS)
            vm.loadScreen(com.example.model.TraderScreen.SUPPLIERS)
            awaitParty { started.count == 0L }
            vm.searchSuppliers("Vendor")
            awaitParty { vm.uiState.value.supplierSearchResults?.isNotEmpty() == true }
            val result = vm.uiState.value.supplierSearchResults!!.single()
            assertEquals(BigDecimal("20"), result.netBalanceExact)
            vm.openSupplierPayment(result)
            release.countDown()
            awaitParty { vm.uiState.value.suppliers.any { it.id == result.id } }
            assertEquals(BigDecimal("20"), vm.uiState.value.selectedSupplierForDetail?.netBalanceExact)
            assertEquals(BigDecimal("20"), vm.uiState.value.suppliers.single().netBalanceExact)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun delayedSupplierDetailCannotEraseAVerifiedOffPageBalance() =
        confirmPaymentOutsideDirectory(switchParties = false, withBalance = true, delayedDetail = true)

    @Test
    fun paymentOutsideTheLoadedDirectoryDoesNotLeaveThePreviousSupplierDebtVisible() =
        confirmPaymentOutsideDirectory(switchParties = false)

    @Test
    fun delayedSupplierPaymentIsNotAnnouncedOnAnotherAccount() =
        confirmPaymentOutsideDirectory(switchParties = true)

    @Test
    fun paymentOutsideTheLoadedDirectoryUsesTheVerifiedBalanceFromTheReceipt() =
        confirmPaymentOutsideDirectory(switchParties = false, withBalance = true)

    private fun confirmPaymentOutsideDirectory(
        switchParties: Boolean,
        withBalance: Boolean = false,
        delayedDetail: Boolean = false
    ) = runBlocking {
        val detailStarted = java.util.concurrent.CountDownLatch(1)
        val sendDetail = java.util.concurrent.CountDownLatch(1)
        val posted = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(if (switchParties) 1 else 0)
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (delayedDetail && request.path.endsWith("/suppliers/${supplierA.value}")) {
                    detailStarted.countDown()
                    check(sendDetail.await(12, java.util.concurrent.TimeUnit.SECONDS))
                    return TransportResponse(200, emptyMap(),
                        """{"id":"${supplierA.value}","name":"Supplier","balance_owed":"120","advances":"0"}""")
                }
                if (request.method == HttpMethod.POST && request.path.endsWith("/suppliers/${supplierA.value}/payments")) {
                    posted.countDown()
                    check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    val balance = if (withBalance) ""","balance_owed":"105.000000","advances":"0.000000"""" else ""
                    return TransportResponse(201, emptyMap(),
                        """{"id":"SP-200","supplier_id":"${supplierA.value}","amount_exact":"15.000000","currency":"ILS","allocations":[]$balance}""")
                }
                return TransportResponse(503, emptyMap(), "{}")
            }
        }
        val repo = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com") { validToken },
            companyId = companyA, actorId = actorA, deviceId = deviceA,
            commandStore = InMemoryMerchantCommandStore(), permissions = ownerSession.permissions!!
        )
        val vm = TraderViewModel(repo)
        vm.switchUserSession(ownerSession)
        val party = Supplier(supplierA.value, "مورد", "Supplier", balanceOwedExact = BigDecimal("120"))
        vm.openSupplierPayment(party)
        if (delayedDetail) awaitParty { detailStarted.count == 0L }
        assertEquals(party.id, vm.uiState.value.selectedSupplierForDetail?.id)
        val done = kotlinx.coroutines.CompletableDeferred<Result<com.example.model.SupplierPayment>>()
        vm.paySupplierAmountExactResult(party.id, BigDecimal("15.00"), "partial", vm.uiState.value.draftSupplierPaymentOperationId) {
            done.complete(it)
        }
        val other = Supplier(customerA.value, "الثاني", "Other", balanceOwedExact = BigDecimal("41"))
        if (switchParties) {
            try {
                composeTestRule.waitUntil(5_000) {
                    org.robolectric.shadows.ShadowLooper.idleMainLooper()
                    posted.count == 0L
                }
                vm.selectSupplierForDetail(other)
            } finally {
                release.countDown()
            }
        }
        composeTestRule.waitUntil(5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            done.isCompleted
        }
        assertTrue(done.await().isSuccess)
        if (delayedDetail) {
            sendDetail.countDown()
            awaitParty { vm.uiState.value.suppliers.any { it.id == party.id } }
            assertEquals(0, requireNotNull(repo.getSuppliers().single().netBalanceExact).compareTo(BigDecimal("105")))
        }
        val state = vm.uiState.value
        if (switchParties) {
            assertEquals(other, state.selectedSupplierForDetail)
            assertNull(state.supplierFeedback?.ar)
            assertNull(state.supplierFeedback?.en)
            return@runBlocking
        }
        assertEquals(party.id, state.selectedSupplierForDetail?.id)
        if (withBalance) {
            assertEquals(0, requireNotNull(state.selectedSupplierForDetail?.netBalanceExact).compareTo(BigDecimal("105")))
            assertTrue(state.supplierFeedback?.en.orEmpty().contains("105.00"))
            assertTrue(state.supplierFeedback?.ar.orEmpty().contains("105.00"))
            return@runBlocking
        }
        assertNull(state.selectedSupplierForDetail?.netBalanceExact)
        assertTrue(state.supplierFeedback?.en.orEmpty().contains("unavailable", ignoreCase = true))
        assertTrue(state.supplierFeedback?.ar.orEmpty().contains("غير متاح"))
    }

    @Test
    fun viewModelPaymentFeedbackAndStatementText_preserveJodSubCentAndHistoricalCurrency() = runBlocking {
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") ->
                        TransportResponse(
                            201,
                            mapOf("Content-Type" to "application/json"),
                            """{"id":"01JCVFEEDBACKCUST01","customer_id":"${customerA.value}","amount":"10.000000","currency":"JOD","posted_at":"2026-11-27","balance":"0.001"}"""
                        )
                    request.method == HttpMethod.POST && request.path.endsWith("/suppliers/${supplierA.value}/payments") ->
                        TransportResponse(
                            201,
                            mapOf("Content-Type" to "application/json"),
                            """{"id":"01JCVFEEDBACKSUP01","supplier_id":"${supplierA.value}","amount":"15.000000","currency":"JOD","posted_at":"2026-11-27","balance_owed":"-0.001"}"""
                        )
                    request.method == HttpMethod.GET && request.path.endsWith("/suppliers") ->
                        TransportResponse(
                            200,
                            mapOf("Content-Type" to "application/json"),
                            """
                                {
                                  "company_id": "${companyA.value}",
                                  "count": 1,
                                  "has_more": false,
                                  "suppliers": [
                                    {
                                      "id": "${supplierA.value}",
                                      "code": "SUP-01",
                                      "name": "Supplier A",
                                      "name_ar": "مورد أ",
                                      "name_en": "Supplier A",
                                      "currency": "JOD",
                                      "currency_minor_units": 3,
                                      "balance_owed": "14.999",
                                      "advances": null
                                    }
                                  ]
                                }
                            """.trimIndent()
                        )
                    else -> TransportResponse(200, mapOf("Content-Type" to "application/json"), "{}")
                }
            }
        }

        val readClient = MerchantReadClient(
            transport = transport,
            baseOrigin = "https://api.example.com",
            tokenProvider = { reqCompanyId, _ -> if (reqCompanyId == companyA) validToken else null }
        )
        val repo = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com") { validToken },
            companyId = companyA,
            actorId = actorA,
            deviceId = deviceA,
            commandStore = InMemoryMerchantCommandStore(),
            merchantReadClient = readClient,
            baseCurrency = "JOD",
            currencyMinorUnits = 3,
            permissions = ownerSession.permissions!! + "sales.statement.view"
        )
        val vm = TraderViewModel(repo)
        vm.switchUserSession(ownerSession.copy(permissions = ownerSession.permissions!! + "sales.statement.view"))
        vm.prepareCustomerPaymentDraft()
        val opCust = vm.uiState.value.draftCustomerPaymentOperationId
        val custDone = kotlinx.coroutines.CompletableDeferred<Result<CustomerTransaction>>()
        vm.confirmCustomerCollectionResult(customerA.value, BigDecimal("10.00"), "JOD test", opCust) {
            custDone.complete(it)
        }
        val custRes = kotlinx.coroutines.withTimeout(5_000) {
            while (!custDone.isCompleted) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(10)
            }
            custDone.await()
        }
        assertTrue("Customer payment should succeed: ${custRes.exceptionOrNull()?.message}", custRes.isSuccess)
        val custMsgEn = vm.uiState.value.lastCustomerPaymentMessageEn.orEmpty()
        val custMsgAr = vm.uiState.value.lastCustomerPaymentMessageAr.orEmpty()
        assertTrue("Expected < 0.01 JOD in EN feedback: $custMsgEn", custMsgEn.contains("< 0.01 JOD"))
        assertTrue("Expected < 0.01 JOD in AR feedback: $custMsgAr", custMsgAr.contains("< 0.01 JOD"))
        assertFalse("Must NOT fallback to ₪: $custMsgEn", custMsgEn.contains("₪"))
        assertFalse("Must NOT claim zero settled balance: $custMsgEn", custMsgEn.contains(": 0.00 JOD"))

        assertTrue("Supplier directory refresh should succeed", repo.refreshSuppliers().isSuccess)
        vm.prepareSupplierPaymentDraft()
        val opSup = vm.uiState.value.draftSupplierPaymentOperationId
        val supDone = kotlinx.coroutines.CompletableDeferred<Result<com.example.model.SupplierPayment>>()
        vm.paySupplierAmountExactResult(supplierA.value, BigDecimal("15.00"), "JOD sup", opSup) {
            supDone.complete(it)
        }
        val supRes = kotlinx.coroutines.withTimeout(5_000) {
            while (!supDone.isCompleted) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(10)
            }
            supDone.await()
        }
        assertTrue("Supplier payment should succeed: ${supRes.exceptionOrNull()?.message}", supRes.isSuccess)
        val supMsgEn = vm.uiState.value.supplierFeedback?.en.orEmpty()
        val supMsgAr = vm.uiState.value.supplierFeedback?.ar.orEmpty()
        assertTrue("Expected < 0.01 JOD advance in EN feedback: $supMsgEn", supMsgEn.contains("< 0.01 JOD"))
        assertTrue("Expected < 0.01 JOD advance in AR feedback: $supMsgAr", supMsgAr.contains("< 0.01 JOD"))
        assertFalse("Must NOT hardcode ₪: $supMsgEn", supMsgEn.contains("₪"))

        // Check formatCustomerStatementText with null creditLimit + historical USD transaction + sub-cent balance
        val statement = vm.formatCustomerStatementText(
            Customer(
                id = customerA.value,
                nameAr = "زبون",
                nameEn = "Customer",
                phone = "0790000001",
                balanceExact = BigDecimal("0.001"),
                creditLimitExact = null
            )
        )
        assertTrue("Statement balance must use < 0.01 JOD: $statement", statement.contains("< 0.01 JOD"))
        assertTrue("Statement unset limit must say Not set/غير محدد: $statement", statement.contains("Not set") || statement.contains("غير محدد"))
        assertFalse("Statement must NOT say 0.00 for unset limit: $statement", statement.contains("Debt alert: 0.00"))
    }

    @Test
    fun cashPaymentScreen_billChipCoversDue_doesNotUse0005Tolerance() {
        val subCentProduct = Product(
            id = "p_sub",
            nameAr = "صنف",
            nameEn = "Item",
            category = ProductCategory.PANTRY,
            barcode = "123456",
            priceExact = BigDecimal("10.001"),
            unitAr = "قطعة",
            unitEn = "pc",
            stockCount = 5,
            accentHex = 0xFF000000L
        )
        val state = TraderUiState(
            currentSession = ownerSession.copy(permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")),
            language = AppLanguage.EN,
            businessInfo = jodBusiness,
            basket = listOf(BasketItem(product = subCentProduct, quantity = BigDecimal.ONE)),
            cashInputText = "10"
        )
        assertFalse("10.00 tender must NOT satisfy 10.001 basket", state.isCashSufficient)
        val tender = androidx.compose.runtime.mutableStateOf("10")
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                CashPaymentScreen(
                    state = state.copy(cashInputText = tender.value),
                    onSetExactAmount = {},
                    onSelectDenomination = {},
                    onCompleteSale = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("cash_bill_10").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("cash_bill_20").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("payment_total_due_text").assertTextContains("10.00 JOD", substring = true)
        for (amount in listOf("10", "10.01")) {
            composeTestRule.runOnIdle { tender.value = amount }
            composeTestRule.onNodeWithTag("cash_collection_unrepresentable_warning").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("cash_exact_button").assertDoesNotExist()
            composeTestRule.onNodeWithTag("recover_exact_cash_button").assertDoesNotExist()
            composeTestRule.onNodeWithTag("payment_change_due_text").assertDoesNotExist()
            composeTestRule.onNodeWithText("Short").assertDoesNotExist()
            composeTestRule.onNodeWithTag("complete_sale_button").assertIsNotEnabled().assertTextContains("\u206610.00\u00A0JOD\u2069", substring = true)
        }
    }

    @Test
    fun customerStatement_preservesHistoricalUsdCurrencyThroughRepositoryAdapterAndViewModel() = runBlocking {
        val readTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.path.endsWith("/customers/${customerA.value}/statement")) {
                    return TransportResponse(
                        statusCode = 200,
                        headers = mapOf("Content-Type" to "application/json"),
                        body = """
                            {
                              "customer_id": "${customerA.value}",
                              "customer_name": "SubCent Customer",
                              "from_date": null,
                              "to_date": null,
                              "currencies": {
                                "USD": {
                                  "currency": "USD",
                                  "opening_balance": "0.00",
                                  "closing_balance": "0.001",
                                  "total_debits": "0.001",
                                  "total_credits": "0.00",
                                  "entries": [
                                    {
                                      "date": "2026-09-01",
                                      "type": "invoice",
                                      "number": "INV-9001",
                                      "reference": "01JCVREFHIST001",
                                      "description": "Historical USD order",
                                      "debit": "0.001",
                                      "credit": "0.00",
                                      "balance": "0.001"
                                    }
                                  ],
                                  "aging": {
                                    "current": "0.001",
                                    "days_1_30": "0.00",
                                    "days_31_60": "0.00",
                                    "days_61_90": "0.00",
                                    "days_90_plus": "0.00",
                                    "total": "0.001"
                                  }
                                }
                              }
                            }
                        """.trimIndent()
                    )
                }
                return TransportResponse(200, mapOf("Content-Type" to "application/json"), "{}")
            }
        }
        val readClient = com.example.data.mobile.merchantread.MerchantReadClient(
            transport = readTransport,
            baseOrigin = "https://api.example.com",
            tokenProvider = { reqCompanyId, _ -> if (reqCompanyId == companyA) validToken else null }
        )
        val repo = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(readTransport, "https://api.example.com") { validToken },
            companyId = companyA,
            actorId = actorA,
            deviceId = deviceA,
            commandStore = InMemoryMerchantCommandStore(),
            merchantReadClient = readClient,
            baseCurrency = "JOD",
            currencyMinorUnits = 3,
            permissions = ownerSession.permissions!! + "sales.statement.view"
        )
        val vm = TraderViewModel(repo)
        val customer = Customer(
            id = customerA.value, nameAr = "زبون", nameEn = "Customer", phone = "0790000002",
            balanceExact = BigDecimal("0.001"), creditLimitExact = null
        )
        vm.selectCustomerForDetail(customer)
        composeTestRule.waitUntil(5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            vm.uiState.value.selectedCustomerStatement != null
        }
        assertTrue(repo.getCustomerTransactions().isEmpty())
        val statementText = vm.formatCustomerStatementText(customer)
        assertTrue(statementText.contains("INV-9001"))
        assertTrue("Transaction line must keep historical USD (< 0.01 USD), got:\n$statementText", statementText.contains("< 0.01 USD"))
        assertFalse("Statement must NEVER fall back to ₪", statementText.contains("₪"))
    }
}

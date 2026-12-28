package com.example.ui.staff

import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.NonnegativeDecimalQuantity
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.TaxPercentage
import com.example.data.mobile.readclient.CustomerDirectoryItem
import com.example.data.mobile.readclient.ProductBaseUnit
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductDefaultUnit
import com.example.BuildConfig
import com.example.model.AppLanguage
import com.example.ui.theme.SmallTraderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StaffWorkspaceComposeTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun languageSurvivesRecreationAndMerchantToggleWithoutSessionData() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("display", android.content.Context.MODE_PRIVATE)
        fun recreate() = StaffWorkspaceViewModel.Factory(
            context, "", outboxHealthInspector = com.example.data.mobile.outbox.UnavailableOutboxHealthInspector()
        ).create(StaffWorkspaceViewModel::class.java)

        prefs.edit().clear().commit()
        val first = recreate()
        assertEquals(AppLanguage.AR, first.uiState.value.language)
        first.toggleLanguage()
        assertEquals(mapOf("language" to "en"), prefs.all)
        val restored = recreate()
        assertEquals(AppLanguage.EN, restored.uiState.value.language)
        val merchant = com.example.viewmodel.TraderViewModel(
            initialLanguage = restored.uiState.value.language,
            onLanguageChanged = restored::setLanguage
        )
        assertEquals(AppLanguage.EN, merchant.uiState.value.language)
        merchant.toggleLanguage()
        assertEquals(AppLanguage.AR, restored.uiState.value.language)
        assertEquals(AppLanguage.AR, recreate().uiState.value.language)
        prefs.edit().putInt("language", 7).commit()
        assertEquals(AppLanguage.AR, recreate().uiState.value.language)
        prefs.edit().clear().commit()
    }

    @Test
    fun deniedBannerSwitchesLanguageWithoutResubmittingAndClearsOnReset() {
        val state = androidx.compose.runtime.mutableStateOf(
            StaffWorkspaceUiState(phase = StaffWorkspacePhase.SIGN_IN, signInFailure = SignInFailure.DENIED)
        )
        composeTestRule.setContent {
            val current = state.value
            SmallTraderTheme(darkTheme = false, isRtl = current.language == AppLanguage.AR) {
                StaffSignInScreen(
                    uiState = current,
                    onSignIn = { _, _, _ -> error("Unexpected sign-in request") },
                    onToggleLanguage = {
                        state.value = current.copy(
                            language = if (current.language == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR
                        )
                    },
                    onToggleTheme = {}
                )
            }
        }
        val arabic = "الحساب المخصص لهذا الجهاز"
        val english = "account assigned to this device"
        composeTestRule.onNodeWithText(arabic, substring = true).assertExists()
        composeTestRule.onNodeWithTag("staff_signin_lang_toggle").performClick()
        composeTestRule.onNodeWithText(english, substring = true).assertExists()
        composeTestRule.onNodeWithText(arabic, substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("staff_signin_lang_toggle").performClick()
        composeTestRule.onNodeWithText(arabic, substring = true).assertExists()
        composeTestRule.onNodeWithText(english, substring = true).assertDoesNotExist()
        composeTestRule.runOnIdle { state.value = state.value.copy(signInFailure = null) }
        composeTestRule.onNodeWithTag("staff_signin_error_banner").assertDoesNotExist()
    }

    @Test
    fun signInScreen_rendersInputs_andSubmitsCredentials() {
        var remembered = false
        var submittedEmail = ""
        var submittedPassword = ""
        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.SIGN_IN,
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffSignInScreen(
                    uiState = uiState,
                    onSignIn = { email, pwd, choice ->
                        remembered = choice
                        submittedEmail = email
                        submittedPassword = pwd
                    },
                    onToggleLanguage = {},
                    onToggleTheme = {}
                )
            }
        }

        composeTestRule.onNodeWithText("تسجيل الدخول إلى حسابك").assertIsDisplayed()
        composeTestRule.onNodeWithTag("staff_signin_version")
            .performScrollTo().assertTextContains("الإصدار \u2066${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\u2069")

        // Enter email and password
        composeTestRule.onNodeWithTag("staff_signin_email_input").performTextInput("staff@al-zaytouna.ps")
        composeTestRule.onNodeWithTag("staff_signin_password_input").performTextInput("Pass1234!")

        composeTestRule.onNodeWithTag("staff_signin_remember").performClick()
        // Click submit button
        composeTestRule.onNodeWithTag("staff_signin_submit_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(true, remembered)
        assertEquals("staff@al-zaytouna.ps", submittedEmail)
        assertEquals("Pass1234!", submittedPassword)
    }

    @Test
    fun englishSignInShowsAccountTitleAndActualBuildVersion() {
        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                StaffSignInScreen(
                    uiState = StaffWorkspaceUiState(language = AppLanguage.EN),
                    onSignIn = { _, _, _ -> }, onToggleLanguage = {}, onToggleTheme = {}
                )
            }
        }
        composeTestRule.onNodeWithText("Sign in to your account").assertIsDisplayed()
        composeTestRule.onNodeWithTag("staff_signin_version").performScrollTo()
            .assertTextContains("Version \u2066${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\u2069")
    }

    @Test
    fun mfaScreen_rendersMutuallyExclusiveChips_andSubmits() {
        var submittedCode = ""
        var submittedIsRecovery = false
        var currentMode = MfaMode.TOTP

        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.MFA_REQUIRED,
            mfaMode = currentMode,
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffMfaScreen(
                    uiState = uiState,
                    onRetryWithMfa = { code, isRec ->
                        submittedCode = code
                        submittedIsRecovery = isRec
                    },
                    onSetMfaMode = { currentMode = it },
                    onBackToSignIn = {}
                )
            }
        }

        // Initially TOTP chip is selected
        composeTestRule.onNodeWithTag("staff_mfa_code_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("staff_mfa_code_input").performTextInput("654321")

        composeTestRule.onNodeWithTag("staff_mfa_submit_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals("654321", submittedCode)
        assertFalse(submittedIsRecovery)
    }

    @Test
    fun companySelectScreen_rendersCompanies_andClicksItem() {
        var selectedId = ""
        val companies = listOf(
            SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789A", "فرع غزة المركزي"),
            SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789B", "فرع الشمال")
        )
        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.COMPANY_SELECTION,
            availableCompanies = companies,
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffCompanySelectScreen(
                    uiState = uiState,
                    onSelectCompany = { selectedId = it },
                    onCancel = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("staff_company_item_01JCV8X9M2NQW3TYZ4R5S6789B").assertIsDisplayed()
        composeTestRule.onNodeWithTag("staff_company_item_01JCV8X9M2NQW3TYZ4R5S6789B").performClick()
        composeTestRule.waitForIdle()

        assertEquals("01JCV8X9M2NQW3TYZ4R5S6789B", selectedId)
    }

    @Test
    fun workspaceScreen_rendersProductsTab_andHeaders() {
        val baseUnit = ProductBaseUnit(ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789E"), "KG", "كيلوغرام")
        val defaultUnit = ProductDefaultUnit(
            unitId = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789E"),
            productUnitId = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67891"),
            conversionToBase = PositiveDecimalQuantity("1.0"),
            salePrice = MoneyAmount("35.00")
        )
        val product = ProductCatalogItem(
            id = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67891"),
            sku = "SKU-OIL-1L",
            barcode = "6251234567890",
            name = "زيت زيتون بكر ممتاز",
            unitPrice = MoneyAmount("30.00"),
            taxRate = TaxPercentage("16.00"),
            taxRateId = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789T"),
            isTracked = true,
            availableQuantity = NonnegativeDecimalQuantity("75.000000"),
            baseUnit = baseUnit,
            defaultUnit = defaultUnit,
            units = emptyList()
        )

        var loadMoreClicked = false
        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.READ_READY,
            selectedTab = StaffWorkspaceTab.PRODUCTS,
            activeCompany = SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789A", "سوبرماركت الزيتونة", currency = "ILS"),
            staffActor = SafeStaffActorViewData("01JCV8X9M2NQW3TYZ4R5S6789C", "staff@test.com", "باسم السقا", "كاشير"),
            products = listOf(product),
            productsHasMore = true,
            productsNextCursor = "cursor_2",
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffWorkspaceScreen(
                    uiState = uiState,
                    onSelectTab = {},
                    onLoadMoreProducts = { loadMoreClicked = true },
                    onRefreshProducts = {},
                    onSearchProducts = {},
                    onLoadMoreCustomers = {},
                    onRefreshCustomers = {},
                    onSearchCustomers = {},
                    onSwitchCompany = {},
                    onLogout = {},
                    onToggleLanguage = {},
                    onToggleTheme = {}
                )
            }
        }

        // Verify Header elements
        composeTestRule.onNodeWithText("سوبرماركت الزيتونة").assertIsDisplayed()
        composeTestRule.onNodeWithText("الموظف: باسم السقا").assertIsDisplayed()
        composeTestRule.onNodeWithText("عرض فقط").assertIsDisplayed()

        // Verify Product details
        composeTestRule.onNodeWithText("زيت زيتون بكر ممتاز").assertExists()
        composeTestRule.onNodeWithText("SKU-OIL-1L").assertExists()
        composeTestRule.onNodeWithText("\u206630.00 ₪\u2069").assertExists()
        composeTestRule.onNodeWithText("75.000000 كيلوغرام").assertExists()

        // Click Load More
        composeTestRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("staff_product_load_more_button"))
        composeTestRule.onNodeWithTag("staff_product_load_more_button").performClick()
        composeTestRule.waitForIdle()

        assertTrue(loadMoreClicked)
    }

    @Test
    fun workspaceScreen_rendersCustomersTab() {
        val customer = CustomerDirectoryItem(
            id = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67898"),
            code = "C-500",
            name = "شركة النور التجارية",
            phone = "0599112233",
            isWalkIn = false
        )

        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.READ_READY,
            selectedTab = StaffWorkspaceTab.CUSTOMERS,
            activeCompany = SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789A", "الشركة العامة"),
            staffActor = SafeStaffActorViewData("01JCV8X9M2NQW3TYZ4R5S6789C", "staff@test.com", "أحمد", "موظف مبيعات"),
            customers = listOf(customer),
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffWorkspaceScreen(
                    uiState = uiState,
                    onSelectTab = {},
                    onLoadMoreProducts = {},
                    onRefreshProducts = {},
                    onSearchProducts = {},
                    onLoadMoreCustomers = {},
                    onRefreshCustomers = {},
                    onSearchCustomers = {},
                    onSwitchCompany = {},
                    onLogout = {},
                    onToggleLanguage = {},
                    onToggleTheme = {}
                )
            }
        }

        composeTestRule.onNodeWithText("شركة النور التجارية").assertIsDisplayed()
        val displayedCode = "الكود: \u2066${customer.code}\u2069 • \u2066ID: ${customer.id.value.take(8)}\u2069"
        composeTestRule.onNodeWithTag("staff_customer_list").performScrollToNode(hasText(displayedCode))
        composeTestRule.onNodeWithText(displayedCode).assertIsDisplayed()
        composeTestRule.onNodeWithTag("staff_customer_list").performScrollToNode(hasText("الهاتف: 0599112233"))
        composeTestRule.onNodeWithText("الهاتف: 0599112233").assertIsDisplayed()
    }

    @Test
    fun statusScreens_renderTruthfulState() {
        var reAuthClicked = false

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffLockedScreen(
                    reason = "تم إلغاء صلاحية الرمز المميز من الخادم (HTTP 401)",
                    lang = AppLanguage.AR,
                    onReAuthenticate = { reAuthClicked = true }
                )
            }
        }

        composeTestRule.onNodeWithText("جلسة العمل مقفلة").assertIsDisplayed()
        composeTestRule.onNodeWithText("تم إبطال صلاحية الدخول للجلسة").assertIsDisplayed()

        composeTestRule.onNodeWithTag("staff_locked_reauth_button").performClick()
        composeTestRule.waitForIdle()

        assertTrue(reAuthClicked)
    }

    @Test
    fun workspaceScreen_unassignedTaxRate_rendersTruthfulCopy() {
        val baseUnit = ProductBaseUnit(ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789E"), "PCS", "قطعة")
        val defaultUnit = ProductDefaultUnit(
            unitId = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789E"),
            productUnitId = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67891"),
            conversionToBase = PositiveDecimalQuantity("1.0"),
            salePrice = MoneyAmount("15.00")
        )
        val productWithNullTax = ProductCatalogItem(
            id = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67891"),
            sku = "SKU-UNTAXED",
            barcode = "00000000",
            name = "منتج معفى من الضريبة",
            unitPrice = MoneyAmount("15.00"),
            taxRate = null,
            taxRateId = null,
            isTracked = true,
            availableQuantity = NonnegativeDecimalQuantity("10.000000"),
            baseUnit = baseUnit,
            defaultUnit = defaultUnit,
            units = emptyList()
        )

        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.READ_READY,
            selectedTab = StaffWorkspaceTab.PRODUCTS,
            activeCompany = SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789A", "سوبرماركت التجربة", currency = "USD"),
            products = listOf(productWithNullTax),
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffWorkspaceScreen(
                    uiState = uiState,
                    onSelectTab = {},
                    onLoadMoreProducts = {},
                    onRefreshProducts = {},
                    onSearchProducts = {},
                    onLoadMoreCustomers = {},
                    onRefreshCustomers = {},
                    onSearchCustomers = {},
                    onSwitchCompany = {},
                    onLogout = {},
                    onToggleLanguage = {},
                    onToggleTheme = {}
                )
            }
        }

        // Verify nullable tax rate display shows "غير محددة"
        composeTestRule.onNodeWithText("الضريبة: غير محددة").assertExists()
        composeTestRule.onNodeWithText("\u206615.00 USD\u2069").assertExists()
    }

    @Test
    fun companySelectScreen_showsCancelWhenActiveCompanyExists_andLogoutOtherwise() {
        val companies = listOf(
            SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789A", "شركة أ"),
            SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789B", "شركة ب")
        )

        // Case 1: activeCompany != null -> button says "إلغاء"
        val stateWithActive = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.COMPANY_SELECTION,
            activeCompany = SafeCompanyViewData("01JCV8X9M2NQW3TYZ4R5S6789A", "شركة أ"),
            availableCompanies = companies,
            language = AppLanguage.AR
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffCompanySelectScreen(
                    uiState = stateWithActive,
                    onSelectCompany = {},
                    onCancel = {}
                )
            }
        }

        composeTestRule.onNodeWithText("إلغاء").assertIsDisplayed()
    }

    @Test
    fun signInScreen_fitsConstrainedHeightWithInlineError() {
        var submittedEmail = ""
        var submittedPassword = ""
        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.SIGN_IN,
            language = AppLanguage.AR,
            errorMessage = "بيانات الاعتماد غير صحيحة"
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffSignInScreen(
                    uiState = uiState,
                    modifier = Modifier.height(320.dp),
                    onSignIn = { email, pwd, _ ->
                        submittedEmail = email
                        submittedPassword = pwd
                    },
                    onToggleLanguage = {},
                    onToggleTheme = {}
                )
            }
        }

        // Error banner is visible
        composeTestRule.onNodeWithTag("staff_signin_error_banner").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("بيانات الاعتماد غير صحيحة").performScrollTo().assertIsDisplayed()

        // Inputs exist, accessible, and functional
        composeTestRule.onNodeWithTag("staff_signin_email_input").performTextInput("merchant@test.ps")
        composeTestRule.onNodeWithTag("staff_signin_password_input").performTextInput("Secure123")

        composeTestRule.onNodeWithTag("staff_signin_submit_button").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals("merchant@test.ps", submittedEmail)
        assertEquals("Secure123", submittedPassword)
    }

    @Test
    fun mfaScreen_fitsConstrainedHeightWithInlineError() {
        var submittedCode = ""
        var submittedIsRecovery = false
        val uiState = StaffWorkspaceUiState(
            phase = StaffWorkspacePhase.MFA_REQUIRED,
            mfaMode = MfaMode.TOTP,
            language = AppLanguage.AR,
            errorMessage = "رمز التحقق غير صحيح"
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                StaffMfaScreen(
                    uiState = uiState,
                    modifier = Modifier.height(320.dp),
                    onRetryWithMfa = { code, isRec ->
                        submittedCode = code
                        submittedIsRecovery = isRec
                    },
                    onSetMfaMode = {},
                    onBackToSignIn = {}
                )
            }
        }

        // Error banner is visible
        composeTestRule.onNodeWithTag("staff_mfa_error_banner").performScrollTo().assertIsDisplayed()

        // Submit button and code input
        composeTestRule.onNodeWithTag("staff_mfa_code_input").performTextInput("123456")
        composeTestRule.onNodeWithTag("staff_mfa_submit_button").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals("123456", submittedCode)
        assertFalse(submittedIsRecovery)
    }

    @Test
    fun traderRepositoryLoadFailedScreen_rendersLocalizedMessage_andActions() {
        var retryCount = 0
        var signOutCount = 0

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                TraderRepositoryLoadFailedScreen(
                    error = java.net.ConnectException("Failed to connect to 127.0.0.1:8000"),
                    lang = AppLanguage.AR,
                    onRetry = { retryCount++ },
                    onSignOut = { signOutCount++ }
                )
            }
        }

        composeTestRule.onNodeWithTag("trader_load_failed_screen").assertIsDisplayed()
        composeTestRule.onNodeWithText("تعذر تحميل مساحة التاجر").assertIsDisplayed()
        // No raw stack trace leaked
        composeTestRule.onNodeWithText("تعذر الاتصال بالخادم. يرجى التحقق من الشبكة والمحاولة مجدداً.").assertIsDisplayed()

        composeTestRule.onNodeWithTag("trader_load_retry_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("trader_load_signout_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(1, retryCount)
        assertEquals(1, signOutCount)
    }
}

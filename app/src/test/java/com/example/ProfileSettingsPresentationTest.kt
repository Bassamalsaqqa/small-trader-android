package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.SampleCatalog
import com.example.data.mobile.offline.OfflineQueueSummary
import com.example.data.mobile.offline.PendingCashSale
import com.example.data.mobile.outbox.OutboxStatus
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.BusinessInfo
import com.example.model.SaleDraft
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.ui.components.AccountBottomSheet
import com.example.ui.screens.BusinessSettingsScreen
import com.example.ui.screens.UserProfileScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h800dp-xhdpi")
class ProfileSettingsPresentationTest {
    @get:Rule val compose = createComposeRule()

    // Production repeats the actor name as username and the business name as branch.
    private fun staff(lang: AppLanguage, role: UserRole, currency: String): TraderUiState {
        val business = lang.tr("متجر الورد", "Rose Market")
        val actor = lang.tr("نور سالم", "Noor Salem")
        val session = UserSession(
            id = "staff", name = actor, username = actor, role = role,
            branchNameAr = business, branchNameEn = business, isDemoSession = false,
            permissions = when (role) {
                UserRole.OWNER -> emptySet()
                UserRole.MANAGER -> setOf("vendors.view", "reports.financial.view")
                UserRole.CASHIER -> setOf("customers.view")
            }
        )
        return TraderUiState(
            language = lang, currentSession = session, availableUsers = listOf(session),
            businessInfo = BusinessInfo(
                nameAr = business, nameEn = business, phone = "", taxNumber = "",
                defaultCurrency = currency, defaultCurrencyMinorUnits = if (currency == "JOD") 3 else 2
            )
        )
    }

    @Test
    fun accountMenuUsesTheSignedInPermissionsWithoutAnInferredRoleOrUnavailableActions() {
        val current = mutableStateOf(staff(AppLanguage.AR, UserRole.OWNER, "ILS"))
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = current.value.language.isRtl) {
                AccountBottomSheet(state = current.value, onDismissRequest = {}, onNavigateTo = {})
            }
        }
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
            compose.runOnIdle { current.value = staff(lang, UserRole.OWNER, "ILS") }
            compose.onNodeWithText(current.value.currentSession.name).assertIsDisplayed()
            compose.onNodeWithText(current.value.currentSession.role.label(lang)).assertDoesNotExist()
            compose.onNodeWithTag("account_sheet_profile_row").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("account_sheet_settings_row").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("account_sheet_reports_row").assertDoesNotExist()
            compose.onNodeWithTag("account_sheet_expenses_row").assertDoesNotExist()
            compose.runOnIdle { current.value = staff(lang, UserRole.MANAGER, "ILS") }
            compose.onNodeWithTag("account_sheet_reports_row").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("account_sheet_expenses_row").assertDoesNotExist()
        }
        compose.runOnIdle { current.value = current.value.copy(isScopeInvalidated = true) }
        compose.onNodeWithText(current.value.currentSession.name).assertDoesNotExist()
        compose.onNodeWithTag("account_sheet_reports_row").assertDoesNotExist()
    }

    @Test
    fun liveProfileShowsOneActorAndBusinessWithoutInferringGrantsOrOfferingDemoUsers() {
        val current = mutableStateOf(staff(AppLanguage.AR, UserRole.OWNER, "JOD"))
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = current.value.language.isRtl) {
                UserProfileScreen(current.value, onSwitchUser = { error("Live switch") })
            }
        }
        for (lang in AppLanguage.entries) {
            for (role in UserRole.entries) {
                val state = staff(lang, role, "JOD")
                compose.runOnIdle { current.value = state }
                compose.onNodeWithText(state.currentSession.name).assertIsDisplayed()
                val business = state.businessInfo.name(lang)
                compose.onNodeWithText(business).assertIsDisplayed()
                compose.onAllNodesWithText(business, substring = true).assertCountEquals(1)
                compose.onNodeWithText("@${state.currentSession.name}").assertDoesNotExist()
                for (claim in listOf(
                    role.label(lang), lang.tr("نطاق الصلاحيات التشغيلية", "Operational Role & Scope"),
                    lang.tr("صلاحيات إدارية كاملة", "Full Owner Administrative Access"),
                    lang.tr("صلاحيات إدارة المبيعات والمخزون", "Sales & Inventory Management Access"),
                    lang.tr("صلاحيات نقطة البيع والتحصيل", "Cashier POS & Collection Access"),
                    lang.tr("إدارة الفواتير", "Invoicing"), lang.tr("سداد الموردين", "Suppliers"),
                    lang.tr("التقارير الشاملة", "Full Reports"),
                    lang.tr("تفاصيل الصلاحيات وأداة التبديل", "Permission Details & Role Switcher"),
                    lang.tr("تبديل المستخدم التجريبي", "Switch demo user")
                )) compose.onNodeWithText(claim).assertDoesNotExist()
                compose.onNodeWithTag("demo_role_switcher_card").assertDoesNotExist()
                compose.onNodeWithTag("switch_role_staff").assertDoesNotExist()
            }
        }
        compose.runOnIdle { current.value = current.value.copy(isScopeInvalidated = true) }
        compose.onNodeWithText(current.value.currentSession.name).assertDoesNotExist()
        compose.onNodeWithText("JOD", substring = true).assertDoesNotExist()
    }

    private fun openSignOut() {
        compose.onNodeWithTag("user_profile_screen").performScrollToNode(hasTestTag("profile_sign_out"))
        compose.onNodeWithTag("profile_sign_out").assertIsEnabled().performClick()
    }

    @Test
    fun signOutWarnsAboutSavedDraftsWithAnEmptyBasketAtLargeType() = checkSignOutWarnings()

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun shortLandscapeKeepsSignOutWarningsAndBothActionsReachable() = checkSignOutWarnings()

    private fun checkSignOutWarnings() {
        val draft = SaleDraft("a", "مسودة", "Draft", "", listOf(BasketItem(SampleCatalog.initialProducts.first(), 1)))
        val queue = OfflineQueueSummary(listOf(PendingCashSale("LOCAL-1", BigDecimal.ONE, "ILS", OutboxStatus.PENDING)))
        val current = mutableStateOf(staff(AppLanguage.AR, UserRole.CASHIER, "ILS"))
        var signedOut = 0
        compose.setContent {
            val state = current.value
            SmallTraderTheme(darkTheme = false, isRtl = state.language.isRtl) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    UserProfileScreen(state, onSwitchUser = {}, onSignOut = { signedOut++ })
                }
            }
        }
        for (lang in AppLanguage.entries) {
            val before = signedOut
            val state = staff(lang, UserRole.CASHIER, "ILS").copy(
                savedDrafts = listOf(draft, draft.copy(id = "b")), offlineQueue = queue
            )
            compose.runOnIdle { current.value = state }
            openSignOut()
            compose.onNodeWithText(lang.tr(
                "ستفقد مسودات البيع المحفوظة في هذه الجلسة (\u20662\u2069).",
                "Saved sale drafts from this session (\u20662\u2069) will be lost."
            )).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(lang.tr("ستفقد أي تعديلات غير محفوظة.", "Any unsaved edits will be lost."))
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(lang.tr("السلة الحالية", "current basket"), substring = true).assertDoesNotExist()
            compose.onNodeWithText(lang.tr(
                "ستبقى المبيعات المعلّقة (\u20661\u2069) على هذا الجهاز.",
                "Pending sales (\u20661\u2069) will stay on this device."
            )).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(lang.tr(
                "لمراجعة المبيعات، سجّل الدخول مجددًا بنفس الحساب والمتجر.",
                "Sign back in to the same account and store to review sales."
            )).performScrollTo().assertIsDisplayed()
            val cancel = compose.onNodeWithTag("profile_sign_out_cancel")
            val confirm = compose.onNodeWithTag("profile_sign_out_confirm")
            confirm.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            cancel.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
            confirm.assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(before, signedOut)
                current.value = state.copy(basket = draft.items, savedDrafts = listOf(draft), offlineQueue = null)
            }
            openSignOut()
            compose.onNodeWithText(lang.tr("السلة الحالية", "current basket"), substring = true)
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("(\u20661\u2069)", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(lang.tr("المبيعات المعلّقة", "Pending sales"), substring = true).assertDoesNotExist()
            confirm.assertIsDisplayed().assertIsEnabled().performClick()
            confirm.assertDoesNotExist()
            compose.runOnIdle { assertEquals(before + 1, signedOut) }
        }
    }

    @Test
    fun draftResumeBlocksSignOutAndAHeldSaleIsNotALostBasket() {
        val state = staff(AppLanguage.EN, UserRole.CASHIER, "ILS").copy(
            basket = listOf(BasketItem(SampleCatalog.initialProducts.first(), 1)),
            isPaymentUnverifiedHold = true, offlineQueueUnavailable = true
        )
        val current = mutableStateOf(state)
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = false) {
                UserProfileScreen(current.value, onSwitchUser = {}, onSignOut = { error("Unexpected sign-out") })
            }
        }
        openSignOut()
        compose.onNodeWithText("current basket", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Saved sale drafts", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Could not check pending sales.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Check the previous sale. Do not enter it again.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("profile_sign_out_cancel").performClick()
        compose.runOnIdle { current.value = state.copy(isPaymentUnverifiedHold = false, offlineQueueUnavailable = false) }
        openSignOut()
        compose.runOnIdle { current.value = current.value.copy(isResumingDraft = true) }
        compose.onNodeWithTag("profile_sign_out_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("profile_sign_out_cancel").assertIsEnabled().performClick()
        compose.onNodeWithTag("profile_sign_out").assertIsNotEnabled()
    }

    @Test
    fun demoSwitchUsesSelectedUserAndDisappearsEvenWithAStaleDemoList() {
        val demo = TraderUiState(language = AppLanguage.AR)
        val current = mutableStateOf(demo)
        var switched: UserSession? = null
        compose.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                UserProfileScreen(current.value, onSwitchUser = { switched = it })
            }
        }
        compose.onNodeWithText("تبديل المستخدم التجريبي").performClick()
        compose.onNodeWithTag("demo_role_switcher_card").assertIsDisplayed()
        compose.onNodeWithTag("switch_role_${demo.currentSession.id}").assertIsSelected()
        val cashier = demo.availableUsers.single { it.role == UserRole.CASHIER }
        compose.onNodeWithTag("switch_role_${cashier.id}").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(cashier, switched)
            current.value = staff(AppLanguage.AR, UserRole.CASHIER, "USD")
                .copy(availableUsers = demo.availableUsers)
        }
        compose.onNodeWithText("نور سالم").assertIsDisplayed()
        compose.onNodeWithTag("demo_role_switcher_card").assertDoesNotExist()
        compose.onNodeWithText("تبديل المستخدم التجريبي").assertDoesNotExist()
        compose.onNodeWithTag("switch_role_${cashier.id}").assertDoesNotExist()
    }

    @Test
    fun profileAndSettingsUseTheBusinessCurrencyAndInstalledVersionInBothDirections() {
        val current = mutableStateOf(staff(AppLanguage.AR, UserRole.CASHIER, "JOD"))
        val settings = mutableStateOf(false)
        compose.setContent {
            val state = current.value
            SmallTraderTheme(darkTheme = false, isRtl = state.language.isRtl) {
                val large = Density(LocalDensity.current.density, fontScale = 2f)
                CompositionLocalProvider(LocalDensity provides large) {
                    if (settings.value) BusinessSettingsScreen(state, onToggleTheme = {}, onToggleLanguage = {})
                    else UserProfileScreen(state, onSwitchUser = {})
                }
            }
        }
        for (lang in AppLanguage.entries) {
            for (code in listOf("JOD", "ILS", "")) {
                for (showSettings in listOf(false, true)) {
                    compose.runOnIdle {
                        current.value = staff(lang, UserRole.CASHIER, code)
                        settings.value = showSettings
                    }
                    val value = if (code.isBlank()) lang.tr("غير متاحة", "Unavailable") else "\u2066$code\u2069"
                    val layouts = mutableListOf<TextLayoutResult>()
                    compose.onNodeWithText(lang.tr("العملة الأساسية", "Base currency") + " · " + value)
                        .assertIsDisplayed()
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                    val layout = layouts.single()
                    assertFalse(
                        "$lang / $code / settings=$showSettings lines=${layout.lineCount} size=${layout.size}",
                        layout.hasVisualOverflow
                    )
                    compose.onNodeWithText("₪", substring = true).assertDoesNotExist()
                    compose.onNodeWithText(current.value.businessInfo.name(lang)).assertIsDisplayed()
                    val version = lang.tr("إصدار التطبيق", "App version") +
                        " \u2066${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\u2069"
                    val screen = if (showSettings) "business_settings_screen" else "user_profile_screen"
                    compose.onNodeWithTag(screen).performScrollToNode(hasText(version))
                    compose.onNodeWithText(version).assertIsDisplayed()
                    compose.onNodeWithTag("settings_open_printer_button").assertDoesNotExist()
                }
            }
        }
    }

    @Test
    fun settingsOmitMissingContactsAndKeepLocalPreferencesUsable() {
        val state = mutableStateOf(staff(AppLanguage.EN, UserRole.MANAGER, "USD"))
        compose.setContent {
            val current = state.value
            SmallTraderTheme(darkTheme = current.isDarkTheme, isRtl = current.language.isRtl) {
                BusinessSettingsScreen(
                    current,
                    onToggleTheme = { state.value = current.copy(isDarkTheme = !current.isDarkTheme) },
                    onToggleLanguage = { state.value = current.copy(language = AppLanguage.AR) }
                )
            }
        }
        compose.onNodeWithTag("settings_phone_text").assertDoesNotExist()
        compose.onNodeWithTag("settings_tax_id_text").assertDoesNotExist()
        compose.onNodeWithTag("settings_theme_chip").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("settings_language_chip").performClick()
        compose.onNodeWithText("العملة الأساسية · \u2066USD\u2069").assertIsDisplayed()
        compose.runOnIdle {
            state.value = state.value.copy(
                businessInfo = state.value.businessInfo.copy(phone = "+123456789", taxNumber = "00123")
            )
        }
        compose.onNodeWithText("\u2066+123456789\u2069", substring = true).assertIsDisplayed()
        compose.onNodeWithText("\u206600123\u2069", substring = true).assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(isScopeInvalidated = true) }
        compose.onNodeWithText("Rose Market").assertDoesNotExist()
        compose.onNodeWithText("USD", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("settings_phone_text").assertDoesNotExist()
        compose.onNodeWithTag("settings_tax_id_text").assertDoesNotExist()
    }
}

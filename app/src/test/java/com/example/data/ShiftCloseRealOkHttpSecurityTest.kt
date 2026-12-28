package com.example.data

import android.content.Context
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.example.SmallTraderApp
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonBoolean
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.merchantread.MerchantReadTokenProvider
import com.example.data.mobile.merchantread.LiveShiftSummary
import com.example.data.mobile.merchantread.ShiftCloseResponse
import com.example.data.mobile.merchantread.ShiftSummaryReportResponse
import com.example.data.mobile.outbox.OutboxDatabase
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.RoomMerchantCommandStore
import com.example.data.mobile.outbox.OutboxRepositoryImpl
import com.example.data.mobile.outbox.OutboxPayloadCipher
import com.example.data.mobile.outbox.OutboxStatus
import com.example.data.mobile.sync.SaleSyncGateway
import com.example.data.mobile.sync.SyncStatusOutcome
import com.example.data.mobile.sync.SyncSubmitOutcome
import com.example.data.mobile.sync.ServerSaleAck
import com.example.data.mobile.contract.PayloadDigest
import com.example.data.mobile.contract.v2.OnlineSaleIntentProfile
import com.example.data.mobile.readclient.ApprovedCashAccount
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.InvoiceRecord
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.TraderScreen
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.model.WesternFormatters
import com.example.ui.screens.FinancialReportsScreen
import com.example.ui.screens.ShiftCloseDialog
import com.example.ui.theme.OnCardSurfaceDark
import com.example.ui.theme.OnCardSurfaceLight
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShiftCloseRealOkHttpSecurityTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var dbFile: File
    private var server: MockWebServer? = null
    private var baseOrigin: String = ""
    private val cryptoEngine = JvmAesGcmCryptoEngine()

    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val cashAccountId = ServerUlid.parse("01JMB000000000000000000004")
    private val validToken = "1|sanctum_valid_token_test_1234567890_abcdef"
    private val validScope = CurrentAuthScope(companyId, actorId, deviceId, token = validToken, generation = 1L)

    private var reviewDay = "2026-11-23"
    private val drawerB = "01JMB000000000000000000006"
    private var reviewedDrawer: String? = cashAccountId.value
    private var denyShift = false

    private fun summaryBody() = """{
        "company_id":"${companyId.value}","shift_date":"$reviewDay",
        "approved_cash_account_id":${reviewedDrawer?.let { "\"$it\"" } ?: "null"},
        "currency":"ILS","currency_minor_units":2,"opening_float":"0.00",
        "cash_sales":"0.00","cash_collections":"0.00","cash_disbursements":"0.00",
        "operating_expenses":"0.00","expected_cash":"${if (reviewedDrawer == drawerB) "200.00" else "100.00"}","sales_count":0
    }""".trimIndent()

    private fun summaryClient() = MerchantReadClient(
        object : ReadClientTransport {
            override fun execute(request: TransportRequest) = when {
                request.path.endsWith("/home") -> TransportResponse(403, body = "{}")
                request.path.endsWith("/treasury") -> TransportResponse(200,
                    body = """{"company_id":"${companyId.value}","cash_accounts":[],"bank_accounts":[]}""")
                denyShift -> TransportResponse(403, body = "{}")
                else -> TransportResponse(200, body = summaryBody())
            }
        }, "https://api.example.com", tokenProvider = MerchantReadTokenProvider { _, _ -> validToken }
    )

    private fun receipt(day: String, count: String) = """{
        "success":true,"observation_recorded":true,"is_shift_closed":false,
        "id":"01JCV8X9M2NQW3TYZ4R5S6789X","shift_closure_id":"01JCV8X9M2NQW3TYZ4R5S6789X",
        "shift_date":"$day","currency":"ILS","currency_minor_units":2,"expected_cash":"$count",
        "counted_cash":"$count","variance":"0.00","variance_status":"EXACT","closed_at":"${day}T19:00:00Z"
    }""".trimIndent()

    private fun absent(key: String) = """{"version":"v1","status":"not_recorded","company_id":"${companyId.value}",
        "idempotency_key":"$key","cash_account_id":"${cashAccountId.value}","shift_date":"2026-11-23",
        "reviewed_cash":"100.00","currency":"ILS","currency_minor_units":2,"notes":"evening"}"""

    private fun reply(body: String, status: Int = 200) {
        server!!.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body))
    }

    private suspend fun TraderViewModel.confirm(count: String? = null, notes: String? = null): Result<ShiftCloseResponse> {
        val done = CompletableDeferred<Result<ShiftCloseResponse>>()
        closeShift(count, notes) { done.complete(it) }
        return withTimeout(5_000) { done.await() }
    }

    private fun showReports(vm: TraderViewModel) {
        vm.navigateTo(TraderScreen.FINANCIAL_REPORTS)
        composeTestRule.setContent { SmallTraderApp(vm) }
        waitForReportRefresh {
            vm.uiState.value.readStatus[TraderScreen.FINANCIAL_REPORTS] == ReadStatus.READY
        }
        composeTestRule.onNodeWithTag("financial_reports_screen")
            .performScrollToNode(hasTestTag("open_shift_close_dialog_button"))
    }

    // Report entry and direct refreshes queue ViewModel work on Robolectric's paused main looper.
    private fun waitForReportRefresh(condition: () -> Boolean) {
        composeTestRule.waitUntil(5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            condition()
        }
    }

    private fun checkResult(vm: TraderViewModel, text: String) {
        composeTestRule.waitUntil(5_000) { !vm.uiState.value.isShiftCloseDialogOpen }
        composeTestRule.onNodeWithTag("shift_close_status_text").assertIsDisplayed()
            .assert(hasText(text, substring = true))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        for (secret in listOf(cashAccountId.value, drawerB, "evening", "shiftclose-legacy")) {
            composeTestRule.onNodeWithText(secret, substring = true).assertDoesNotExist()
        }
        assertNull(vm.uiState.value.lastScannedBannerAr)
        assertNull(vm.uiState.value.lastScannedBannerEn)
    }

    @Test fun freshCountConfirmedAfterSameDayReassignment() = checkFreshResult(true)
    @Test fun freshCountAbsentAfterSameDayReassignment() = checkFreshResult(false)

    private fun checkFreshResult(recorded: Boolean) = runBlocking {
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(OkHttpTransport(baseOrigin, allowHttpLoopback = true), baseOrigin) { validToken },
            companyId, actorId, deviceId, authScopeProvider = { validScope }, merchantReadClient = summaryClient()
        )
        val vm = TraderViewModel(repo, AppLanguage.EN)
        try {
            showReports(vm)
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
            composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("100.00")
            val review = vm.uiState.value
            assertNull(review.activeShiftCloseDraft)
            assertEquals(cashAccountId, review.shiftCloseReview?.approvedCashAccountId)
            val key = "shiftclose-${review.draftShiftCloseOperationId}"
            // Only the follow-up summary changes. The original review is still valid for submission.
            reviewedDrawer = drawerB
            reply(if (recorded) receipt(reviewDay, "100.00") else absent(key).replace("\"evening\"", "null"))
            composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
            checkResult(vm, if (recorded) "Count saved." else "The previous count wasn’t recorded.")
            assertEquals(drawerB, vm.uiState.value.liveShiftSummary?.approvedCashAccountId?.value)
            assertNull(vm.uiState.value.shiftCloseSuccessSnapshot)
            composeTestRule.onNodeWithTag("shift_close_status_text")
                .assert(hasText("Count date \u20662026-11-23\u2069", substring = true))
                .assert(hasText("Different from the current drawer", substring = true))
            composeTestRule.onNodeWithTag("shift_cash_variance_text").assertDoesNotExist()
            composeTestRule.onNodeWithText("Counted cash", substring = true).assertDoesNotExist()
            composeTestRule.runOnIdle { vm.setLanguage(AppLanguage.AR) }
            checkResult(vm, if (recorded) "تم حفظ العدّ." else "لم يُسجّل العدّ السابق.")
            composeTestRule.onNodeWithTag("shift_close_status_text")
                .assert(hasText("تاريخ العدّ \u20662026-11-23\u2069", substring = true))
                .assert(hasText("صندوق مختلف عن الحالي", substring = true))

            reviewDay = "2026-11-24"
            reviewedDrawer = null
            repo.refreshShiftSummary().getOrThrow()
            waitForReportRefresh { vm.uiState.value.liveShiftSummary?.shiftDate == reviewDay }
            checkResult(vm, "تعذّرت مقارنة الصندوقين")
            composeTestRule.onNodeWithTag("shift_close_status_text")
                .assert(hasText("تاريخ العدّ \u20662026-11-23\u2069", substring = true))
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertDoesNotExist()
            denyShift = true
            assertTrue(repo.refreshShiftSummary().isFailure)
            waitForReportRefresh { vm.uiState.value.reportAccessDenied }
            assertNull(vm.uiState.value.countFeedback)
            composeTestRule.onNodeWithTag("shift_close_status_text").assertDoesNotExist()
            assertEquals(1, server!!.requestCount)
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
        }
    }

    @Test fun reportsShowVerifiedLegacyDateOnReassignedDrawer() = checkLegacyResult(true)
    @Test fun reportsShowProvenAbsenceOnSameDrawer() = checkLegacyResult(false)

    private fun assertRecoverySummary(language: AppLanguage, dark: Boolean, count: String, notes: String) {
        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("shift_close_notes_input").assertDoesNotExist()
        composeTestRule.onNodeWithText(language.tr("النقد المعدود", "Counted cash")).assertExists()
        composeTestRule.onNodeWithText(language.tr("ملاحظات العدّ", "Count notes")).assertExists()
        val digits = count.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
        for ((tag, text) in listOf(
            "shift_close_saved_cash" to "\u2066$digits.${count.substringAfter('.')} ₪\u2069",
            "shift_close_saved_notes" to notes
        )) {
            val node = composeTestRule.onNodeWithTag(tag).performScrollTo()
                .assertIsDisplayed().assertIsEnabled().assertTextEquals(text)
            assertFalse(node.fetchSemanticsNode().config.contains(SemanticsActions.SetText))
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val input = layouts.single().layoutInput
            assertEquals(if (dark) OnCardSurfaceDark else OnCardSurfaceLight, input.style.color)
            assertEquals(if (language.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr, input.layoutDirection)
        }
    }

    private fun checkLegacyResult(recorded: Boolean) = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        seedLegacy(store, "100.00", "evening")
        reviewDay = "2026-11-25"
        if (recorded) reviewedDrawer = drawerB
        var scope = validScope
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(OkHttpTransport(baseOrigin, allowHttpLoopback = true), baseOrigin) { validToken },
            companyId, actorId, deviceId, commandStore = store, authScopeProvider = { scope },
            merchantReadClient = summaryClient()
        )
        val vm = TraderViewModel(repo, AppLanguage.EN)
        try {
            showReports(vm)
            val saved = "Saved count date \u20662026-11-23\u2069"
            val relation = if (recorded) "Different from the current drawer" else "Same as the current drawer"
            composeTestRule.onNodeWithTag("shift_close_status_text").assert(hasText(saved, substring = true))
                .assert(hasText(relation, substring = true))
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
            composeTestRule.onNodeWithTag("shift_close_recovering_banner").assertIsDisplayed()
            composeTestRule.onNodeWithTag("shift_close_saved_context").assert(hasText(saved, substring = true))
                .assert(hasText(relation, substring = true)).assertIsDisplayed()
            composeTestRule.onNodeWithTag("shift_close_dialog_expected_cash").assertDoesNotExist()
            composeTestRule.onNodeWithText(cashAccountId.value, substring = true).assertDoesNotExist()
            composeTestRule.onNodeWithText(drawerB, substring = true).assertDoesNotExist()
            assertRecoverySummary(AppLanguage.EN, vm.uiState.value.isDarkTheme, "100.00", "evening")
            composeTestRule.runOnIdle { vm.setLanguage(AppLanguage.AR) }
            assertRecoverySummary(AppLanguage.AR, vm.uiState.value.isDarkTheme, "100.00", "evening")
            composeTestRule.runOnIdle { vm.setLanguage(AppLanguage.EN) }
            reply("{}", 503)
            composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
            composeTestRule.waitUntil(5_000) {
                composeTestRule.onAllNodesWithText("Count unconfirmed.", substring = true).fetchSemanticsNodes().size == 1
            }
            composeTestRule.onNodeWithTag("cancel_shift_close_button").performClick()
            checkResult(vm, "Count unconfirmed.")
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performScrollTo().performClick()
            composeTestRule.onNodeWithText("Count unconfirmed.", substring = true).assertDoesNotExist()
            reply(if (recorded) receipt("2026-11-24", "100.00") else absent("shiftclose-legacy"))
            composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
            checkResult(vm, if (recorded) "Previous count confirmed." else "The previous count wasn’t recorded.")
            composeTestRule.onNodeWithTag("shift_close_status_text").assert(hasText(saved, substring = true))
                .assert(hasText(relation, substring = true))
            composeTestRule.onNodeWithText("Recorded for \u20662026-11-24\u2069", substring = true)
                .apply { if (recorded) assertIsDisplayed() else assertDoesNotExist() }
            composeTestRule.onNodeWithTag("shift_cash_variance_text").assertDoesNotExist()
            composeTestRule.onNodeWithText("Current shift \u20662026-11-25\u2069").assertExists()
            composeTestRule.runOnIdle { vm.setLanguage(AppLanguage.AR) }
            checkResult(vm, if (recorded) "تأكّدنا من تسجيل العدّ السابق." else "لم يُسجّل العدّ السابق.")
            composeTestRule.onNodeWithTag("shift_close_status_text")
                .assert(hasText("تاريخ العدّ المحفوظ \u20662026-11-23\u2069", substring = true))
                .assert(hasText(if (recorded) "صندوق مختلف عن الحالي" else "الصندوق الحالي نفسه", substring = true))
            if (recorded) composeTestRule.onNodeWithText("سُجّل ليوم \u20662026-11-24\u2069", substring = true)
                .assertIsDisplayed()
            assertEquals(2, server!!.requestCount)
            if (recorded) {
                scope = validScope.copy(companyId = actorId, generation = 2)
                composeTestRule.runOnIdle { vm.openShiftCloseDialog(true) }
                assertTrue(vm.uiState.value.isScopeInvalidated)
            } else {
                composeTestRule.runOnIdle { vm.navigateBack() }
                composeTestRule.runOnIdle { vm.navigateTo(TraderScreen.FINANCIAL_REPORTS) }
            }
            assertNull(vm.uiState.value.countFeedback)
            composeTestRule.onNodeWithText("تاريخ العدّ المحفوظ", substring = true).assertDoesNotExist()
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
            db.close()
        }
    }

    @Test fun dismissedFailureStaysOnReportsUntilAnotherAttempt() {
        val demo = OfflineDemoTraderRepository()
        val repo = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(
                isDemoSession = false, permissions = setOf("reports.financial.view"))
            override val shiftSummaryFlow = kotlinx.coroutines.flow.MutableStateFlow<ShiftSummaryReportResponse?>(
                ShiftSummaryReportResponse.fromStrictJson(StrictJsonParser.parseObject(summaryBody())))
            override suspend fun closeShift(countedCash: BigDecimal, notes: String?, cashAccountId: String?,
                commandId: String, reviewedShift: LiveShiftSummary?) =
                Result.failure<ShiftCloseResponse>(IllegalStateException("private diagnostic"))
        }
        val vm = TraderViewModel(repo, AppLanguage.EN)
        try {
            showReports(vm)
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
            composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("10")
            composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
            composeTestRule.waitUntil(5_000) { vm.uiState.value.countFeedback != null }
            composeTestRule.runOnIdle { vm.navigateBack() }
            checkResult(vm, "Couldn’t record the count.")
            composeTestRule.onNodeWithText("private diagnostic", substring = true).assertDoesNotExist()
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performScrollTo().performClick()
            assertNull(vm.uiState.value.countFeedback)
            composeTestRule.onNodeWithText("Couldn’t record the count.", substring = true).assertDoesNotExist()
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test fun midnightSameDrawerRecorded() = midnight(reassigned = false, recorded = true)
    @Test fun midnightSameDrawerAbsent() = midnight(reassigned = false, recorded = false)
    @Test fun midnightNewDrawerRecorded() = midnight(reassigned = true, recorded = true)
    @Test fun midnightNewDrawerAbsent() = midnight(reassigned = true, recorded = false)

    private fun midnight(reassigned: Boolean, recorded: Boolean) = runBlocking {
        fun openDb() = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        fun repository(store: RoomMerchantCommandStore) = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(OkHttpTransport(baseOrigin, allowHttpLoopback = true), baseOrigin) { validToken },
            companyId, actorId, deviceId, commandStore = store, authScopeProvider = { validScope },
            merchantReadClient = summaryClient()
        )
        val firstDb = openDb()
        val first = repository(RoomMerchantCommandStore(firstDb, cryptoEngine))
        first.refreshShiftSummary().getOrThrow()
        val id = first.getDraftOperationId("shift_close")
        val key = "shiftclose-$id"
        reply("""{"message":"$key"}""", 503)
        assertTrue(first.closeShift(BigDecimal("100.00"), " evening ", commandId = id).isFailure)
        val original = server!!.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(key, original.getHeader("Idempotency-Key"))
        val submitted = original.body.readUtf8()
        assertEquals(CommandStatus.UNKNOWN_ACK, first.getActiveDraftRecord("shift_close")!!.status)
        first.close()
        firstDb.close()

        reviewDay = "2026-11-24"
        if (reassigned) reviewedDrawer = drawerB
        val db = openDb()
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        val repo = repository(store)
        repo.refreshShiftSummary().getOrThrow()
        val vm = TraderViewModel(repo)
        try {
            vm.openShiftCloseDialog(true)
            assertTrue(vm.uiState.value.isShiftCloseRecovering)
            assertEquals(id, vm.uiState.value.draftShiftCloseOperationId)
            reply(if (recorded) receipt("2026-11-23", "100.00") else absent(key))
            val result = vm.confirm()
            assertEquals(recorded, result.isSuccess)
            if (recorded) assertEquals("2026-11-23", result.getOrThrow().shiftDate)
            val check = server!!.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals(key, check.getHeader("Idempotency-Key"))
            assertNull(check.getHeader("X-Shift-Review"))
            assertTrue(submitted.contains("submit_v1"))
            assertEquals(submitted.replace("submit_v1", "verify_v1"), check.body.readUtf8())
            val terminal = store.findCommand(companyId.value, actorId.value, deviceId.value, key)!!
            assertEquals(if (recorded) CommandStatus.COMPLETED else CommandStatus.FAILED, terminal.status)
            assertNull(repo.getLatestCompletedShiftClose())
            val released = vm.uiState.value
            assertFalse(released.isShiftCloseRecovering || released.isShiftCloseDialogOpen)
            assertNull(released.shiftCloseSuccessSnapshot)
            assertEquals("", released.shiftCloseCountedCashInput)
            assertEquals("", released.shiftCloseNotesInput)
            assertNotEquals(id, released.draftShiftCloseOperationId)
            assertEquals(2, server!!.requestCount)

            vm.openShiftCloseDialog(true)
            reply(receipt(reviewDay, "200.00"))
            assertTrue(vm.confirm("200.00").isSuccess)
            val next = server!!.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("shiftclose-${released.draftShiftCloseOperationId}", next.getHeader("Idempotency-Key"))
            val fields = StrictJsonParser.parseObject(next.body.readUtf8()).properties
            assertEquals("submit_v1", fields.getValue("shift_review").asString())
            assertEquals(reviewDay, fields.getValue("shift_date").asString())
            assertEquals(reviewedDrawer, fields.getValue("cash_account_id").asString())
            assertEquals("200.00", fields.getValue("reviewed_cash").asString())
            assertFalse("notes" in fields)
            assertEquals(3, server!!.requestCount)
            assertEquals("200.00", repo.getLatestCompletedShiftClose()!!.countedCash.toPlainString())
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
            db.close()
        }
    }

    @Test fun staleDialogAndOldSummaryCannotRetargetTheCount() = runBlocking {
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val repo = ProductionTraderRepository.forTesting(MobileMerchantApiClient(transport, baseOrigin) { validToken },
            companyId, actorId, deviceId, authScopeProvider = { validScope }, merchantReadClient = summaryClient())
        repo.refreshShiftSummary().getOrThrow()
        val vm = TraderViewModel(repo)
        try {
            showReports(vm)
            composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
            reviewedDrawer = drawerB
            repo.refreshShiftSummary().getOrThrow()
            assertTrue(vm.confirm("100.00").isFailure)
            checkResult(vm, "حدّث التقرير وراجع الصندوق قبل إعادة العدّ.")
            assertFalse(repo.isDraftRecovering("shift_close"))
            assertTrue(repo.closeShift(BigDecimal("100.00"), cashAccountId = cashAccountId.value).isFailure)
            reviewedDrawer = null
            repo.refreshShiftSummary().getOrThrow()
            assertTrue(repo.closeShift(BigDecimal("100.00")).isFailure)
            assertEquals(0, server!!.requestCount)
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
        }
    }

    @Test fun staleSubmitSealedWithoutNotesRequiresANewReview() = runBlocking {
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val repo = ProductionTraderRepository.forTesting(MobileMerchantApiClient(transport, baseOrigin) { validToken },
            companyId, actorId, deviceId, authScopeProvider = { validScope }, merchantReadClient = summaryClient())
        repo.refreshShiftSummary().getOrThrow()
        val id = repo.getDraftOperationId("shift_close")
        val key = "shiftclose-$id"
        reviewedDrawer = drawerB
        reply(absent(key).replace("\"evening\"", "null"))
        assertTrue(repo.closeShift(BigDecimal("100.00"), "\u200B\u200F", commandId = id).isFailure)
        assertFalse(repo.isDraftRecovering("shift_close"))
        assertNotEquals(id, repo.getDraftOperationId("shift_close"))
        val first = StrictJsonParser.parseObject(server!!.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())
        assertEquals(cashAccountId.value, first.require("cash_account_id").asString())
        assertNull(first["notes"])
        assertTrue(repo.closeShift(BigDecimal("100.00"), commandId = id).isFailure)
        assertEquals(1, server!!.requestCount)

        // Both half-cent values round away from zero. The exact ledger balance was 100.005.
        reply(receipt(reviewDay, "101.00").replace("\"expected_cash\":\"101.00\"", "\"expected_cash\":\"100.01\"")
            .replace("\"variance\":\"0.00\"", "\"variance\":\"1.00\"").replace("EXACT", "OVERAGE"))
        assertTrue(repo.closeShift(BigDecimal("101.00"), commandId = repo.getDraftOperationId("shift_close")).isSuccess)
        val next = server!!.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(drawerB, StrictJsonParser.parseObject(next.body.readUtf8()).require("cash_account_id").asString())
        assertNotEquals(key, next.getHeader("Idempotency-Key"))
        assertEquals(2, server!!.requestCount)
        repo.close()
    }

    private fun seedLegacy(store: RoomMerchantCommandStore, count: String, notes: String): ByteArray {
        val bytes = CanonicalJsonSerializer.serializeToUtf8Bytes(StrictJsonParser.parseObject("""{
            "counted_cash":"$count","cash_account_id":"${cashAccountId.value}","shift_date":"2026-11-23",
            "currency":"ILS","currency_minor_units":2,"notes":"$notes"}"""))
        val digest = "sha256:" + java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        store.recordPendingCommand(companyId.value, "legacy", actorId.value, deviceId.value, "shift.close", "shiftclose-legacy", digest, bytes)
        assertTrue(store.transitionStatus(companyId.value, "legacy", CommandStatus.PENDING, CommandStatus.SUBMITTED))
        return bytes
    }

    @Test fun legacyUndatedPostRecordedAfterMidnightRestoresActualDate() =
        resolveLegacy("100.00", "\u200Fجرد\u200B المساء\u200B", recorded = true)

    @Test fun legacyOversizedCountCanBeProvenAbsentWithoutResubmission() =
        resolveLegacy("100000000000000.00", "\u200F\u200B", recorded = false, expectedNotes = "—")

    @Test fun legacyVerificationDoesNotApplyTheEditorLengthLimit() =
        resolveLegacy("1".repeat(65) + ".00", "\u200B", recorded = false, expectedNotes = "—")

    private fun resolveLegacy(
        count: String, notes: String, recorded: Boolean, expectedNotes: String = notes
    ) = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        val bytes = seedLegacy(store, count, notes)
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(OkHttpTransport(baseOrigin, allowHttpLoopback = true), baseOrigin) { validToken },
            companyId, actorId, deviceId, commandStore = store, authScopeProvider = { validScope },
            merchantReadClient = summaryClient()
        )
        reviewDay = "2026-11-24"
        repo.refreshShiftSummary().getOrThrow()
        val vm = TraderViewModel(repo)
        try {
            val key = "shiftclose-legacy"
            val original = repo.getActiveDraftRecord("shift_close")!!
            vm.openShiftCloseDialog(true)
            vm.setDarkTheme(true)
            vm.setLanguage(AppLanguage.EN)
            composeTestRule.setContent {
                val state = vm.uiState.collectAsState().value
                if (state.isShiftCloseDialogOpen && state.isShiftCloseRecovering) {
                    SmallTraderTheme(darkTheme = state.isDarkTheme, isRtl = state.language.isRtl) {
                        ShiftCloseDialog(state, onDismiss = {}, onConfirmClose = { _, _ -> error("Unexpected submit") })
                    }
                }
            }
            assertRecoverySummary(AppLanguage.EN, true, count, expectedNotes)
            composeTestRule.runOnIdle { vm.setLanguage(AppLanguage.AR) }
            assertRecoverySummary(AppLanguage.AR, true, count, expectedNotes)

            val proof = absent(key).replace("100.00", count).replace("\"evening\"", "null")
            reply(if (recorded) receipt(reviewDay, "101.00") else proof.replace("2026-11-23", reviewDay))
            assertTrue(vm.confirm().isFailure)
            assertTrue(vm.uiState.value.isShiftCloseRecovering)
            val rejected = server!!.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals(key, rejected.getHeader("Idempotency-Key"))
            val body = rejected.body.readUtf8()
            val fields = StrictJsonParser.parseObject(body)
            assertEquals("verify_legacy_v1", fields.require("shift_review").asString())
            assertEquals(count, fields.require("reviewed_cash").asString())
            assertEquals("2026-11-23", fields.require("shift_date").asString())
            assertEquals(if (recorded) "جرد\u200B المساء" else null, fields["notes"]?.asString())
            assertNull(fields["counted_cash"])
            assertNull(fields["counted_physical_cash"])

            reply(if (recorded) receipt(reviewDay, count) else proof)
            val result = vm.confirm()
            val verified = server!!.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals(key, verified.getHeader("Idempotency-Key"))
            assertEquals(body, verified.body.readUtf8())
            assertEquals(recorded, result.isSuccess)
            if (recorded) {
                assertEquals(reviewDay, result.getOrThrow().shiftDate)
                assertEquals(reviewDay, repo.getLatestCompletedShiftClose()!!.shiftDate)
            }
            val row = store.findCommand(companyId.value, actorId.value, deviceId.value, key)!!
            assertEquals(original.payloadDigest, row.payloadDigest)
            assertTrue(bytes.contentEquals(store.decryptPayload(row)))
            assertEquals(if (recorded) CommandStatus.COMPLETED else CommandStatus.FAILED, row.status)
            val released = vm.uiState.value
            assertFalse(released.isShiftCloseRecovering || released.isShiftCloseDialogOpen)
            assertEquals("", released.shiftCloseCountedCashInput)
            assertEquals("", released.shiftCloseNotesInput)
            assertNotEquals("legacy", released.draftShiftCloseOperationId)
            assertEquals(2, server!!.requestCount)

            vm.openShiftCloseDialog(true)
            reply(receipt(reviewDay, "101.00"))
            assertTrue(vm.confirm("101.00").isSuccess)
            val next = server!!.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("shiftclose-${released.draftShiftCloseOperationId}", next.getHeader("Idempotency-Key"))
            val submitted = StrictJsonParser.parseObject(next.body.readUtf8())
            assertEquals("submit_v1", submitted.require("shift_review").asString())
            assertNull(submitted["notes"])
            assertEquals(3, server!!.requestCount)
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
            db.close()
        }
    }

    @Test fun reviewedCountRejectsWrongDateAndNormalizesOnlyNoteEdges() = runBlocking {
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val repo = ProductionTraderRepository.forTesting(MobileMerchantApiClient(transport, baseOrigin) { validToken },
            companyId, actorId, deviceId, authScopeProvider = { validScope }, merchantReadClient = summaryClient())
        repo.refreshShiftSummary().getOrThrow()
        val id = repo.getDraftOperationId("shift_close")
        assertTrue(repo.closeShift(BigDecimal("100000000000000.00"), commandId = id).isFailure)
        assertNull(repo.getActiveDraftRecord("shift_close"))
        assertEquals(0, server!!.requestCount)
        val edge = "\u0000\t\u0085\u00AD\u034F\u061C\u200F\u200B\u2800\uFEFF" +
            String(Character.toChars(0x1D159)) + String(Character.toChars(0xE0020))
        val text = "جرد\u200F المساء"
        reply(receipt("2026-11-24", "100.00"))
        assertTrue(repo.closeShift(BigDecimal("100.00"), edge + text + edge, commandId = id).isFailure)
        assertTrue(repo.isDraftRecovering("shift_close"))
        val body = server!!.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8()
        assertEquals(text, StrictJsonParser.parseObject(body).require("notes").asString())
        val seal = absent("shiftclose-$id").replace("evening", text)
        reply(seal.replace("\u200F", ""))
        assertTrue(repo.closeShift(BigDecimal("100.00"), text, commandId = id).isFailure)
        assertTrue(repo.isDraftRecovering("shift_close"))
        assertEquals(body.replace("submit_v1", "verify_v1"), server!!.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())
        reply(seal)
        assertTrue(repo.closeShift(BigDecimal("100.00"), text, commandId = id).isFailure)
        assertFalse(repo.isDraftRecovering("shift_close"))
        assertNotEquals(id, repo.getDraftOperationId("shift_close"))
        repo.close()
    }

    @Test fun legacyPendingVerifiesWithoutDrawerAndRejectsUnscopedOrMalformedAnswers() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        val key = "shiftclose-legacy"
        seedLegacy(store, "100.00", "evening")
        val digest = store.findCommand(companyId.value, actorId.value, deviceId.value, key)!!.payloadDigest
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val repo = ProductionTraderRepository.forTesting(MobileMerchantApiClient(transport, baseOrigin) { validToken },
            companyId, actorId, deviceId, commandStore = store, authScopeProvider = { validScope },
            merchantReadClient = MerchantReadClient(transport, baseOrigin, allowHttpLoopback = true,
                tokenProvider = MerchantReadTokenProvider { _, _ -> validToken }))
        reply(summaryBody().replace("\"approved_cash_account_id\":\"${cashAccountId.value}\",", ""))
        repo.refreshShiftSummary().getOrThrow()
        val get = server!!.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals("GET", get.method)
        assertEquals("v1", get.getHeader("X-Shift-Review"))
        val vm = TraderViewModel(repo)
        try {
            val seal = absent(key)
            val ok = receipt(reviewDay, "100.00")
            val cases = listOf(
                422 to """{"message":"counted_cash required $key"}""", 409 to seal, 201 to seal,
                200 to seal.replace(key, "other"), 200 to seal.replace(companyId.value, actorId.value),
                200 to seal.replace(cashAccountId.value, drawerB), 200 to seal.replace("100.00", "100"),
                200 to seal.replace(reviewDay, "2026-11-24"), 200 to seal.replace("evening", "morning"),
                200 to seal.replace("ILS", "USD"), 200 to seal.replace(":2,", ":\"2\","),
                200 to seal.replace("v1", "v2"), 200 to seal.replace("{", "{\"extra\":true,"),
                200 to ok.replace("100.00", "101.00"), 200 to ok.replace(reviewDay, "2026-02-30"),
                200 to ok.replace("ILS", "USD"), 200 to ok.replace("observation_recorded", "missing"),
                200 to ok.replace("true", "false"), 200 to ok.replace("\"is_shift_closed\":false", "\"is_shift_closed\":true"),
                200 to ok.replace("\"currency_minor_units\":2", "\"currency_minor_units\":3"),
                200 to ok.replace("\"closed_at\"", "\"invalid_timestamp\""), 200 to ok.replace("\"variance\":\"0.00\"", "\"variance\":\"1.00\"")
            )
            vm.openShiftCloseDialog(true)
            for ((index, case) in cases.withIndex()) {
                val lang = if (index % 2 == 0) AppLanguage.AR else AppLanguage.EN
                vm.setLanguage(lang)
                reply(case.second, case.first)
                assertTrue("case $index", vm.confirm().isFailure)
                val state = vm.uiState.value
                assertTrue(state.isShiftCloseRecovering)
                assertEquals("legacy", state.draftShiftCloseOperationId)
                assertNull(state.lastScannedBannerAr)
                assertNull(state.lastScannedBannerEn)
                val feedback = checkNotNull(state.countFeedback)
                assertEquals("لم يصل تأكيد العدّ. تحقّق من العدّ السابق قبل تسجيل عدّ جديد.", feedback.message(AppLanguage.AR))
                assertEquals("Count unconfirmed. Check the previous count before recording a new one.", feedback.message(AppLanguage.EN))
                val request = server!!.takeRequest(2, TimeUnit.SECONDS)!!
                assertEquals(key, request.getHeader("Idempotency-Key"))
                val fields = StrictJsonParser.parseObject(request.body.readUtf8()).properties
                assertEquals("verify_legacy_v1", fields.getValue("shift_review").asString())
                assertFalse("counted_cash" in fields || "counted_physical_cash" in fields)
                assertEquals(digest, repo.getActiveDraftRecord("shift_close")!!.payloadDigest)
            }
            reply(seal)
            reply(summaryBody().replace("\"approved_cash_account_id\":\"${cashAccountId.value}\",", ""))
            assertTrue(vm.confirm().isFailure)
            assertFalse(repo.isDraftRecovering("shift_close"))
            assertTrue(repo.closeShift(BigDecimal("100.00")).isFailure)
            vm.setLanguage(AppLanguage.EN)
            composeTestRule.setContent {
                SmallTraderTheme(isRtl = false) { FinancialReportsScreen(vm.uiState.collectAsState().value) }
            }
            checkResult(vm, "Drawer comparison unavailable")
            reply("{}", 403)
            assertTrue(repo.refreshShiftSummary().isFailure)
            waitForReportRefresh { vm.uiState.value.reportAccessDenied }
            assertNull(vm.uiState.value.countFeedback)
            composeTestRule.onNodeWithTag("shift_close_status_text").assertDoesNotExist()
            reply(summaryBody())
            repo.refreshShiftSummary().getOrThrow()
            waitForReportRefresh { !vm.uiState.value.reportAccessDenied }
            composeTestRule.onNodeWithText("Saved count date", substring = true).assertDoesNotExist()
            assertNull(vm.uiState.value.countFeedback)
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
            db.close()
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFile = File(context.filesDir, "test_shift_close_security_${System.currentTimeMillis()}.db")
        if (dbFile.exists()) dbFile.delete()

        val s = MockWebServer()
        s.start()
        val port = s.port
        baseOrigin = "http://127.0.0.1:$port"
        this.server = s
        ProductionTraderRepository.clearInFlightForTest()
    }

    @After
    fun tearDown() {
        ProductionTraderRepository.clearInFlightForTest()
        server?.shutdown()
        server = null
        if (dbFile.exists()) {
            dbFile.delete()
        }
    }

    // -------------------------------------------------------------------------
    // 1. Real OkHttp + MockWebServer: Wire Path, Headers, Query, and Payload
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_wirePathQueryPayloadHeadersExact_MockWebServer() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val closeResponseJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789X",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789X",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "500.00",
                "counted_cash": "495.50",
                "variance": "-4.50",
                "variance_status": "SHORTAGE",
                "closed_at": "2026-11-23T02:00:00Z"
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(closeResponseJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        val commandId = "cmd-shift-001"
        val result = repo.closeShift(
            countedCash = BigDecimal("495.50"),
            notes = "Shortage 4.50 after evening rush",
            commandId = commandId
        )

        assertTrue(result.isSuccess)
        val resp = result.getOrThrow()
        assertEquals("01JCV8X9M2NQW3TYZ4R5S6789X", resp.id.value)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S6789X", resp.shiftClosureId.value)
        assertEquals("2026-11-23", resp.shiftDate)
        assertEquals("ILS", resp.currency)
        assertEquals(2, resp.currencyMinorUnits)
        assertEquals(BigDecimal("500.00"), resp.expectedCash)
        assertEquals(BigDecimal("495.50"), resp.countedCash)
        assertEquals(BigDecimal("-4.50"), resp.variance)
        assertEquals("SHORTAGE", resp.varianceStatus)
        assertEquals("2026-11-23T02:00:00Z", resp.closedAt)
        assertTrue(resp.success)
        assertTrue(resp.observationRecorded)
        assertFalse(resp.isShiftClosed)

        val request = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(request)
        assertEquals("/api/mobile/v1/companies/${companyId.value}/reports/shift-close", request!!.path)
        assertEquals("POST", request.method)
        assertEquals("shiftclose-$commandId", request.getHeader("Idempotency-Key"))
        assertEquals("Bearer $validToken", request.getHeader("Authorization"))

        val recordedBody = request.body.readUtf8()
        val parsedJson = StrictJsonParser.parseObject(recordedBody)
        assertEquals(setOf("shift_review", "reviewed_cash", "cash_account_id", "shift_date", "currency", "currency_minor_units", "notes"), parsedJson.properties.keys)
        assertEquals("submit_v1", parsedJson.properties.getValue("shift_review").asString())
        assertEquals("495.50", parsedJson.properties.getValue("reviewed_cash").asString())
        assertEquals(reviewDay, parsedJson.properties.getValue("shift_date").asString())
        assertEquals("ILS", parsedJson.properties.getValue("currency").asString())
        assertEquals(2, parsedJson.properties.getValue("currency_minor_units").asInt())
        assertNull(request.getHeader("X-Shift-Review"))
        assertEquals(cashAccountId.value, parsedJson.properties["cash_account_id"]?.asString())
        assertEquals("Shortage 4.50 after evening rush", parsedJson.properties["notes"]?.asString())

        db.close()
    }

    // -------------------------------------------------------------------------
    // 2. Authoritative Variance Status: EXACT and OVERAGE
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_authoritativeVarianceStatusExactAndOverage() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val exactJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCVEXACT0000000000000001",
                "shift_closure_id": "01JCVEXACT0000000000000001",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "500.00",
                "counted_cash": "500.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "2026-11-23T02:05:00Z"
            }
        """.trimIndent()

        val overageJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV999990000000000000002",
                "shift_closure_id": "01JCV999990000000000000002",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "500.00",
                "counted_cash": "510.00",
                "variance": "10.00",
                "variance_status": "OVERAGE",
                "closed_at": "2026-11-23T02:10:00Z"
            }
        """.trimIndent()

        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(exactJson))
        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(overageJson))

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }
        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        val resExact = repo.closeShift(BigDecimal("500.00"), commandId = "cmd-exact")
        assertTrue(resExact.isSuccess)
        assertEquals("EXACT", resExact.getOrThrow().varianceStatus)
        assertEquals(BigDecimal("0.00"), resExact.getOrThrow().variance)

        val resOver = repo.closeShift(BigDecimal("510.00"), commandId = "cmd-over")
        assertTrue(resOver.isSuccess)
        assertEquals("OVERAGE", resOver.getOrThrow().varianceStatus)
        assertEquals(BigDecimal("10.00"), resOver.getOrThrow().variance)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 3. 503 LEDGER_UNAVAILABLE: Truthful Retry Without Fake Zero Expected Balance
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_503LedgerUnavailable_truthfulRetry_notFakeZeroExpectedBalance() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val error503Json = """
            {
                "error": {
                    "code": "LEDGER_UNAVAILABLE",
                    "message": "Authoritative ledger cash balance is unavailable for this drawer."
                }
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setHeader("Content-Type", "application/json")
                .setBody(error503Json)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }
        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        val result = repo.closeShift(BigDecimal("300.00"), commandId = "cmd-503")
        assertTrue(result.isFailure)
        val ex = result.exceptionOrNull()
        assertNotNull(ex)
        assertTrue("Error message must contain LEDGER_UNAVAILABLE or authoritative ledger message: ${ex!!.message}",
            ex.message!!.contains("LEDGER_UNAVAILABLE") || ex.message!!.contains("Authoritative ledger cash balance is unavailable"))

        // shiftCloseSuccessFlow must remain null (truthful unknown/error, never fake 0.00)
        assertEquals(null, repo.shiftCloseSuccessFlow.value)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 4. 403 FORBIDDEN: Missing Permissions Rejection
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_authDeny403Forbidden() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val forbiddenJson = """
            {
                "error": {
                    "code": "FORBIDDEN",
                    "message": "Action is unauthorized. Missing required reports permission."
                }
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("Content-Type", "application/json")
                .setBody(forbiddenJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }
        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        val result = repo.closeShift(BigDecimal("300.00"), commandId = "cmd-403")
        assertTrue(result.isFailure)
        val msg = result.exceptionOrNull()?.message ?: ""
        assertTrue("Must preserve 403 FORBIDDEN error: $msg", msg.contains("403") || msg.contains("FORBIDDEN") || msg.contains("unauthorized"))

        db.close()
    }

    // -------------------------------------------------------------------------
    // 5. Real-File Room Close & Reopen: Completed Command Replay from Disk (Local Idempotency on Restart)
    // -------------------------------------------------------------------------
    // Note on lost-ACK evidence scope: This test verifies local Room persistence and command replay of
    // an already COMPLETED command across process restart without duplicate network requests.
    // A true network-lost ACK (where HTTP response drops in transit after server-side commit, leaving client
    // with an unknown outcome) requires server-side replay against a live backend endpoint.
    // Live paired qualification against a shared disposable backend DB is isolated and not run concurrently
    // while leased by integration workers.

    @Test
    fun testShiftClose_realFileRoom_lostAckReplay_sameImmutableIntent() = runBlocking {
        val db1 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store1 = RoomMerchantCommandStore(db1, cryptoEngine)

        val closeResponseJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789R",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789R",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "400.00",
                "counted_cash": "400.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "2026-11-23T02:20:00Z"
            }
        """.trimIndent()

        // Server only enqueues 1 response
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(closeResponseJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo1 = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store1,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo1.refreshShiftSummary().getOrThrow()

        val commandId = "cmd-lost-ack-001"
        val res1 = repo1.closeShift(BigDecimal("400.00"), notes = "Pre-crash intent", commandId = commandId)
        assertTrue(res1.isSuccess)
        assertEquals(1, server!!.requestCount)

        // Simulate application restart: close database
        db1.close()

        // Reopen real database from disk
        val db2 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store2 = RoomMerchantCommandStore(db2, cryptoEngine)

        val repo2 = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store2,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )

        // Resubmit same command (lost ACK / retry after process restart)
        val res2 = repo2.closeShift(BigDecimal("400.00"), notes = "Pre-crash intent", commandId = commandId)
        assertTrue(res2.isSuccess)

        // Must return cached completed snapshot WITHOUT making another server request
        assertEquals(1, server!!.requestCount)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S6789R", res2.getOrThrow().shiftClosureId.value)
        assertEquals("2026-11-23T02:20:00Z", res2.getOrThrow().closedAt)

        db2.close()
    }

    // -------------------------------------------------------------------------
    // 6. Concurrency: In-Flight Lock Rejects Duplicate Closures
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_concurrency_secondCallFailsBeforePost() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val closeResponseJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789C",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789C",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "350.00",
                "counted_cash": "350.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "2026-11-23T02:30:00Z"
            }
        """.trimIndent()

        // Delay server response by 300ms to allow concurrent call
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(closeResponseJson)
                .setBodyDelay(300, TimeUnit.MILLISECONDS)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        val call1 = async {
            repo.closeShift(BigDecimal("350.00"), commandId = "cmd-conc-1")
        }

        // Small yield to let call1 acquire admission lock
        delay(20)

        val call2 = async {
            repo.closeShift(BigDecimal("350.00"), commandId = "cmd-conc-2")
        }

        val res1 = call1.await()
        val res2 = call2.await()

        val (winner, loser) = if (res1.isSuccess) Pair(res1, res2) else Pair(res2, res1)
        assertTrue("Exactly one concurrent call must succeed: res1=$res1, res2=$res2", winner.isSuccess && loser.isFailure)
        val rejection = loser.exceptionOrNull()
        assertTrue("Second concurrent call must fail admission: $rejection", rejection is IllegalStateException)
        assertTrue("Second concurrent call must retain the unresolved attempt: ${rejection?.message}",
            rejection!!.message!!.contains("already in flight") ||
                rejection.message!!.contains("existing cash count attempt"))
        assertEquals("Only the admitted attempt may reach the server", 1, server!!.requestCount)
        val rejectedCommandId = if (res1.isSuccess) "cmd-conc-2" else "cmd-conc-1"
        assertNull(store.findCommand(companyId.value, actorId.value, deviceId.value, "shiftclose-$rejectedCommandId"))

        db.close()
    }

    // -------------------------------------------------------------------------
    // 7. Changed Count With Same Key: Fails Before POST
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_changedCountSameKey_failsBeforePost() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )

        // Pre-record pending command in store with count 100.00
        val key = "shiftclose-cmd-conflict"
        val payload1 = StrictJsonObject(mapOf(
            "counted_cash" to com.example.data.mobile.contract.StrictJsonString("100.00"),
            "cash_account_id" to com.example.data.mobile.contract.StrictJsonString(cashAccountId.value),
            "currency" to com.example.data.mobile.contract.StrictJsonString("ILS"),
            "currency_minor_units" to com.example.data.mobile.contract.StrictJsonNumber("2", true),
            "shift_date" to com.example.data.mobile.contract.StrictJsonString("2026-11-23")
        ))
        val bytes1 = com.example.data.mobile.contract.CanonicalJsonSerializer.serializeToUtf8Bytes(payload1)
        val digest1 = "sha256:" + java.security.MessageDigest.getInstance("SHA-256").digest(bytes1).joinToString("") { "%02x".format(it) }

        store.recordPendingCommand(
            companyId = companyId.value,
            commandId = "cmd-conflict",
            actorId = actorId.value,
            deviceId = deviceId.value,
            commandType = "shift.close",
            idempotencyKey = key,
            payloadDigest = digest1,
            canonicalPayloadBytes = bytes1
        )

        // Attempt submission with count 200.00 under the same commandId / idempotency key
        val result = repo.closeShift(BigDecimal("200.00"), commandId = "cmd-conflict")
        assertTrue(result.isFailure)
        val msg = result.exceptionOrNull()?.message ?: ""
        assertTrue("Must fail before POST with idempotency parameter conflict: $msg",
            msg.contains("previously committed with different parameters"))

        // A new workflow must not evade the unresolved command by rotating its key.
        for (status in listOf(CommandStatus.PENDING, CommandStatus.SUBMITTED, CommandStatus.UNKNOWN_ACK)) {
            val record = store.findCommand(companyId.value, actorId.value, deviceId.value, key)!!
            if (record.status != status) {
                assertTrue(store.transitionStatus(companyId.value, record.commandId, record.status, status))
            }
            val viewModel = TraderViewModel(repository = repo)
            val retainedId = viewModel.uiState.value.draftShiftCloseOperationId
            viewModel.startNewShiftWorkflow()
            assertEquals(retainedId, viewModel.uiState.value.draftShiftCloseOperationId)
            assertEquals(retainedId, repo.getDraftOperationId("shift_close"))

            val newAttempt = repo.closeShift(BigDecimal("100.00"), commandId = "different-command")
            assertTrue("Unresolved $status attempt must block a new command ID", newAttempt.isFailure)
            assertTrue(newAttempt.exceptionOrNull()!!.message!!.contains("existing cash count attempt"))
        }

        // MockWebServer MUST receive zero requests
        assertEquals(0, server!!.requestCount)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 8. Scope Change During Execution: No Tenant Leak
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_scopeChangeDuringExecution_noLeak() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        var activeScope = validScope

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { activeScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )

        // Mutate scope before call
        activeScope = CurrentAuthScope(
            companyId = ServerUlid.parse("01JCV999999999999999999999"),
            actorId = actorId,
            deviceId = deviceId,
            token = validToken,
            generation = 2L
        )

        val result = repo.closeShift(BigDecimal("100.00"), commandId = "cmd-scope-leak")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)

        assertEquals(0, server!!.requestCount)
        db.close()
    }

    // -------------------------------------------------------------------------
    // 9. Decimal Validation: Reject Negative, Reject Excess Precision, Accept Zero
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_rejectsNegativeAndExcessPrecision_acceptsValidZero() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        // 1. Negative rejection
        val negRes = repo.closeShift(BigDecimal("-10.00"), commandId = "cmd-neg")
        assertTrue(negRes.isFailure)
        assertTrue(negRes.exceptionOrNull() is IllegalArgumentException)
        assertEquals("Counted physical cash must be non-negative", negRes.exceptionOrNull()!!.message)

        // 2. Overprecision rejection (3 decimals with minorUnits=2)
        val excessRes = repo.closeShift(BigDecimal("100.555"), commandId = "cmd-excess")
        assertTrue(excessRes.isFailure)
        assertTrue(excessRes.exceptionOrNull() is IllegalArgumentException)
        assertTrue(excessRes.exceptionOrNull()!!.message!!.contains("exceeds currency minor units"))

        // 3. Valid zero acceptance
        val zeroResponseJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789Z",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789Z",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "100.00",
                "counted_cash": "0.00",
                "variance": "-100.00",
                "variance_status": "SHORTAGE",
                "closed_at": "2026-11-23T02:40:00Z"
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(zeroResponseJson)
        )

        val zeroRes = repo.closeShift(BigDecimal("0.00"), commandId = "cmd-zero")
        assertTrue(zeroRes.isSuccess)
        assertEquals(BigDecimal("0.00"), zeroRes.getOrThrow().countedCash)
        assertEquals("SHORTAGE", zeroRes.getOrThrow().varianceStatus)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 10. Compose UI: Real Count Dialog, Input Validation, and Read-Only Closed State
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_ComposeActualConfirm_truthfulErrorsAndReadOnlyClosedState() {
        val session = UserSession(
            id = "usr_owner_1",
            name = "مالك المتجر",
            username = "owner",
            role = UserRole.OWNER,
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false
        )

        val liveShift = LiveShiftSummary(
            shiftDate = "2026-11-23",
            currency = "ILS",
            currencyMinorUnits = 2,
            openingFloat = BigDecimal("350.00"),
            cashSales = BigDecimal("500.00"),
            cashCollections = BigDecimal("50.00"),
            cashDisbursements = BigDecimal("20.00"),
            operatingExpenses = BigDecimal("30.00"),
            expectedCash = BigDecimal("850.00"),
            salesCount = 8
        )

        var dialogConfirmedCount: String? = null
        var dialogConfirmedNotes: String? = null

        val state = TraderUiState(
            currentSession = session,
            liveShiftSummary = liveShift,
            isShiftCloseDialogOpen = true,
            language = AppLanguage.AR
        )

        val testUiState = mutableStateOf(state)

        composeTestRule.setContent {
            val currentState = testUiState.value
            SmallTraderTheme(darkTheme = false, isRtl = currentState.language.isRtl) {
                if (currentState.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(
                        state = currentState,
                        onDismiss = {},
                        onConfirmClose = { count, notes ->
                            dialogConfirmedCount = count
                            dialogConfirmedNotes = notes
                        }
                    )
                } else {
                    FinancialReportsScreen(
                        state = currentState,
                        onUpdateOpeningCash = {},
                        onUpdateCountedCashText = {},
                        onToggleShiftClose = {}
                    )
                }
            }
        }

        // Dialog rendered with expected book cash
        composeTestRule.onNodeWithTag("shift_close_dialog_expected_cash").assertIsDisplayed()
        composeTestRule.onNodeWithText("\u2066850.00 ₪\u2069").assertIsDisplayed()

        // Production mode: Match Book button must NOT exist (merchants must physically count and enter cash)
        composeTestRule.onNodeWithTag("shift_close_match_book_button").assertDoesNotExist()

        // Explicitly enter physical count
        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("850.00")

        // Enter notes
        composeTestRule.onNodeWithTag("shift_close_notes_input").performTextInput("مطابقة تامة للجرد")

        // Confirm
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()

        assertEquals("850.00", dialogConfirmedCount)
        assertEquals("مطابقة تامة للجرد", dialogConfirmedNotes)

        // Show the authoritative count acknowledgement.
        val closedSnapshot = ShiftCloseResponse(
            id = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789X"),
            shiftClosureId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789X"),
            shiftDate = "2026-11-23",
            currency = "ILS",
            currencyMinorUnits = 2,
            expectedCash = BigDecimal("850.00"),
            countedCash = BigDecimal("850.00"),
            variance = BigDecimal("0.00"),
            varianceStatus = "EXACT",
            closedAt = "2026-11-23T02:50:00Z",
            success = true,
            observationRecorded = true,
            isShiftClosed = false
        )

        val closedState = state.copy(
            isShiftCloseDialogOpen = false,
            shiftCloseSuccessSnapshot = closedSnapshot
        )

        testUiState.value = closedState
        composeTestRule.waitForIdle()

        // The server acknowledged a count and left the shift open.
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("shift_close_status_text"))
        composeTestRule.onNodeWithTag("shift_close_status_text").assertIsDisplayed()
        composeTestRule.onNodeWithText("مطابق للرصيد الدفتري", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("shift_cash_variance_text").assertIsDisplayed()

        composeTestRule.onNodeWithText("تم حفظ العدّ. الوردية ما زالت مفتوحة.").assertExists()
        composeTestRule.onNodeWithText("العدّ لا يغيّر رصيد الصندوق.").assertExists()
        testUiState.value = closedState.copy(language = AppLanguage.EN)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Count saved. The shift is still open.").assertExists()
        composeTestRule.onNodeWithText("A count doesn’t change the drawer balance.").assertExists()
        composeTestRule.onNodeWithText("shift close recorded", substring = true).assertDoesNotExist()

        for (lang in AppLanguage.entries) {
            fun checkVariance(raw: String, status: String, message: String) {
                val variance = BigDecimal(raw)
                val snapshot = closedSnapshot.copy(
                    currency = "JOD", currencyMinorUnits = 3, countedCash = closedSnapshot.expectedCash + variance,
                    variance = variance, varianceStatus = status
                )
                testUiState.value = closedState.copy(
                    language = lang, liveShiftSummary = liveShift.copy(currency = "JOD", currencyMinorUnits = 3),
                    shiftCloseSuccessSnapshot = snapshot
                )
                composeTestRule.onNodeWithTag("shift_cash_variance_text").assertTextEquals(message)
                assertEquals(variance, testUiState.value.shiftCloseSuccessSnapshot?.variance)
            }
            val cent = "\u20660.01 JOD\u2069"
            checkVariance("-0.004", "SHORTAGE", lang.tr("نقص أقل من $cent", "Short by less than $cent"))
            checkVariance("0.004", "OVERAGE", lang.tr("زيادة أقل من $cent", "Over by less than $cent"))
            checkVariance("0.000", "EXACT",
                lang.tr("مطابق للرصيد الدفتري", "Matches the book balance") + " · \u20660.00 JOD\u2069")
            checkVariance("-0.010", "SHORTAGE", lang.tr("نقص $cent", "Short by $cent"))
            val rounded = "\u20661.24 JOD\u2069"
            checkVariance("1.235", "OVERAGE", lang.tr("زيادة $rounded", "Over by $rounded"))
            checkVariance("-1.235", "SHORTAGE", lang.tr("نقص $rounded", "Short by $rounded"))
        }

        // Local fake toggle button must NOT exist in live mode
        composeTestRule.onNodeWithTag("toggle_shift_close_button").assertDoesNotExist()
    }

    // -------------------------------------------------------------------------
    // 11. Client-Side Permission Rejection: Missing Permissions Rejects Before Network
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_localPermissionCheck_failsWithoutNetworkCall() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("pos.sale")
        )

        val result = repo.closeShift(BigDecimal("100.00"), commandId = "cmd-unauth-local")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("Missing required reports permission"))
        assertEquals(0, server!!.requestCount)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 12. Compose UI Wire: Dialog Opens, Confirms Production Command, Updates Live Screen
    // -------------------------------------------------------------------------

    private fun drawer(expected: String, date: String = WesternFormatters.currentDate()) =
        LiveShiftSummary(date, "ILS", 2, BigDecimal(expected), BigDecimal.ZERO, BigDecimal.ZERO,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal(expected), 0)

    @Test
    fun testShiftClose_ComposeActualDialogWire_productionCommandNotPreview() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val closeResponseJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789W",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789W",
                "shift_date": "2026-11-23",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "750.00",
                "counted_cash": "750.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "2026-11-23T03:00:00Z"
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(closeResponseJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        repo.refreshShiftSummary().getOrThrow()

        val viewModel = TraderViewModel(
            repository = repo
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                val state = viewModel.uiState.collectAsState().value
                FinancialReportsScreen(
                    state = state,
                    onUpdateOpeningCash = viewModel::updateStartingDrawerCash,
                    onUpdateCountedCashText = viewModel::updateCountedPhysicalCashText,
                    onToggleShiftClose = viewModel::toggleShiftClosePreview,
                    onOpenShiftCloseDialog = viewModel::openShiftCloseDialog
                )
                if (state.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(
                        state = state,
                        onDismiss = { viewModel.openShiftCloseDialog(false) },
                        onConfirmClose = { count, notes -> viewModel.closeShift(count, notes) },
                        onUpdateCountedCash = viewModel::updateShiftCloseCountedCash,
                        onUpdateNotes = viewModel::updateShiftCloseNotes
                    )
                }
            }
        }

        // 1. Initial state: shift is open
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("open_shift_close_dialog_button"))
        composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertIsDisplayed()

        // 2. Click button to open dialog (production wire, not preview toggle)
        composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
        composeTestRule.waitForIdle()

        // 3. Dialog is displayed
        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("750.00")

        // 4. Click confirm close button
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
        composeTestRule.waitForIdle()

        // Wait for coroutine to complete and UI to update
        composeTestRule.waitUntil(5000) {
            viewModel.uiState.value.shiftCloseSuccessSnapshot != null && !viewModel.uiState.value.isShiftCloseSubmitting
        }

        // 5. Verify server request was dispatched with exact path and headers
        val request = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(request)
        assertEquals("/api/mobile/v1/companies/${companyId.value}/reports/shift-close", request!!.path)
        assertEquals("POST", request.method)

        // 6. Verify UI renders count observation state, and shift remains open per server is_shift_closed=false
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("shift_close_status_text"))
        composeTestRule.onNodeWithTag("shift_close_status_text").assertIsDisplayed()
        composeTestRule.onNodeWithText("مطابق للرصيد الدفتري", substring = true).assertIsDisplayed()
        assertFalse(viewModel.uiState.value.isShiftClosedPreview)
        assertFalse("Option A: server returned is_shift_closed=false, so shift remains active", viewModel.uiState.value.isShiftClosed)
        assertNotNull(viewModel.uiState.value.shiftCloseSuccessSnapshot)
        assertTrue(viewModel.uiState.value.shiftCloseSuccessSnapshot!!.observationRecorded)
        assertFalse(viewModel.uiState.value.shiftCloseSuccessSnapshot!!.isShiftClosed)
        // Permit new explicit observation after confirmed: button remains visible
        composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertIsDisplayed()

        db.close()
    }

    @Test
    fun testShiftClose_realProductionVM_MainActivityDialogConfirm_lostAckRetry_sameKeyVerificationProducesCanonicalResult() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        reviewDay = WesternFormatters.currentDate()
        repo.refreshShiftSummary().getOrThrow()

        val initialDraftId = repo.getDraftOperationId("shift_close")
        val viewModel = TraderViewModel(repository = repo)
        assertEquals(initialDraftId, viewModel.uiState.value.draftShiftCloseOperationId)

        // 1. First server response simulates network timeout / 503 lost ACK
        server!!.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":"TEMPORARY_UNAVAILABLE","message":"Gateway Timeout"}""")
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                val state = viewModel.uiState.collectAsState().value
                FinancialReportsScreen(
                    state = state,
                    onOpenShiftCloseDialog = viewModel::openShiftCloseDialog
                )
                if (state.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(
                        state = state,
                        onDismiss = { viewModel.openShiftCloseDialog(false) },
                        onConfirmClose = { count, notes -> viewModel.closeShift(count, notes) },
                        onUpdateCountedCash = viewModel::updateShiftCloseCountedCash,
                        onUpdateNotes = viewModel::updateShiftCloseNotes
                    )
                }
            }
        }

        // Open dialog and enter counted cash & notes
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("open_shift_close_dialog_button"))
        composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("500.00")
        composeTestRule.onNodeWithTag("shift_close_notes_input").performTextInput("Lost ACK retry test")

        // First click (without passing manual ID) -> attempts POST and fails with 503
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
        composeTestRule.waitForIdle()

        val req1 = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(req1)
        val expectedKey = "shiftclose-$initialDraftId"
        assertEquals(expectedKey, req1!!.getHeader("Idempotency-Key"))
        val body1 = req1.body.readUtf8()

        composeTestRule.waitUntil(5000) { viewModel.uiState.value.isShiftCloseRecovering }
        composeTestRule.onNodeWithTag("shift_close_dialog_expected_cash").assertDoesNotExist()
        composeTestRule.onNodeWithText("لم يصل تأكيد العدّ. تحقّق من العدّ السابق قبل تسجيل عدّ جديد.").assertExists()
        // Verify draft ID did not rotate on failure! Still in recovering state
        assertEquals(initialDraftId, viewModel.uiState.value.draftShiftCloseOperationId)
        assertTrue(viewModel.uiState.value.isShiftCloseRecovering)

        // 2. Server now enqueues authoritative 200 OK success
        val today = WesternFormatters.currentDate()
        val successJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789W",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789W",
                "shift_date": "$today",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "500.00",
                "counted_cash": "500.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "${today}T03:30:00Z"
            }
        """.trimIndent()
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(successJson)
        )

        // Retry via clicking confirm again (no manual ID injected!)
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.waitUntil(5000) {
            viewModel.uiState.value.shiftCloseSuccessSnapshot != null && !viewModel.uiState.value.isShiftCloseSubmitting
        }

        val req2 = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(req2)
        assertEquals("Retry must reuse identical Idempotency-Key", expectedKey, req2!!.getHeader("Idempotency-Key"))
        assertEquals(body1.replace("submit_v1", "verify_v1"), req2.body.readUtf8())

        // Authoritative success rotated the draft ID AFTER persisted ACK
        val nextDraftId = viewModel.uiState.value.draftShiftCloseOperationId
        assertTrue("Draft ID must rotate after authoritative ACK", nextDraftId.isNotBlank() && nextDraftId != initialDraftId)
        assertFalse(viewModel.uiState.value.isShiftCloseRecovering)
        assertFalse(viewModel.uiState.value.isShiftClosed)

        db.close()
    }

    @Test
    fun testShiftClose_processDeath_RoomCloseReopen_newVM_retainsDraftAndPayload_producesCanonicalResult() = runBlocking {
        val db1 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store1 = RoomMerchantCommandStore(db1, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo1 = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store1,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        reviewDay = WesternFormatters.currentDate()
        repo1.refreshShiftSummary().getOrThrow()

        val origDraftId = repo1.getDraftOperationId("shift_close")
        val vm1 = TraderViewModel(repository = repo1)

        server!!.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":"LOST_ACK"}""")
        )

        val completion1 = CompletableDeferred<Result<ShiftCloseResponse>>()
        vm1.openShiftCloseDialog(true)
        vm1.updateShiftCloseCountedCash("650.00")
        vm1.updateShiftCloseNotes("Pre-crash intent notes")
        vm1.closeShift("650.00", "Pre-crash intent notes") { res ->
            completion1.complete(res)
        }

        val req1 = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(req1)
        val body1 = req1!!.body.readUtf8()
        completion1.await()

        // Simulate process death / restart
        db1.close()

        val db2 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store2 = RoomMerchantCommandStore(db2, cryptoEngine)
        val repo2 = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store2,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )

        val vm2 = TraderViewModel(repository = repo2)

        // Verify coldboot rehydrated draft ID, recovering state, and original payload fields
        assertEquals(origDraftId, vm2.uiState.value.draftShiftCloseOperationId)
        assertTrue(vm2.uiState.value.isShiftCloseRecovering)
        assertEquals("650.00", vm2.uiState.value.shiftCloseCountedCashInput)
        assertEquals("Pre-crash intent notes", vm2.uiState.value.shiftCloseNotesInput)

        // Resubmit via new VM
        val today = WesternFormatters.currentDate()
        val successJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789K",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789K",
                "shift_date": "$today",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "650.00",
                "counted_cash": "650.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "${today}T04:00:00Z"
            }
        """.trimIndent()
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(successJson)
        )

        val completion2 = CompletableDeferred<Result<ShiftCloseResponse>>()
        vm2.closeShift { res ->
            completion2.complete(res)
        }

        val req2 = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(req2)
        assertEquals("shiftclose-$origDraftId", req2!!.getHeader("Idempotency-Key"))
        assertEquals(body1.replace("submit_v1", "verify_v1"), req2.body.readUtf8())
        val res2 = completion2.await()
        assertTrue(res2.isSuccess)
        assertFalse(vm2.uiState.value.isShiftClosed)

        db2.close()
    }

    @Test
    fun testShiftClose_concurrentTap_stillOneOutboundPost() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val today = WesternFormatters.currentDate()
        val successJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789M",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789M",
                "shift_date": "$today",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "300.00",
                "counted_cash": "300.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "${today}T04:10:00Z"
            }
        """.trimIndent()
        val summaryJson = """{
            "company_id":"${companyId.value}","shift_date":"$today","approved_cash_account_id":"${cashAccountId.value}",
            "currency":"ILS","currency_minor_units":2,"opening_float":"0.00",
            "cash_sales":"300.00","cash_collections":"0.00","cash_disbursements":"0.00",
            "operating_expenses":"0.00","expected_cash":"300.00","sales_count":1
        }""".trimIndent()
        val postPath = "/api/mobile/v1/companies/${companyId.value}/reports/shift-close"
        val summaryPath = "/api/mobile/v1/companies/${companyId.value}/reports/shift-summary"
        val postEntered = CountDownLatch(1)
        val releasePost = CountDownLatch(1)
        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests.add(request)
                return when (request.method to request.path) {
                    "POST" to postPath -> {
                        postEntered.countDown()
                        if (!releasePost.await(20, TimeUnit.SECONDS)) MockResponse().setResponseCode(504)
                        else MockResponse().setResponseCode(200)
                            .setHeader("Content-Type", "application/json").setBody(successJson)
                    }
                    "GET" to summaryPath -> MockResponse().setResponseCode(200)
                        .setHeader("Content-Type", "application/json").setBody(summaryJson)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        try {

            val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
            val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

            val repo = ProductionTraderRepository.forTesting(
                apiClient = apiClient,
                companyId = companyId,
                actorId = actorId,
                deviceId = deviceId,
                commandStore = store,
                authScopeProvider = { validScope },
                baseCurrency = "ILS",
                currencyMinorUnits = 2,
                merchantReadClient = MerchantReadClient(
                    transport, baseOrigin, allowHttpLoopback = true,
                    tokenProvider = MerchantReadTokenProvider { _, _ -> validToken }
                )
            )

            repo.refreshShiftSummary().getOrThrow()
            assertEquals(summaryPath, requests.remove().path)
            val viewModel = TraderViewModel(repository = repo)
            viewModel.openShiftCloseDialog(true)
            viewModel.updateShiftCloseCountedCash("300.00")

            val originalId = viewModel.uiState.value.draftShiftCloseOperationId
            val completion = CompletableDeferred<Result<ShiftCloseResponse>>()
            viewModel.closeShift("300.00") { completion.complete(it) }
            assertTrue("First POST must reach the server", postEntered.await(10, TimeUnit.SECONDS))
            assertTrue(viewModel.uiState.value.isShiftCloseSubmitting)
            // The first ACK is still held when the second tap arrives.
            viewModel.closeShift("300.00")
            releasePost.countDown()
            assertTrue(withTimeout(10_000) { completion.await() }.isSuccess)

            val posts = requests.filter { it.method == "POST" }
            val gets = requests.filter { it.method == "GET" }
            assertEquals("Concurrent taps must send one POST, independently of refresh GETs", 1, posts.size)
            assertEquals(postPath, posts.single().path)
            assertEquals("shiftclose-$originalId", posts.single().getHeader("Idempotency-Key"))
            assertEquals("Authoritative ACK must refresh the summary once", listOf(summaryPath), gets.map { it.path })
            assertEquals(2, requests.size)
            val record = store.findCommand(companyId.value, actorId.value, deviceId.value, "shiftclose-$originalId")
            assertNotNull(record)
            assertEquals(CommandStatus.COMPLETED, record!!.status)
            assertNotNull(record.responseSnapshot)
            assertFalse(viewModel.uiState.value.isShiftClosed)
            assertNotEquals(originalId, viewModel.uiState.value.draftShiftCloseOperationId)
        } finally {
            releasePost.countDown()
            db.close()
        }
    }

    @Test
    fun testShiftClose_changedPendingCountOrNotes_blockedBeforePost_andRestoresOriginal() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        reviewDay = WesternFormatters.currentDate()
        repo.refreshShiftSummary().getOrThrow()

        val viewModel = TraderViewModel(repository = repo)

        server!!.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":"TEMP_DOWN"}""")
        )

        val completion1 = CompletableDeferred<Result<ShiftCloseResponse>>()
        viewModel.openShiftCloseDialog(true)
        viewModel.updateShiftCloseCountedCash("450.00")
        viewModel.updateShiftCloseNotes("Original notes")
        viewModel.closeShift("450.00", "Original notes") { res ->
            completion1.complete(res)
        }

        val req1 = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(req1)
        assertEquals(1, server!!.requestCount)
        completion1.await()
        assertTrue(viewModel.uiState.value.isShiftCloseRecovering)

        // Attempt to call closeShift with changed count & notes while recovering
        var failedResult: Result<ShiftCloseResponse>? = null
        viewModel.closeShift("999.00", "Tampered notes") { res ->
            failedResult = res
        }

        assertNotNull(failedResult)
        assertTrue(failedResult!!.isFailure)
        assertTrue(failedResult!!.exceptionOrNull() is IllegalStateException)
        // Must NOT dispatch outbound request to server
        assertEquals("Changed parameters while pending must be blocked before POST", 1, server!!.requestCount)

        // Must restore original payload values into state
        assertEquals("450.00", viewModel.uiState.value.shiftCloseCountedCashInput)
        assertEquals("Original notes", viewModel.uiState.value.shiftCloseNotesInput)

        db.close()
    }

    @Test
    fun testShiftClose_coldBoot_rehydratesCompletedSnapshot_sameScopeAndDate() = runBlocking {
        val db1 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store1 = RoomMerchantCommandStore(db1, cryptoEngine)

        val today = WesternFormatters.currentDate()
        val successJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S6789S",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789S",
                "shift_date": "$today",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "800.00",
                "counted_cash": "800.00",
                "variance": "0.00",
                "variance_status": "EXACT",
                "closed_at": "${today}T02:45:00Z"
            }
        """.trimIndent()
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(successJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo1 = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store1,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )
        reviewDay = WesternFormatters.currentDate()
        repo1.refreshShiftSummary().getOrThrow()

        val vm1 = TraderViewModel(repository = repo1)
        val completion1 = CompletableDeferred<Result<ShiftCloseResponse>>()
        vm1.openShiftCloseDialog(true)
        vm1.closeShift("800.00") { res ->
            completion1.complete(res)
        }
        val req1 = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(req1)
        val res1 = completion1.await()
        assertTrue(res1.isSuccess)
        assertFalse(vm1.uiState.value.isShiftClosed)

        // Close and simulate cold boot
        db1.close()

        val db2 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store2 = RoomMerchantCommandStore(db2, cryptoEngine)
        val repo2 = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store2,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )

        val vm2 = TraderViewModel(repository = repo2)

        // Verify cold boot rehydrated completed snapshot
        val snap = vm2.uiState.value.shiftCloseSuccessSnapshot
        assertNotNull("Must rehydrate completed snapshot on cold boot", snap)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S6789S", snap!!.shiftClosureId.value)
        assertEquals(today, snap.shiftDate)
        assertEquals(BigDecimal("800.00"), snap.countedCash)
        assertEquals("EXACT", snap.varianceStatus)
        assertEquals("${today}T02:45:00Z", snap.closedAt)
        assertFalse(vm2.uiState.value.isShiftClosed)
        assertEquals("${today}T02:45:00Z", vm2.uiState.value.shiftCloseSuccessSnapshot?.observedAt)

        db2.close()
    }

    @Test
    fun testShiftClose_coldBoot_newDayOrWrongScope_noFalseClosed() = runBlocking {
        val db1 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store1 = RoomMerchantCommandStore(db1, cryptoEngine)

        val pastDate = java.time.LocalDate.parse(com.example.model.WesternFormatters.currentDate())
            .minusDays(1).toString()
        val payloadObj = StrictJsonObject(
            mapOf(
                "counted_cash" to StrictJsonString("500.00"),
                "cash_account_id" to StrictJsonString(cashAccountId.value),
                "currency" to StrictJsonString("ILS"),
                "currency_minor_units" to StrictJsonNumber("2", isInt = true),
                "shift_date" to StrictJsonString(pastDate)
            )
        )
        val payloadBytes = CanonicalJsonSerializer.serializeToUtf8Bytes(payloadObj)
        val payloadDigest = "sha256:" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(payloadBytes).joinToString("") { "%02x".format(it) }

        val snapObj = StrictJsonObject(
            mapOf(
                "success" to StrictJsonBoolean(true),
                "observation_recorded" to StrictJsonBoolean(true),
                "is_shift_closed" to StrictJsonBoolean(false),
                "id" to StrictJsonString("01JCV8X9M2NQW3TYZ4R5S6789P"),
                "shift_closure_id" to StrictJsonString("01JCV8X9M2NQW3TYZ4R5S6789P"),
                "shift_date" to StrictJsonString(pastDate),
                "currency" to StrictJsonString("ILS"),
                "currency_minor_units" to StrictJsonNumber("2", isInt = true),
                "expected_cash" to StrictJsonString("500.00"),
                "counted_cash" to StrictJsonString("500.00"),
                "variance" to StrictJsonString("0.00"),
                "variance_status" to StrictJsonString("EXACT"),
                "closed_at" to StrictJsonString("${pastDate}T20:00:00Z")
            )
        )
        val snapBytes = CanonicalJsonSerializer.serialize(snapObj).toByteArray(java.nio.charset.StandardCharsets.UTF_8)

        store1.recordPendingCommand(
            companyId = companyId.value,
            commandId = "past-cmd-001",
            actorId = actorId.value,
            deviceId = deviceId.value,
            commandType = "shift.close",
            idempotencyKey = "shiftclose-past-cmd-001",
            payloadDigest = payloadDigest,
            canonicalPayloadBytes = payloadBytes
        )
        // A pending record must first pass the submit transition. A rejected transition
        // previously left this fixture recovering forever instead of restoring an old result.
        assertFalse(store1.markCompleted(companyId.value, "past-cmd-001", snapBytes))
        assertNotNull(store1.getActiveDraftRecord(companyId.value, actorId.value, deviceId.value, "shift_close"))
        assertTrue(store1.markSubmitted(companyId.value, "past-cmd-001"))
        assertTrue(store1.markCompleted(companyId.value, "past-cmd-001", snapBytes))
        assertNull(store1.getActiveDraftRecord(companyId.value, actorId.value, deviceId.value, "shift_close"))

        db1.close()

        // Reopen the same durable store on a different business date.
        val db2 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store2 = RoomMerchantCommandStore(db2, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo2 = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store2,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2
        )

        val vm2 = TraderViewModel(repository = repo2)

        // Verify that past date does NOT mark today's shift as falsely closed!
        assertNull("Past date must not mark current shift closed on cold boot", vm2.uiState.value.shiftCloseSuccessSnapshot)
        assertFalse("Current shift must remain open on a new day", vm2.uiState.value.isShiftClosed)

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                val state = vm2.uiState.collectAsState().value.copy(liveShiftSummary = drawer("0.00"))
                FinancialReportsScreen(
                    state = state,
                    onOpenShiftCloseDialog = vm2::openShiftCloseDialog
                )
            }
        }

        // A past observation cannot close the new business day or stand in for a new count.
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("shift_close_status_text"))
        composeTestRule.onNodeWithTag("shift_close_status_text").assertIsDisplayed()
            .assertTextEquals("لا يوجد عدّ مؤكّد لهذه الوردية.")
        assertNull(vm2.uiState.value.shiftCloseSuccessSnapshot)
        assertFalse(vm2.uiState.value.isShiftCloseRecovering)

        db2.close()
    }

    @Test
    fun testShiftClose_productionUI_serverObservationTrueClosedFalse_staysNotClosed_withAuthoritativeVarianceAndObservedTimestamp() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val today = WesternFormatters.currentDate()
        val observationJson = """
            {
                "success": true,
                "observation_recorded": true,
                "is_shift_closed": false,
                "id": "01JCV8X9M2NQW3TYZ4R5S67899",
                "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S67899",
                "shift_date": "$today",
                "currency": "ILS",
                "currency_minor_units": 2,
                "expected_cash": "700.00",
                "counted_cash": "715.00",
                "variance": "15.00",
                "variance_status": "OVERAGE",
                "observed_at": "${today}T04:15:00Z"
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(observationJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("reports.financial.view")
        )
        reviewDay = WesternFormatters.currentDate()
        repo.refreshShiftSummary().getOrThrow()

        val viewModel = TraderViewModel(repository = repo)

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                val state = viewModel.uiState.collectAsState().value
                FinancialReportsScreen(
                    state = state,
                    onOpenShiftCloseDialog = viewModel::openShiftCloseDialog
                )
                if (state.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(
                        state = state,
                        onDismiss = { viewModel.openShiftCloseDialog(false) },
                        onConfirmClose = { count, notes -> viewModel.closeShift(count, notes) },
                        onUpdateCountedCash = viewModel::updateShiftCloseCountedCash,
                        onUpdateNotes = viewModel::updateShiftCloseNotes
                    )
                }
            }
        }

        // Open dialog and submit counted cash
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("open_shift_close_dialog_button"))
        composeTestRule.onNodeWithTag("open_shift_close_dialog_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("715.00")
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.waitUntil(5000) {
            viewModel.uiState.value.shiftCloseSuccessSnapshot != null && !viewModel.uiState.value.isShiftCloseSubmitting
        }

        val request = server!!.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(request)

        val state = viewModel.uiState.value
        assertFalse("Option A: server returned is_shift_closed=false, so shift must stay NOT closed", state.isShiftClosed)
        val snap = state.shiftCloseSuccessSnapshot
        assertNotNull(snap)
        assertTrue(snap!!.observationRecorded)
        assertFalse(snap.isShiftClosed)
        assertEquals(BigDecimal("15.00"), snap.variance)
        assertEquals("OVERAGE", snap.varianceStatus)
        assertEquals("${today}T04:15:00Z", state.shiftObservationTimestamp)

        // UI displays count observation banner and leaves open_shift_close_dialog_button visible
        composeTestRule.onNodeWithTag("financial_reports_screen").performScrollToNode(hasTestTag("shift_close_status_text"))
        composeTestRule.onNodeWithTag("shift_close_status_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_shift_close_dialog_button").assertIsDisplayed()

        db.close()
    }

    @Test
    fun testShiftClose_permissions_leastPrivilegeReportsFinancialViewOnly_rejectsCashOnlyAndNeither() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        // Case 1: reports-only permission -> permitted
        val repoReports = ProductionTraderRepository.forTesting(
            merchantReadClient = summaryClient(),
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("reports.financial.view")
        )
        reviewDay = WesternFormatters.currentDate()
        repoReports.refreshShiftSummary().getOrThrow()
        val today = WesternFormatters.currentDate()
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""
                    {
                        "success": true,
                        "observation_recorded": true,
                        "is_shift_closed": false,
                        "id": "01JCV8X9M2NQW3TYZ4R5S6789A",
                        "shift_closure_id": "01JCV8X9M2NQW3TYZ4R5S6789A",
                        "shift_date": "$today",
                        "currency": "ILS",
                        "currency_minor_units": 2,
                        "expected_cash": "100.00",
                        "counted_cash": "100.00",
                        "variance": "0.00",
                        "variance_status": "EXACT",
                        "closed_at": "${today}T01:00:00Z"
                    }
                """.trimIndent())
        )
        val resReports = repoReports.closeShift(BigDecimal("100.00"), commandId = "cmd-reports-ok")
        assertTrue("reports.financial.view must be permitted", resReports.isSuccess)
        assertEquals(1, server!!.requestCount)

        // Case 2: cash-only permission (money.cash.view) -> 403 Forbidden without network POST
        val repoCashOnly = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("money.cash.view")
        )
        val resCashOnly = repoCashOnly.closeShift(BigDecimal("100.00"), commandId = "cmd-cash-deny")
        assertTrue("money.cash.view only must fail with SecurityException", resCashOnly.isFailure)
        assertTrue(resCashOnly.exceptionOrNull() is SecurityException)
        assertTrue(resCashOnly.exceptionOrNull()!!.message!!.contains("Missing required reports permission"))
        assertEquals("Cash-only must not make network call", 1, server!!.requestCount)

        // Verify UI with cash-only user hides submit UI and shows Access Restricted
        val cashOnlySession = UserSession(
            id = "usr_cashier_1",
            name = "كاشير الصندوق",
            username = "cashier",
            role = UserRole.CASHIER,
            permissions = setOf("money.cash.view"),
            branchNameAr = "الفرع",
            branchNameEn = "Branch",
            isDemoSession = false
        )
        assertFalse("cash-only user cannot view reports", cashOnlySession.canViewReports())

        // Case 3: neither permission -> 403 Forbidden without network POST
        val repoNeither = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("pos.sale")
        )
        val resNeither = repoNeither.closeShift(BigDecimal("100.00"), commandId = "cmd-neither-deny")
        assertTrue(resNeither.isFailure)
        assertTrue(resNeither.exceptionOrNull() is SecurityException)
        assertEquals("Neither must not make network call", 1, server!!.requestCount)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 21. Production vs Demo: Explicit Count Required, Zero Valid, Blank Rejected
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_productionRequiresExplicitCount_validatesZeroAndRejectsBlank() {
        val session = UserSession(
            id = "usr_owner_prod",
            name = "مالك المتجر",
            username = "owner",
            role = UserRole.OWNER,
            permissions = setOf("pos.sale", "purchases.manage", "expenses.manage", "reports.financial.view"),
            branchNameAr = "الفرع الرئيسي",
            branchNameEn = "Main Branch",
            isDemoSession = false // Production session
        )

        val liveShift = LiveShiftSummary(
            shiftDate = "2026-11-23",
            currency = "ILS",
            currencyMinorUnits = 2,
            openingFloat = BigDecimal("100.00"),
            cashSales = BigDecimal("200.00"),
            cashCollections = BigDecimal.ZERO,
            cashDisbursements = BigDecimal.ZERO,
            operatingExpenses = BigDecimal.ZERO,
            expectedCash = BigDecimal("300.00"),
            salesCount = 3
        )

        var dialogConfirmedCount: String? = null
        var dialogConfirmedNotes: String? = null

        val testUiState = mutableStateOf(
            TraderUiState(
                currentSession = session,
                liveShiftSummary = liveShift,
                isShiftCloseDialogOpen = true,
                language = AppLanguage.AR
            )
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                val currentState = testUiState.value
                if (currentState.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(
                        state = currentState,
                        onDismiss = {},
                        onConfirmClose = { count, notes ->
                            dialogConfirmedCount = count
                            dialogConfirmedNotes = notes
                        }
                    )
                }
            }
        }

        // Production: Match book button does NOT exist
        composeTestRule.onNodeWithTag("shift_close_match_book_button").assertDoesNotExist()

        // Clicking confirm with empty input triggers validation error
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
        assertNull("Empty count must not confirm", dialogConfirmedCount)
        composeTestRule.onNodeWithTag("shift_close_dialog_error").assertExists()
        composeTestRule.onNodeWithText("يرجى إدخال المبلغ الفعلي بالدرج", substring = true).assertExists()

        // Explicit zero is valid
        composeTestRule.onNodeWithTag("shift_close_counted_cash_input").performTextInput("0.00")
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()

        assertEquals("0.00", dialogConfirmedCount)
    }

    // -------------------------------------------------------------------------
    // 22. Demo Mode: Match Book Button Populates Book Cash
    // -------------------------------------------------------------------------

    @Test
    fun testShiftClose_demoModeAllowsMatchBookButton() {
        val demoSession = UserSession(
            id = "usr_demo",
            name = "مستخدم تجريبي",
            username = "demo",
            role = UserRole.OWNER,
            permissions = setOf("pos.sale", "reports.financial.view"),
            branchNameAr = "الفرع التجريبي",
            branchNameEn = "Demo Branch",
            isDemoSession = true // Demo session
        )

        var dialogConfirmedCount: String? = null

        val testUiState = mutableStateOf(
            TraderUiState(
                currentSession = demoSession,
                startingDrawerCashIls = 450.00,
                isShiftCloseDialogOpen = true,
                language = AppLanguage.AR
            )
        )

        composeTestRule.setContent {
            SmallTraderTheme(darkTheme = false, isRtl = true) {
                val currentState = testUiState.value
                if (currentState.isShiftCloseDialogOpen) {
                    ShiftCloseDialog(
                        state = currentState,
                        onDismiss = {},
                        onConfirmClose = { count, _ ->
                            dialogConfirmedCount = count
                        }
                    )
                }
            }
        }

        // Demo mode: Match book button IS displayed
        composeTestRule.onNodeWithTag("shift_close_match_book_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("shift_close_match_book_button").performClick()

        // Confirm populated count
        composeTestRule.onNodeWithTag("confirm_shift_close_button").performClick()
        assertEquals("450", dialogConfirmedCount)
    }

    // -------------------------------------------------------------------------
    // 23. Production V2 Sale Dispatch: Reject Unsupported Nonzero Discounts
    // -------------------------------------------------------------------------

    @Test
    fun testRecordSale_productionRejectsUnsupportedNonzeroDiscount_beforeOutboxCapture() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        val cipher = OutboxPayloadCipher(cryptoEngine)
        val outboxRepo = OutboxRepositoryImpl(db, payloadCipher = cipher)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            outboxRepository = outboxRepo
        )

        val testProduct = Product(
            id = "01JMB000000000000000000010",
            nameAr = "زيت زيتون",
            nameEn = "Olive Oil",
            category = ProductCategory.PANTRY,
            barcode = "7290001234567",
            priceExact = BigDecimal("10.00"),
            costExact = BigDecimal("7.00"),
            unitAr = "كغم",
            unitEn = "kg",
            stockCount = 100,
            accentHex = 0xFF2E7D32L,
            productUnitId = "01JMB000000000000000000020"
        )

        val discountedInvoice = InvoiceRecord(
            id = "inv-disc-fail-001",
            invoiceNumber = 5001,
            timestamp = "2026-11-24 12:00:00",
            items = listOf(BasketItem(product = testProduct, quantity = BigDecimal("2"))),
            subtotalExact = BigDecimal("20.00"),
            discountExact = BigDecimal("5.00"),
            netTotalExact = BigDecimal("15.00"),
            cashReceivedExact = BigDecimal("15.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Discount rejection test",
            cashierNameAr = "كاشير",
            cashierNameEn = "Cashier",
            isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440099"
        )

        val result = repo.recordSale(discountedInvoice)

        assertTrue("Nonzero discount must fail before outbox/network effects", result.isFailure)
        val ex = result.exceptionOrNull()
        assertTrue("Must be IllegalArgumentException", ex is IllegalArgumentException)
        assertTrue(
            "Exception message must identify unsupported nonzero discount: ${ex?.message}",
            ex?.message?.contains("Unsupported nonzero discount in production V2 sale dispatch") == true
        )

        // Verify NO outbox events were captured
        assertEquals("No outbox event should be captured on discount rejection", 0, db.outboxDao().eventCount())
        // Verify NO network request was made
        assertEquals("No HTTP request should be made to server", 0, server!!.requestCount)

        db.close()
    }

    @Test
    fun testRecordSale_productionRejectsFractionalNonzeroDiscount_beforeOutboxCapture() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        val cipher = OutboxPayloadCipher(cryptoEngine)
        val outboxRepo = OutboxRepositoryImpl(db, payloadCipher = cipher)

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            outboxRepository = outboxRepo
        )

        val testProduct = Product(
            id = "01JMB000000000000000000010",
            nameAr = "زيت زيتون",
            nameEn = "Olive Oil",
            category = ProductCategory.PANTRY,
            barcode = "7290001234567",
            priceExact = BigDecimal("10.00"),
            costExact = BigDecimal("7.00"),
            unitAr = "كغم",
            unitEn = "kg",
            stockCount = 100,
            accentHex = 0xFF2E7D32L,
            productUnitId = "01JMB000000000000000000020"
        )

        val fractionalDiscountInvoice = InvoiceRecord(
            id = "inv-disc-fail-fractional",
            invoiceNumber = 5002,
            timestamp = "2026-11-24 12:00:00",
            items = listOf(BasketItem(product = testProduct, quantity = BigDecimal("2"))),
            subtotalExact = BigDecimal("20.00"),
            discountExact = BigDecimal("0.001"),
            netTotalExact = BigDecimal("19.999"),
            cashReceivedExact = BigDecimal("19.999"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Fractional discount rejection test",
            cashierNameAr = "كاشير",
            cashierNameEn = "Cashier",
            isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440098"
        )

        val result = repo.recordSale(fractionalDiscountInvoice)

        assertTrue("Fractional nonzero discount (0.001) must fail before outbox/network effects", result.isFailure)
        val ex = result.exceptionOrNull()
        assertTrue("Must be IllegalArgumentException", ex is IllegalArgumentException)
        assertTrue(
            "Exception message must identify unsupported nonzero discount 0.001: ${ex?.message}",
            ex?.message?.contains("0.001") == true
        )

        // Verify NO outbox events were captured
        assertEquals("No outbox event should be captured on fractional discount rejection", 0, db.outboxDao().eventCount())
        assertEquals("No HTTP request should be made to server", 0, server!!.requestCount)

        db.close()
    }

    // -------------------------------------------------------------------------
    // 24. Production V2 Sale Dispatch: Zero Discount Validation & Positive Path
    // -------------------------------------------------------------------------

    @Test
    fun testRecordSale_productionZeroDiscount_passesDiscountValidationGate() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        // Mock server response for sale sync
        val saleSyncResponseJson = """
            {
                "success": true,
                "invoices": [
                    {
                        "client_event_id": "550e8400-e29b-41d4-a716-446655440098",
                        "server_invoice_ulid": "01JCV8X9M2NQW3TYZ4R5S6789S",
                        "server_invoice_number": "INV-2026-0001",
                        "server_payment_ulid": "01JCV8X9M2NQW3TYZ4R5S6789P",
                        "server_payment_receipt_number": "REC-2026-0001",
                        "server_posted_at": "2026-11-24T12:00:00Z"
                    }
                ]
            }
        """.trimIndent()
        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(saleSyncResponseJson)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val outboxRepo = OutboxRepositoryImpl(db)
        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate"),
            outboxRepository = outboxRepo
        )

        val testProduct = Product(
            id = "01JMB000000000000000000010",
            nameAr = "زيت زيتون",
            nameEn = "Olive Oil",
            category = ProductCategory.PANTRY,
            barcode = "7290001234567",
            priceExact = BigDecimal("10.00"),
            costExact = BigDecimal("7.00"),
            unitAr = "كغم",
            unitEn = "kg",
            stockCount = 100,
            accentHex = 0xFF2E7D32L,
            productUnitId = "01JMB000000000000000000020"
        )

        val zeroDiscountInvoice = InvoiceRecord(
            id = "inv-zero-disc-001",
            invoiceNumber = 5002,
            timestamp = "2026-11-24 12:00:00",
            items = listOf(BasketItem(product = testProduct, quantity = BigDecimal("2"), taxRateExact = BigDecimal.ZERO)),
            subtotalExact = BigDecimal("20.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("20.00"),
            cashReceivedExact = BigDecimal("20.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Zero discount acceptance test",
            cashierNameAr = "كاشير",
            cashierNameEn = "Cashier",
            isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440098"
        )

        val result = repo.recordSale(zeroDiscountInvoice)
        // Verify discount validation did NOT reject the zero-discount sale:
        val ex = result.exceptionOrNull()
        assertFalse(
            "Zero discount must not be rejected by discount validation",
            ex is IllegalArgumentException && ex.message?.contains("Unsupported nonzero discount") == true
        )
        // Verify that the sale proceeded past Step 2b discount validation gate to Step 5:
        assertTrue(
            "Zero discount sale must pass discount validation: ${ex?.message}",
            ex is IllegalStateException && ex.message?.contains("SaleSyncGateway not configured") == true
        )

        db.close()
    }

    @Test
    fun testRecordSale_productionZeroDiscount_succeedsWithOutboxConfirmationAndGatewayResponse() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)
        val cipher = OutboxPayloadCipher(cryptoEngine)
        val outboxRepo = OutboxRepositoryImpl(db, payloadCipher = cipher)

        val testGateway = object : SaleSyncGateway {
            override fun checkStatus(
                companyId: ServerUlid,
                actorId: ServerUlid,
                deviceId: ClientUuid,
                clientEventId: ClientUuid,
                payloadDigest: PayloadDigest,
                expectedIntent: OnlineSaleIntentProfile?
            ): SyncStatusOutcome = SyncStatusOutcome.NotFound

            override fun submitSale(
                companyId: ServerUlid,
                actorId: ServerUlid,
                deviceId: ClientUuid,
                clientEventId: ClientUuid,
                payloadDigest: PayloadDigest,
                canonicalEventUtf8: ByteArray
            ): SyncSubmitOutcome {
                return SyncSubmitOutcome.Posted(
                    ServerSaleAck(
                        grandTotal = MoneyAmount.of(20),
                        companyId = companyId,
                        clientEventId = clientEventId,
                        payloadDigest = payloadDigest,
                        invoiceUlid = ServerUlid.parse("01JMB000000000000000000099"),
                        paymentUlid = ServerUlid.parse("01JMB000000000000000000098"),
                        serverAcknowledgedAt = "2026-11-24T12:00:00Z",
                        invoiceNumber = "INV-2026-5002",
                        paymentReceiptNumber = "REC-2026-5002"
                    )
                )
            }
        }

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope },
            baseCurrency = "ILS",
            currencyMinorUnits = 2,
            permissions = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate"),
            outboxRepository = outboxRepo,
            saleSyncGateway = testGateway
        )

        val testProduct = Product(
            id = "01JMB000000000000000000010",
            nameAr = "زيت زيتون",
            nameEn = "Olive Oil",
            category = ProductCategory.PANTRY,
            barcode = "7290001234567",
            priceExact = BigDecimal("10.00"),
            costExact = BigDecimal("7.00"),
            unitAr = "كغم",
            unitEn = "kg",
            stockCount = 100,
            accentHex = 0xFF2E7D32L,
            productUnitId = "01JMB000000000000000000020"
        )

        val zeroDiscountInvoice = InvoiceRecord(
            id = "inv-zero-disc-002",
            invoiceNumber = 5003,
            timestamp = "2026-11-24 12:00:00",
            items = listOf(BasketItem(product = testProduct, quantity = BigDecimal("2"), taxRateExact = BigDecimal.ZERO)),
            subtotalExact = BigDecimal("20.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("20.00"),
            cashReceivedExact = BigDecimal("20.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Zero discount full positive path",
            cashierNameAr = "كاشير",
            cashierNameEn = "Cashier",
            isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440097"
        )

        val result = repo.recordSale(zeroDiscountInvoice)
        assertTrue("Zero discount sale must succeed with configured gateway: ${result.exceptionOrNull()?.message}", result.isSuccess)
        val confirmed = result.getOrThrow()
        assertEquals("01JMB000000000000000000099", confirmed.serverInvoiceUlid)
        assertEquals("01JMB000000000000000000098", confirmed.serverPaymentUlid)

        // Verify that Outbox event is persisted and marked CONFIRMED
        val outboxRecord = outboxRepo.getRecord(companyId, actorId, deviceId, ClientUuid.parse("550e8400-e29b-41d4-a716-446655440097"))
        assertNotNull("Outbox record must exist", outboxRecord)
        assertEquals(OutboxStatus.CONFIRMED.wireValue, outboxRecord!!.deliveryState.status)
        assertEquals("01JMB000000000000000000099", outboxRecord.deliveryState.invoiceUlid)

        db.close()
    }
}

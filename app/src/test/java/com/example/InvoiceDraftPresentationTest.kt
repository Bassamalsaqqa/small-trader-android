package com.example

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import com.example.data.CurrentAuthScope
import com.example.data.OfflineDemoTraderRepository
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.merchantread.SalesInvoicesQuery
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.ui.WorkspaceScope
import com.example.ui.staff.FakeStaffSessionCoordinator
import com.example.data.SampleCatalog
import com.example.data.TraderRepository
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.data.mobile.merchantread.LiveInvoiceRecord
import com.example.model.Customer
import com.example.model.InvoiceRecord
import com.example.model.TraderScreen
import com.example.ui.screens.CustomerDetailScreen
import com.example.ui.screens.displayDocumentDate
import com.example.ui.screens.matchingReceiptDetail
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.HomeBusinessInfo
import com.example.data.mobile.merchantread.HomeRecentInvoice
import com.example.data.mobile.merchantread.HomeResponse
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.data.mobile.merchantread.SalesInvoiceDetailLine
import com.example.data.mobile.merchantread.SalesInvoiceDetailResponse
import com.example.data.mobile.merchantread.SalesInvoiceListItem
import com.example.model.AppLanguage
import com.example.model.PrinterStatus
import com.example.model.WesternFormatters
import com.example.model.BasketItem
import com.example.ui.screens.InvoicesHistoryScreen
import com.example.ui.screens.InvoiceHistoryControls
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.example.ui.screens.ReceiptScreen
import com.example.ui.screens.RecentInvoiceRow
import com.example.ui.screens.resolveReceiptAmounts
import com.example.ui.screens.ReviewedReceipt
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InvoiceDraftPresentationTest {
    @get:Rule val compose = createComposeRule()

    private fun item(total: String, status: String = "draft") = SalesInvoiceListItem(
        id = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S67801"),
        invoiceNumber = "INV-801", status = status,
        customerId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S67802"),
        customerName = "Draft Customer", date = "2026-12-03",
        subtotal = BigDecimal(total).setScale(3, java.math.RoundingMode.HALF_UP), discount = BigDecimal.ZERO, tax = BigDecimal.ZERO,
        total = BigDecimal(total).setScale(3, java.math.RoundingMode.HALF_UP), paid = BigDecimal.ZERO,
        remaining = if (status == "void") BigDecimal.ZERO else BigDecimal(total).setScale(3, java.math.RoundingMode.HALF_UP),
        currency = "JOD", currencyMinorUnits = 3, paymentStatus = "ON_CREDIT", createdAt = null,
        returned = BigDecimal.ZERO, totalExact = BigDecimal(total), paidExact = BigDecimal.ZERO,
        returnedExact = BigDecimal.ZERO, remainingExact = if (status == "void") BigDecimal.ZERO else BigDecimal(total)
    )

    @Test
    fun checkoutRequiresReviewOfPostedNamesAndUnitsBeforeCopyAndShare() {
        val row = item("12.346", "posted")
        val checkout = MerchantReadAdapter.toDomainInvoiceRecord(row).copy(
            customerNote = "Local buyer", cashierNameAr = "Local staff", cashierNameEn = "Local staff",
            clientEventId = "local-event", salePayloadDigest = "retained", serverPaymentStatus = null
        )
        val detail = MerchantReadAdapter.toLiveInvoiceRecord(row).copy(
            customerName = "Posted buyer", lines = listOf(SalesInvoiceDetailLine(
                ServerUlid("01JCV8X9M2NQW3TYZ4R5S67804"), ServerUlid("01JCV8X9M2NQW3TYZ4R5S67805"),
                "Posted name", "posted box", BigDecimal.ONE, row.total, row.total, BigDecimal.ZERO, BigDecimal.ZERO
            ))
        )
        val seed = TraderUiState(currentScreen = TraderScreen.RECEIPT, activeReceipt = checkout, isNewlyCompletedSale = true)
        val ready = seed.copy(currentSession = seed.currentSession.copy(
            isDemoSession = false, permissions = setOf("sales.invoice.view")),
            businessInfo = seed.businessInfo.copy(nameEn = "Local shop", nameAr = "Local shop", phone = "5550169"))
        val state = mutableStateOf(ready)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val shadow = org.robolectric.Shadows.shadowOf(app)
        var reads = 0
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language == AppLanguage.AR) {
                ReceiptScreen(state.value, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                    onRetryReceiptDetail = { state.value = state.value.copy(selectedInvoiceDetail = detail) },
                    canExportReceipt = { true }, verifyReceiptExport = { reads++; true })
            }
        }
        fun tap(tag: String) {
            compose.onNodeWithTag(tag).performScrollTo().performClick()
            compose.waitForIdle()
        }
        for (language in listOf(AppLanguage.EN, AppLanguage.AR)) {
            compose.runOnIdle { state.value = ready.copy(language = language) }
            val before = reads
            clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
            tap("toggle_invoice_details_button")
            compose.onNodeWithTag("copy_receipt_text_button").assertIsNotEnabled()
            compose.onNodeWithTag("share_receipt_button").assertIsNotEnabled()
            tap("receipt_detail_retry")
            compose.onNodeWithTag("thermal_receipt_paper").assertDoesNotExist()
            compose.onNodeWithTag("copy_receipt_text_button").assertIsNotEnabled()
            assertEquals(before, reads)
            assertNull(shadow.nextStartedActivity)
            assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
            tap("toggle_invoice_details_button")
            compose.onNodeWithText("1. Posted name").assertExists()
            compose.onNodeWithText("Posted buyer").assertExists()
            tap("copy_receipt_text_button")
            val text = clipboard.primaryClip!!.getItemAt(0).text.toString()
            assertTrue(text.contains("Posted buyer") && text.contains("Posted name") && text.contains("posted box"))
            assertFalse(text.contains("Local") || text.contains("5550169"))
            tap("share_receipt_button")
            val send = shadow.nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(text, send.getStringExtra(Intent.EXTRA_TEXT))
            assertEquals(before + 2, reads)
            val unnamed = com.example.ui.screens.ReviewedReceipt(
                checkout, detail.copy(customerName = null), ready.businessInfo, language, false
            )
            assertFalse(unnamed.text.contains("Local") || unnamed.text.contains("5550169"))
        }
    }

    @Test
    fun mixedSettlementKeepsIssueTenderSeparateFromCurrentPaymentInBothLanguages() {
        // A 100 cash sale was reversed and then paid with 10 cash and 90 by bank.
        // The current wire status can still be PAID_CASH, with the same total.
        val row = item("100", "posted")
        val paid = BigDecimal("100")
        val history = MerchantReadAdapter.toDomainInvoiceRecord(row).copy(
            serverPaymentStatus = "PAID_CASH", isPaidInFull = true, serverPaidExact = paid,
            remainingDebitExact = BigDecimal.ZERO, cashReceivedExact = paid, hasLocalTenderDetails = false
        )
        val checkout = history.copy(
            serverPaymentStatus = null, serverPaidExact = null, hasLocalTenderDetails = true,
            cashReceivedExact = BigDecimal("120"), changeReturnedExact = BigDecimal("20")
        )
        val detail = MerchantReadAdapter.toLiveInvoiceRecord(row).copy(
            paymentStatus = "PAID_CASH", paidExact = paid, remainingDebitExact = BigDecimal.ZERO
        )
        val seed = TraderUiState()
        val lang = mutableStateOf(AppLanguage.EN)
        val showHistory = mutableStateOf(true)
        compose.setContent {
            SmallTraderTheme(isRtl = lang.value == AppLanguage.AR) {
                if (showHistory.value) RecentInvoiceRow(history, lang.value, onClick = {}, demo = false)
                else ReceiptScreen(seed.copy(
                    currentSession = seed.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view")),
                    activeReceipt = checkout, selectedInvoiceDetail = detail, language = lang.value
                ), onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {})
            }
        }
        for (language in listOf(AppLanguage.EN, AppLanguage.AR)) {
            compose.runOnIdle { lang.value = language; showHistory.value = true }
            val ar = language == AppLanguage.AR
            val cashBadge = if (ar) "مدفوعة نقداً" else "Paid Cash"
            compose.onNodeWithText(cashBadge).assertDoesNotExist()
            compose.onNodeWithText(if (ar) "مدفوعة" else "Paid").assertExists()
            compose.runOnIdle { showHistory.value = false }
            compose.onNodeWithText(cashBadge).assertDoesNotExist()
            compose.onNodeWithText(if (ar) "مدفوعة بالكامل" else "Paid in Full").assertExists()
            compose.onNodeWithText(if (ar) "المقبوض عند الإصدار" else "Cash Tendered at Issue").assertExists()
            compose.onNodeWithText(if (ar) "الباقي عند الإصدار" else "Change Returned at Issue").assertExists()

            fun paper(receipt: InvoiceRecord, current: LiveInvoiceRecord?) =
                com.example.ui.screens.ReviewedReceipt(receipt, current, seed.businessInfo, language, false).text
            for (current in listOf(null, detail)) {
                val unknown = paper(history, current)
                val retained = paper(checkout, current)
                for (text in listOf(unknown, retained)) {
                    assertTrue(text.contains(if (ar) "مدفوع بالكامل" else "Paid in Full"))
                    assertFalse(text.contains(if (ar) "مدفوع نقداً" else "Paid in Full (Cash)"))
                    assertFalse(text.contains(if (ar) "مبيعات نقدية" else "Cash Sales Invoice"))
                }
                assertFalse(unknown.contains(if (ar) "عند الإصدار" else "at Issue"))
                assertTrue(retained.lines().contains(language.tr(
                    "المقبوض نقداً عند الإصدار: \u2066120.00 JOD\u2069", "Cash Tendered at Issue: 120.00 JOD"
                )))
                assertTrue(retained.lines().contains(language.tr(
                    "الباقي للزبون عند الإصدار: \u206620.00 JOD\u2069", "Change Returned at Issue: 20.00 JOD"
                )))
            }
            val returned = paper(checkout, detail.copy(paidExact = BigDecimal("90"), returnedExact = BigDecimal.TEN))
            assertTrue(returned.contains(if (ar) "مدفوع ومرتجع" else "Paid & Returned"))
            assertFalse(returned.contains(if (ar) "مدفوع نقداً" else "Paid Cash"))
            val reallocated = paper(checkout, detail.copy(paymentStatus = "PAID"))
            assertTrue(reallocated.contains(if (ar) "المقبوض نقداً عند الإصدار" else "Cash Tendered at Issue"))
        }
    }

    @Test
    fun historyDoesNotPublishAnEmptyDayWhileLoadingOrShowRowsAfterAccessLoss() {
        val seed = TraderUiState(language = AppLanguage.EN)
        val session = seed.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view"))
        val screen = TraderScreen.INVOICES_HISTORY
        val history = mutableStateOf(seed.copy(currentSession = session))
        compose.setContent {
            SmallTraderTheme {
                InvoicesHistoryScreen(history.value, {}, {})
            }
        }
        compose.onNodeWithText("No invoices recorded").assertDoesNotExist()
        compose.onNodeWithText("0.00", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("invoice_history_loading").assertExists()
        compose.runOnIdle {
            history.value = history.value.copy(
                readStatus = mapOf(screen to ReadStatus.FAILED),
                invoices = listOf(MerchantReadAdapter.toDomainInvoiceRecord(item("12.34", "posted")))
            )
        }
        compose.onNodeWithTag("invoice_history_retry").assertExists()
        compose.onNodeWithText("INV-801", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            history.value = history.value.copy(readStatus = mapOf(screen to ReadStatus.READY))
        }
        compose.onNodeWithText("INV-801", substring = true).assertExists()
        compose.onNodeWithText("Today's Sales:", substring = true).assertDoesNotExist()
        compose.runOnIdle {
            history.value = history.value.copy(currentSession = session.copy(permissions = emptySet()))
        }
        compose.onNodeWithText("INV-801", substring = true).assertDoesNotExist()
        compose.onNodeWithText("12.34", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("invoice_history_restricted").assertExists()
    }

    @Test
    fun tinyPostedAndHeldSalesNeverReadAsZero() {
        val sale = MerchantReadAdapter.toDomainInvoiceRecord(item("0.001", "posted"))
        val seed = TraderUiState(language = AppLanguage.EN)
        val state = seed.copy(
            currentSession = seed.currentSession.copy(isDemoSession = false,
                permissions = setOf("sales.invoice.view", "reports.financial.view")),
            invoices = listOf(sale), readStatus = mapOf(TraderScreen.INVOICES_HISTORY to ReadStatus.READY)
        )
        val held = mutableStateOf(false)
        compose.setContent {
            SmallTraderTheme(isRtl = held.value) {
                if (!held.value) InvoicesHistoryScreen(state, {}, {})
                else com.example.ui.screens.SaleRecoveryScreen(
                    state.copy(language = AppLanguage.AR, isPaymentUnverifiedHold = true,
                        activeReceipt = sale.copy(outboxStatus = "unknown_ack", serverLifecycleStatus = null,
                            serverInvoiceUlid = null, serverInvoiceNumber = null)), {}, {}
                )
            }
        }
        compose.onNodeWithTag("invoice_history_posted_total").assertTextEquals("\u2066< 0.01 JOD\u2069")
        compose.runOnIdle { held.value = true }
        compose.onNodeWithTag("held_sale_amount").assertTextEquals(
            "\u2066< 0.01 JOD\u2069 (بالضبط \u20660.001 JOD\u2069)")
    }

    @Test
    fun pendingVoidAndDraftAmountsStayOutOfPostedHistoryTotals() {
        val seed = TraderUiState(language = AppLanguage.EN)
        val session = seed.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view", "reports.financial.view"))
        val rows = listOf(
            MerchantReadAdapter.toDomainInvoiceRecord(item("12.345678", "posted")),
            MerchantReadAdapter.toDomainInvoiceRecord(item("18.30")).copy(id = "different-draft"),
            MerchantReadAdapter.toDomainInvoiceRecord(item("100", "void")).copy(id = "different-void"),
            MerchantReadAdapter.toDomainInvoiceRecord(item("99", "posted")).copy(
                id = "cash-pending", outboxStatus = "PENDING_SYNC", localReceiptNumber = "LOCAL-001",
                serverLifecycleStatus = null, serverInvoiceUlid = null, serverPaymentStatus = null,
                serverInvoiceNumber = null, clientEventId = "pending-one"
            )
        )
        val state = seed.copy(currentSession = session, invoices = rows,
            readStatus = mapOf(TraderScreen.INVOICES_HISTORY to ReadStatus.READY))
        compose.setContent { SmallTraderTheme { InvoicesHistoryScreen(state, {}, {}) } }
        compose.onNodeWithTag("invoice_history_posted_total").assertTextContains("12.35 JOD", substring = true)
        compose.onNodeWithText("0 invoices recorded today", substring = true).assertDoesNotExist()
    }

    @Test
    fun liveSessionCannotOpenOrRecordSimulatedPrinting() {
        val demo = OfflineDemoTraderRepository()
        val vm = TraderViewModel(object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)
        })
        vm.openInvoiceReceipt(MerchantReadAdapter.toDomainInvoiceRecord(item("12.34", "posted")))
        assertFalse(vm.uiState.value.currentSession.isDemoSession)
        val receipt = requireNotNull(vm.uiState.value.activeReceipt)
        vm.setPrinterSheetOpen(true)
        vm.simulateThermalPrint()
        assertFalse(vm.uiState.value.isPrinterSheetOpen)
        assertEquals(receipt, vm.uiState.value.activeReceipt)
        assertNotEquals(PrinterStatus.PRINTED_SUCCESS, vm.uiState.value.printerStatus)
    }

    @Test fun arabicCopyAndShareKeepSubCentExpressionsAndDiscountDirection() {
        val product = OfflineDemoTraderRepository().getProducts().first().copy(saleCurrencyMinorUnits = 3)
        val tiny = BigDecimal("0.001")
        fun row(price: BigDecimal) = BasketItem(
            product, BigDecimal.ONE, unitPriceExact = price, precomputedLineTotalExact = price
        )
        val receipt = InvoiceRecord(
            id = "tiny", invoiceNumber = 7, timestamp = "2026-12-20", items = listOf(row(tiny), row(BigDecimal.ONE)),
            subtotalExact = BigDecimal("1.001"), discountExact = BigDecimal.ONE, netTotalExact = tiny,
            cashReceivedExact = BigDecimal.ZERO, changeReturnedExact = BigDecimal.ZERO, customerNote = "",
            cashierNameAr = "", cashierNameEn = "", isPaidInFull = false, remainingDebitExact = tiny,
            currency = "JOD", currencyMinorUnits = 3
        )
        val state = TraderUiState(activeReceipt = receipt, language = AppLanguage.AR, isNewlyCompletedSale = true)
        val en = ReviewedReceipt(receipt, null, state.businessInfo, AppLanguage.EN, true).text
        assertTrue(en.contains("(1 × < 0.01 JOD) = < 0.01 JOD"))
        assertTrue(en.contains("Discount: -1.00 JOD"))
        assertTrue(en.contains("Net Total: < 0.01 JOD"))
        assertFalse(en.contains('\u2066') || en.contains('\u2069'))
        val ar = ReviewedReceipt(receipt, null, state.businessInfo, AppLanguage.AR, true)
        assertTrue(ar.text.contains("\u2066(1 × < 0.01 JOD) = < 0.01 JOD\u2069"))
        assertTrue(ar.footer.contains("المجموع الفرعي: \u20661.00 JOD\u2069"))
        assertTrue(ar.footer.contains("الخصم: \u2066-1.00 JOD\u2069"))
        assertTrue(ar.footer.contains("الصافي المطلوب: \u2066< 0.01 JOD\u2069"))
        assertTrue(ar.footer.contains("المتبقي بالذمة: \u2066< 0.01 JOD\u2069"))
        assertTrue(ar.text.endsWith(ar.footer.trim()))
        val tinyDiscount = receipt.copy(discountExact = tiny, netTotalExact = BigDecimal.ONE,
            remainingDebitExact = BigDecimal.ONE)
        val footer = ReviewedReceipt(tinyDiscount, null, state.businessInfo, AppLanguage.AR, true).footer
        assertTrue(footer.contains("الخصم: سالب (أقل من \u20660.01 JOD\u2069)"))
        compose.setContent {
            SmallTraderTheme(isRtl = true) {
                ReceiptScreen(state, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {})
            }
        }
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        compose.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        compose.waitForIdle()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        assertEquals(ar.text, clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.onNodeWithTag("share_receipt_button").performScrollTo().performClick()
        compose.waitForIdle()
        val chooser = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(ar.text, send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test fun receiptShare_failureRetryAndCopyEnglish() = checkSharing(AppLanguage.EN)

    @Test fun receiptShare_failureRetryAndCopyArabic() = checkSharing(AppLanguage.AR)

    private fun checkSharing(lang: AppLanguage) {
        val posted = MerchantReadAdapter.toDomainInvoiceRecord(item("12.345678", "posted")).copy(
            timestamp = "2026-12-20T00:01:54.604+05:45"
        )
        val expectedDate = "2026-12-20 00:01:54 +05:45"
        val state = TraderUiState(activeReceipt = posted, language = lang, isNewlyCompletedSale = true)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
        var fail = true
        compose.setContent {
            val base = LocalContext.current
            val context = remember(base) {
                object : ContextWrapper(base) {
                    override fun startActivity(intent: Intent) {
                        if (fail) throw ActivityNotFoundException("private diagnostic")
                        super.startActivity(intent)
                    }
                }
            }
            CompositionLocalProvider(LocalContext provides context) {
                SmallTraderTheme(isRtl = lang == AppLanguage.AR) {
                    ReceiptScreen(state, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {})
                }
            }
        }
        compose.onNodeWithText("\u2066${expectedDate}\u2069").performScrollTo().assertIsDisplayed()
        fun share() {
            compose.onNodeWithTag("share_receipt_button").performScrollTo().performClick()
            compose.waitForIdle()
        }
        val feedback = compose.onNodeWithTag("receipt_share_feedback")
        val failure = lang.tr(
            "تعذّر فتح خيارات المشاركة. حاول مجدداً أو اختر «نسخ».",
            "Couldn’t open sharing options. Try again or choose Copy."
        )
        share()
        feedback.assertTextEquals(failure).assertIsDisplayed()
        assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
        compose.runOnIdle { fail = false }
        share()
        val chooser = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals(lang.tr("مشاركة الملخّص", "Share summary"), chooser.getCharSequenceExtra(Intent.EXTRA_TITLE))
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals(setOf(Intent.EXTRA_TEXT), send.extras!!.keySet())
        val text = send.getStringExtra(Intent.EXTRA_TEXT)!!
        val dateLabel = if (lang == AppLanguage.AR) "التاريخ:" else "Date:"
        assertEquals(listOf("$dateLabel $expectedDate"), text.lines().filter { it.startsWith(dateLabel) })
        assertTrue(text.contains("INV-801"))
        assertTrue(text.contains(lang.tr("فاتورة مبيعات آجلة", "Credit Sales Invoice")))
        val code = requireNotNull(posted.serverInvoiceNumber)
        assertTrue(text.contains(code))
        compose.onNodeWithText(lang.tr("قيد المزامنة", "Pending Sync")).assertDoesNotExist()
        feedback.assertTextEquals(lang.tr(
            "تم تجهيز نص الوثيقة للمشاركة ($code)", "Document text prepared for sharing ($code)"
        ))
        assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())

        compose.runOnIdle { fail = true }
        share()
        feedback.assertTextEquals(failure)
        compose.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        feedback.assertTextEquals(lang.tr("تم نسخ نص الوثيقة للحافظة", "Document text copied to clipboard"))
        assertEquals(text, clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    fun explicitHeldRetryIsSeparateFromCheckAndBoundToTheReviewedSale() {
        val choice = com.example.data.HeldSaleRetry("9759ad10-2d71-4a6b-849b-167aaa51ca09", "reviewed")
        val receipt = MerchantReadAdapter.toDomainInvoiceRecord(item("11.60", "posted")).copy(
            serverInvoiceUlid = null, serverInvoiceNumber = null, serverLifecycleStatus = null,
            serverPaymentStatus = null, outboxStatus = "pending", clientEventId = choice.eventId,
            salePayloadDigest = choice.digest, hasLocalTenderDetails = true
        )
        val state = mutableStateOf(TraderUiState(activeReceipt = receipt, isPaymentUnverifiedHold = true,
            currentSaleClientEventId = choice.eventId))
        var checks = 0
        var retries = 0
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                com.example.ui.screens.SaleRecoveryScreen(state.value, { checks++ }, {}, { reviewed ->
                    assertTrue(reviewed === choice)
                    retries++
                })
            }
        }
        val retry = compose.onNodeWithTag("retry_held_sale_button")
        for (lang in AppLanguage.entries) {
            compose.runOnIdle { state.value = state.value.copy(language = lang, heldSaleRetry = null, activeReceipt = receipt) }
            retry.assertDoesNotExist()
            compose.onNodeWithTag("check_held_status_button").performScrollTo().performClick()
            compose.runOnIdle { state.value = state.value.copy(heldSaleRetry = choice) }
            retry.assertTextEquals(lang.tr("إعادة إرسال البيع نفسه", "Retry original sale")).performScrollTo().performClick()
            compose.runOnIdle { state.value = state.value.copy(isSubmittingSale = true) }
            retry.assertIsNotEnabled()
            compose.runOnIdle { state.value = state.value.copy(isSubmittingSale = false, isNetworkOffline = true) }
            retry.assertDoesNotExist()
            compose.runOnIdle { state.value = state.value.copy(isNetworkOffline = false, activeReceipt = receipt.copy(salePayloadDigest = "changed")) }
            retry.assertDoesNotExist()
            compose.runOnIdle { state.value = state.value.copy(activeReceipt = receipt.copy(outboxStatus = "rejected")) }
            retry.assertDoesNotExist()
        }
        compose.runOnIdle {
            assertEquals(2, checks)
            assertEquals(2, retries)
        }
    }

    @Test
    fun lockedSaleShowsManagerGuidanceAndNoIneffectiveActions() {
        val choice = com.example.data.HeldSaleRetry("9759ad10-2d71-4a6b-849b-167aaa51ca09", "held")
        val receipt = MerchantReadAdapter.toDomainInvoiceRecord(item("11.60", "posted")).copy(
            serverInvoiceUlid = null, serverInvoiceNumber = null, serverLifecycleStatus = null,
            serverPaymentStatus = null, outboxStatus = "auth_blocked", clientEventId = choice.eventId,
            salePayloadDigest = choice.digest
        )
        val state = mutableStateOf(TraderUiState(activeReceipt = receipt, isPaymentUnverifiedHold = true,
            currentSaleClientEventId = choice.eventId, heldSaleRetry = choice))
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                com.example.ui.screens.SaleRecoveryScreen(state.value, {}, {}, {})
            }
        }
        for (lang in AppLanguage.entries) {
            compose.runOnIdle { state.value = state.value.copy(language = lang) }
            compose.onNodeWithTag("held_sale_reference").assertTextEquals("\u2066${choice.eventId}\u2069")
            compose.onNodeWithText(lang.tr("اطلب من المدير", "Ask your manager"), substring = true).assertExists()
            compose.onNodeWithText(lang.tr("لا تقبض المبلغ مرة أخرى", "Do not collect cash again"), substring = true).assertExists()
            compose.onNodeWithTag("check_held_status_button").assertDoesNotExist()
            compose.onNodeWithTag("retry_held_sale_button").assertDoesNotExist()
            compose.onNodeWithTag("acknowledge_rejected_cash").assertDoesNotExist()
        }
    }

    @Test
    fun uncertainPaymentShowsOriginalReferenceAndOneSafeAction() {
        val reference = "9759ad10-2d71-4a6b-849b-167aaa51ca09"
        val held = MerchantReadAdapter.toDomainInvoiceRecord(item("11.60", "posted")).copy(
            serverInvoiceUlid = null, serverInvoiceNumber = null, serverLifecycleStatus = null,
            serverPaymentStatus = null, outboxStatus = "unknown_ack", clientEventId = reference,
            currency = "ILS", cashReceivedExact = BigDecimal("20"), changeReturnedExact = BigDecimal("8.40"),
            hasLocalTenderDetails = true, taxExact = BigDecimal("1.60"), subtotalExact = BigDecimal("11.60"),
            salePayloadDigest = "retained"
        )
        assertEquals(0, resolveReceiptAmounts(held, null).subtotalExact.compareTo(BigDecimal("10.00")))
        val state = mutableStateOf(TraderUiState(activeReceipt = held, isPaymentUnverifiedHold = true))
        var checks = 0
        var acknowledgements = 0
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language.isRtl) {
                com.example.ui.screens.SaleRecoveryScreen(state.value, { checks++ }, { acknowledgements++ })
            }
        }
        for (lang in AppLanguage.entries) {
            compose.runOnIdle { state.value = state.value.copy(language = lang, activeReceipt = held) }
            compose.onNodeWithTag("held_sale_reference").assertTextEquals("\u2066$reference\u2069")
            compose.onNodeWithTag("held_sale_amount").assertTextEquals("\u206611.60 ₪\u2069")
            compose.onNodeWithTag("acknowledge_rejected_cash").assertDoesNotExist()
            compose.onNodeWithTag("check_held_status_button").performScrollTo().performClick()
            compose.runOnIdle { state.value = state.value.copy(isSubmittingSale = true) }
            compose.onNodeWithTag("check_held_status_button").assertIsNotEnabled()
            compose.runOnIdle {
                state.value = state.value.copy(isSubmittingSale = false, activeReceipt = held.copy(outboxStatus = "rejected"))
            }
            compose.onNodeWithTag("check_held_status_button").assertDoesNotExist()
            compose.onNodeWithTag("acknowledge_rejected_cash").performScrollTo().performClick()
        }
        compose.runOnIdle {
            assertEquals(2, checks)
            assertEquals(2, acknowledgements)
        }
    }

    @Test
    fun provisionalReceiptsCannotBeMistakenForConfirmedSalesInEitherLanguage() {
        val posted = MerchantReadAdapter.toDomainInvoiceRecord(item("12.34", "posted"))
        val pending = posted.copy(serverInvoiceUlid = null, serverInvoiceNumber = null,
            serverLifecycleStatus = null, serverPaymentStatus = null, outboxStatus = "pending",
            localReceiptNumber = "LOCAL-TEST-27")
        val state = mutableStateOf(TraderUiState(activeReceipt = pending, isNewlyCompletedSale = true,
            currentSession = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view"))))
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val shadow = org.robolectric.Shadows.shadowOf(app)
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language == AppLanguage.AR) {
                ReceiptScreen(state.value, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                    canExportReceipt = { true }, verifyReceiptExport = { true })
            }
        }
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            compose.runOnIdle { state.value = state.value.copy(language = lang, activeReceipt = pending) }
            val notice = lang.tr("إيصال مؤقت بانتظار تأكيد البيع", "Provisional receipt awaiting sale confirmation")
            compose.onNodeWithText(notice).assertExists()
            clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
            compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
            compose.onNodeWithTag("copy_receipt_text_button").assertIsNotEnabled()
            compose.onNodeWithTag("share_receipt_button").assertIsNotEnabled()
            compose.onNodeWithTag("provisional_sale_reference").assertTextEquals("LOCAL-TEST-27")
            assertNull(shadow.nextStartedActivity)
            assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
            assertEquals(pending, state.value.activeReceipt)
            val local = com.example.ui.screens.ReviewedReceipt(pending, null, state.value.businessInfo, lang, false).text
            assertTrue(local.contains(notice) && local.contains("LOCAL-TEST-27"))
            assertFalse(local.contains("INV-801"))
            compose.runOnIdle {
                state.value = state.value.copy(activeReceipt = posted.copy(serverInvoiceNumber = null,
                    localReceiptNumber = pending.localReceiptNumber))
            }
            compose.onNodeWithText(notice).assertDoesNotExist()
            compose.onNodeWithTag("copy_receipt_text_button").assertIsNotEnabled()
            compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
            compose.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
            compose.waitForIdle()
            val confirmed = clipboard.primaryClip!!.getItemAt(0).text.toString()
            assertTrue(confirmed.contains(lang.tr("رقم الفاتورة غير متاح", "Invoice number unavailable")))
            assertFalse(confirmed.contains("LOCAL-TEST-27"))
            assertFalse(confirmed.contains(WesternFormatters.formatInvoiceCode(posted.invoiceNumber)))
        }
    }

    @Test
    fun liveReceiptWithoutAWorkspaceCheckCannotExport() {
        val receipt = MerchantReadAdapter.toDomainInvoiceRecord(item("12.34", "posted"))
        val state = TraderUiState(
            activeReceipt = receipt, language = AppLanguage.EN,
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false, permissions = setOf("sales.invoice.view"))
        )
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
        compose.setContent {
            SmallTraderTheme(isRtl = false) {
                ReceiptScreen(state, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {})
            }
        }
        compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        for (action in listOf("share_receipt_button", "copy_receipt_text_button")) {
            compose.onNodeWithTag(action).performScrollTo().performClick()
            compose.onNodeWithTag("receipt_share_feedback")
                .assertTextEquals("Couldn’t copy or share. Check that you’re signed in and reopen the document.")
            assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
            assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
    }

    @Test
    fun touchReturnKeepsQueryFilterAndOpenedRowInBothDirections() {
        val seed = TraderUiState()
        val invoice = MerchantReadAdapter.toDomainInvoiceRecord(item("12.000", "posted"))
        val active = mutableStateOf(true)
        val language = mutableStateOf(AppLanguage.AR)
        val controls = InvoiceHistoryControls()
        compose.setContent {
            SmallTraderTheme(isRtl = language.value == AppLanguage.AR) {
                if (active.value) InvoicesHistoryScreen(
                    seed.copy(
                        currentSession = seed.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view")),
                        readStatus = mapOf(TraderScreen.INVOICES_HISTORY to ReadStatus.READY),
                        invoices = listOf(invoice), language = language.value
                    ),
                    onOpenInvoice = { active.value = false }, onStartNewSale = {}, controls = controls
                )
            }
        }
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
            compose.runOnIdle { language.value = lang }
            val search = compose.onNodeWithTag("invoice_search_input")
            search.performTextReplacement("801")
            compose.onNodeWithTag("invoice_filter_CREDIT").performScrollTo().performClick()
            val row = compose.onNodeWithTag("recent_invoice_801")
            row.performScrollTo().performTouchInput { click() }
            compose.runOnIdle {
                assertFalse(active.value)
                assertEquals(invoice.id, controls.openedId)
                active.value = true
            }
            row.assertIsDisplayed().assertIsFocused()
            assertEquals("801", controls.query)
            assertEquals("CREDIT", controls.filter.name)
        }
    }

    @Test
    fun voidHistorySearchUsesOnlyTheServerCustomerSnapshot() {
        val sale = item("12.346", "void").copy(customerName = null)
        val checkout = MerchantReadAdapter.toDomainInvoiceRecord(item("12.346", "posted")).copy(
            customerNote = "Tariq • pickup", clientEventId = "local-event", serverPaymentStatus = null
        )
        val unnamed = MerchantReadAdapter.toDomainInvoiceRecord(sale, checkout)
        val named = MerchantReadAdapter.toDomainInvoiceRecord(sale.copy(customerName = "Original buyer"), checkout)
        val seed = TraderUiState()
        val state = mutableStateOf(seed.copy(
            currentSession = seed.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view")),
            readStatus = mapOf(TraderScreen.INVOICES_HISTORY to ReadStatus.READY), invoices = listOf(unnamed)
        ))
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language == AppLanguage.AR) {
                InvoicesHistoryScreen(state.value, {}, {})
            }
        }
        val search = compose.onNodeWithTag("invoice_search_input")
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            compose.runOnIdle { state.value = state.value.copy(language = lang, invoices = listOf(unnamed)) }
            search.performTextReplacement("INV-801")
            compose.onNodeWithTag("recent_invoice_801").assertExists()
            for (query in listOf("Tariq", "pickup")) {
                search.performTextReplacement(query)
                compose.onNodeWithText(lang.tr("لا تطابق في الفواتير المحمّلة.", "No match in loaded invoices.")).assertExists()
                compose.onNodeWithTag("recent_invoice_801").assertDoesNotExist()
            }
            compose.runOnIdle { state.value = state.value.copy(invoices = listOf(named)) }
            search.performTextReplacement("original")
            compose.onNodeWithText("Original buyer").assertExists()
        }
    }

    @Test
    fun postedReviewAndExportNeverSubstituteCheckoutNotesForMissingNames() {
        val sale = item("12.346", "posted").copy(customerName = null)
        val checkout = MerchantReadAdapter.toDomainInvoiceRecord(sale).copy(
            customerNote = "Tariq • pickup", clientEventId = "local-event", serverPaymentStatus = null
        )
        val summary = MerchantReadAdapter.toDomainInvoiceRecord(sale, checkout)
        val named = MerchantReadAdapter.toDomainInvoiceRecord(sale.copy(customerName = "Original buyer"), checkout)
        assertEquals("Original buyer", named.customerNote)
        val line = SalesInvoiceDetailLine(ServerUlid("01JCV8X9M2NQW3TYZ4R5S67804"), null,
            "Coffee", "box", BigDecimal.ONE, sale.total, sale.total, BigDecimal.ZERO, BigDecimal.ZERO)
        val detail = MerchantReadAdapter.toLiveInvoiceRecord(detailResponse(sale, settled = false, lines = listOf(line)), checkout)
        assertNull(detail.customerName)
        assertNull(MerchantReadAdapter.toLiveInvoiceRecord(sale, checkout).customerName)
        val seed = TraderUiState()
        val reviewed = seed.copy(activeReceipt = summary, currentScreen = TraderScreen.RECEIPT,
            currentSession = seed.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view")))
        assertNotNull(reviewed.receiptExportBlock())
        assertNull(reviewed.copy(selectedInvoiceDetail = detail).receiptExportBlock())
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            fun paper(row: InvoiceRecord, loaded: LiveInvoiceRecord?) =
                com.example.ui.screens.ReviewedReceipt(row, loaded, seed.businessInfo, lang, false)
            val preview = paper(summary, null)
            assertEquals("", preview.customer)
            assertEquals("", MerchantReadAdapter.toDomainInvoiceRecord(sale, named).customerNote)
            assertTrue(preview.text.contains(sale.invoiceNumber))
            val posted = paper(checkout, detail)
            assertEquals("", posted.customer)
            assertTrue(posted.text.contains("Coffee"))
            for (text in listOf(preview.text, posted.text)) {
                assertFalse(text.contains("Tariq") || text.contains("pickup"))
            }
            assertTrue(paper(summary, detail.copy(customerName = "Original buyer")).text.contains("Original buyer"))
        }
    }

    @Test
    fun receiptUsesTheAuthoritativeInvoiceIdentityAndListNameWhileLoadingDetail() {
        val sale = item("12.34", "posted")
        val detail = MerchantReadAdapter.toLiveInvoiceRecord(sale)
        val receipt = MerchantReadAdapter.toDomainInvoiceRecord(sale)
        val stale = detail.copy(serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67803")
        assertNull(matchingReceiptDetail(receipt, stale))
        assertNull(matchingReceiptDetail(receipt.copy(serverInvoiceUlid = stale.serverInvoiceUlid), detail))
        assertSame(detail, matchingReceiptDetail(receipt.copy(id = "local-invoice"), detail))
        val byId = detail.copy(serverInvoiceUlid = null)
        assertSame(byId, matchingReceiptDetail(receipt, byId))
        assertEquals("Draft Customer", receipt.customerNote)
    }

    // Keep the original formatter here as an independent JVM-only reference.
    private fun legacyDocumentDate(value: String): String {
        if ('T' !in value) return value
        return try {
            val time = java.time.OffsetDateTime.parse(value)
            val zone = if (time.offset.totalSeconds == 0) "UTC" else time.offset.id
            "${time.toLocalDate()} ${time.toLocalTime().withNano(0)} $zone"
        } catch (_: java.time.format.DateTimeParseException) {
            value
        }
    }

    private fun assertDocumentDateParity(input: String) {
        assertEquals(input, legacyDocumentDate(input), displayDocumentDate(input))
    }

    @Test
    fun documentDateKeepsTheSourceDayAndOffsetWithoutRounding() {
        val cases = mapOf(
            "2024-02-29T00:01:00.999999999+18:00" to "2024-02-29 00:01 +18:00",
            "2026-12-31T23:59:59.999999999-18:00" to "2026-12-31 23:59:59 -18:00",
            "2000-02-29T10:47:54.1+05:45" to "2000-02-29 10:47:54 +05:45",
            "2026-12-20T10:47:00z" to "2026-12-20 10:47 UTC",
            "2026-12-20T10:47+00:00" to "2026-12-20 10:47 UTC",
            "2026-12-20T10:47:54-00:00" to "2026-12-20 10:47:54 UTC",
            "2026-12-20T10:47-03" to "2026-12-20 10:47 -03:00",
            "2026-12-20T10:47+00:00:01" to "2026-12-20 10:47 +00:00:01",
            "2026-12-20T10:47-03:30:00" to "2026-12-20 10:47 -03:30",
            "0000-02-29T00:00Z" to "0000-02-29 00:00 UTC",
            "+10000-01-01T00:00Z" to "+10000-01-01 00:00 UTC"
        )
        cases.forEach { (input, expected) -> assertEquals(input, expected, displayDocumentDate(input)) }

        val dates = listOf(
            "-999999999-01-01", "-0400-02-29", "0001-01-01", "1500-02-28",
            "1582-10-10", "2024-04-30", "9999-12-31", "+999999999-12-31"
        )
        val clocks = listOf("00:00", "01:02:00.9", "12:34:05.", "23:59:59.123456789")
        val offsets = listOf("Z", "z", "-00", "+18", "-18:00:00", "+00:30", "-00:00:01", "+17:59:59")
        for (date in dates) {
            for (clock in clocks) {
                for (offset in offsets) assertDocumentDateParity("${date}T$clock$offset")
            }
        }
    }

    @Test
    fun documentDateLeavesInvalidOrUnzonedInputIntact() {
        listOf(
            "2026-12-20", "2026-12-20 10:47", "2026-12-20T10:47:54", "2026-12-20t10:47:54Z",
            "2026-02-29T10:47:54Z", "1900-02-29T10:47:54Z", "2026-04-31T10:47:54Z",
            "2026-00-01T10:47:54Z", "2026-01-00T10:47:54Z", "2026-12-20T24:00:00Z",
            "2026-12-20T10:60:00Z", "2026-12-20T10:47:60Z", "2026-12-20T10:47.1Z",
            "2026-12-20T10:47:54.1234567890Z", "2026-12-20T10:47:54Z trailing",
            "2026-12-20T10:47:54+18:01", "2026-12-20T10:47:54-18:00:01",
            "2026-12-20T10:47:54+19:00", "2026-12-20T10:47:54-03:60",
            "2026-12-20T10:47:54+02:00:60", "2026-12-20T10:47:54+0530",
            "-0000-01-01T00:00Z", "+1000000000-01-01T00:00Z"
        ).forEach { input -> assertEquals(input, input, displayDocumentDate(input)) }

        // Let the original parser decide which signed or padded years are accepted.
        for (year in listOf(
            "999", "10000", "+0000", "+00000", "+0000000001", "-0000000001",
            "-00000", "-0100", "-0001", "-10000", "-1000000000", "+00000000001"
        )) {
            for (day in listOf("28", "29")) assertDocumentDateParity("$year-02-${day}T01:02Z")
        }
        for (date in listOf("1500-02-29", "2024-11-31", "2024-13-01", "2024-1-01", " 2024-01-01")) {
            assertDocumentDateParity("${date}T12:34Z")
        }
        for (clock in listOf("1:02", "01:2", "01:02:", "01:02:3", "01:02:03,4", "23:59:60", "24:00")) {
            assertDocumentDateParity("2024-01-01T${clock}Z")
        }
        for (sign in listOf("+", "-")) {
            for (offset in listOf("1", "01:", "01:2", "01:02:", "010203", "00:60", "17:59:60", "18:00:01", "24")) {
                assertDocumentDateParity("2024-01-01T12:34$sign$offset")
            }
        }
        for (separator in listOf("t", " ", "TT", "")) {
            assertDocumentDateParity("2024-01-01${separator}12:34Z")
        }
        for (suffix in listOf("", "Z ", "Z\n", "Z[UTC]", "+00:00Z")) {
            assertDocumentDateParity("2024-01-01T12:34$suffix")
        }
    }

    @Test
    fun serverReceiptDoesNotInventMissingContactOrTender() {
        val invoice = MerchantReadAdapter.toDomainInvoiceRecord(item("12.345678", "posted")).copy(
            customerNote = "", timestamp = "2026-12-20T10:47:54.604Z"
        )
        val state = TraderUiState(language = AppLanguage.EN)
        val session = state.currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view"))
        val current = state.copy(currentSession = session, activeReceipt = invoice,
            businessInfo = state.businessInfo.copy(phone = "", cityAr = "", cityEn = "", taxNumber = ""))
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        compose.setContent {
            SmallTraderTheme {
                ReceiptScreen(current, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                    canExportReceipt = { true }, verifyReceiptExport = { true })
            }
        }
        compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
        compose.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
        compose.waitForIdle()
        val text = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertEquals(listOf("Date: 2026-12-20 10:47:54 UTC"), text.lines().filter { it.startsWith("Date:") })
        assertFalse(text.contains("•"))
        assertFalse(text.lineSequence().any { it.endsWith(": ") })
        assertFalse(text.contains("Cash Tendered: 0.00"))
        assertFalse(text.contains("Cash Tendered at Issue:"))
        assertFalse(text.contains("Change Returned at Issue:"))
        assertTrue(text.contains("12.35 JOD"))
        compose.onNodeWithTag("print_bluetooth_receipt_button").assertDoesNotExist()
        compose.onNodeWithTag("open_sales_return_preview_button").assertDoesNotExist()
    }

    @Test
    fun receiptExportRequiresReviewAndReadGrantEvenWhenCheckoutRemainsVisible() {
        val row = MerchantReadAdapter.toDomainInvoiceRecord(item("12.346", "posted"))
        val cashier = TraderUiState().currentSession.copy(isDemoSession = false,
            permissions = setOf("sales.invoice.create", "sales.invoice.post"))
        val ready = TraderUiState(language = AppLanguage.EN, activeReceipt = row,
            isNewlyCompletedSale = true, currentSession = cashier, currentScreen = TraderScreen.RECEIPT)
        val state = mutableStateOf(ready)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
        compose.setContent {
            SmallTraderTheme {
                ReceiptScreen(state.value, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                    canExportReceipt = { true })
            }
        }
        val copy = compose.onNodeWithTag("copy_receipt_text_button")
        val share = compose.onNodeWithTag("share_receipt_button")
        val toggle = compose.onNodeWithTag("toggle_invoice_details_button")
        val granted = ready.copy(currentSession = cashier.copy(permissions = setOf("sales.invoice.view")))
        for (blocked in listOf(ready, granted.copy(invoiceAccessDenied = true),
            granted.copy(isNetworkOffline = true), granted.copy(isPaymentUnverifiedHold = true),
            granted.copy(activeReceipt = row.copy(outboxStatus = "unknown_ack")))) {
            compose.runOnIdle { state.value = blocked }
            compose.onNodeWithTag("receipt_number").assertTextEquals("INV-801")
            toggle.performScrollTo().performClick()
            compose.onNodeWithTag("thermal_receipt_paper").assertExists()
            copy.assertIsNotEnabled()
            share.assertIsNotEnabled()
            toggle.performScrollTo().performClick()
        }
        compose.runOnIdle { state.value = granted }
        copy.assertIsNotEnabled()
        share.assertIsNotEnabled()
        toggle.performScrollTo().performClick()
        // A local preflight alone cannot authorize either handoff.
        for (button in listOf(copy, share)) {
            button.performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
            assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
        }
    }

    @Test
    fun receiptExportDoesNotOutliveItsReviewOrResumeAfterPause() {
        val row = MerchantReadAdapter.toDomainInvoiceRecord(item("12.346", "posted"))
        val initial = TraderUiState(currentScreen = TraderScreen.RECEIPT, activeReceipt = row,
            currentSession = TraderUiState().currentSession.copy(isDemoSession = false,
                permissions = setOf("sales.invoice.view")))
        val state = mutableStateOf(initial)
        val owner = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle: androidx.lifecycle.LifecycleRegistry = androidx.lifecycle.LifecycleRegistry(this)
        }
        val resumed = androidx.lifecycle.Lifecycle.State.RESUMED
        compose.runOnUiThread { owner.lifecycle.currentState = resumed }
        var reply = kotlinx.coroutines.CompletableDeferred<Boolean>()
        var checks = 0
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
        compose.setContent {
            CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                SmallTraderTheme {
                    if (state.value.currentScreen == TraderScreen.RECEIPT) {
                        ReceiptScreen(state.value, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                            canExportReceipt = { true }, verifyReceiptExport = { checks++; reply.await() })
                    }
                }
            }
        }
        val toggle = compose.onNodeWithTag("toggle_invoice_details_button")
        val copy = compose.onNodeWithTag("copy_receipt_text_button")
        val share = compose.onNodeWithTag("share_receipt_button")
        val interruptions = listOf("collapse", "replace", "navigate", "pause")
        for ((index, interruption) in interruptions.withIndex()) {
            compose.runOnIdle { state.value = initial }
            toggle.performScrollTo().performClick()
            val button = if (index % 2 == 0) copy else share
            button.performScrollTo().performClick()
            copy.assertIsNotEnabled()
            share.assertIsNotEnabled()
            assertEquals(index + 1, checks)
            when (interruption) {
                "collapse" -> toggle.performScrollTo().performClick()
                "replace" -> compose.runOnIdle {
                    state.value = initial.copy(activeReceipt = row.copy(serverInvoiceNumber = "INV-802"))
                }
                "navigate" -> compose.runOnIdle { state.value = initial.copy(currentScreen = TraderScreen.HOME) }
                "pause" -> compose.runOnIdle {
                    owner.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.STARTED
                    owner.lifecycle.currentState = resumed
                }
            }
            compose.waitForIdle()
            reply.complete(true)
            compose.waitForIdle()
            assertEquals(interruption, "unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
            assertNull(interruption, org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
            reply = kotlinx.coroutines.CompletableDeferred()
        }
    }

    private fun receiptResponse() =
        """{"id":"01JCV8X9M2NQW3TYZ4R5S67801","company_id":"01JCV8X9M2NQW3TYZ4R5S6789B",
            "invoice_number":"INV-801","status":"posted","payment_status":"ON_CREDIT",
            "customer_id":"01JCV8X9M2NQW3TYZ4R5S67802","customer_name":"Reviewed customer",
            "date":"2026-12-03","currency":"JOD","currency_minor_units":3,"subtotal":"12.346",
            "discount":"0","tax":"0","total":"12.346","paid":"0","remaining":"12.346",
            "lines":[{"id":"01JCV8X9M2NQW3TYZ4R5S67804","product_id":"01JCV8X9M2NQW3TYZ4R5S67805",
            "product_name":"Reviewed line","unit":"box","quantity":"1","unit_price":"12.346",
            "line_total":"12.346","tax_rate":"0","discount":"0"}]}"""

    @Test fun receiptExportBlocksUnseenRevocationOnCopy() = verifyLiveReceipt("copy_receipt_text_button", 401)
    @Test fun receiptExportBlocksUnseenRevocationOnShare() = verifyLiveReceipt("share_receipt_button", 401)
    @Test fun receiptExportBlocksLostGrantOnCopy() = verifyLiveReceipt("copy_receipt_text_button", 403)
    @Test fun receiptExportBlocksLostGrantOnShare() = verifyLiveReceipt("share_receipt_button", 403)

    @Test fun receiptExportRejectsFailedOrStaleCopy() = verifyLiveReceipt("copy_receipt_text_button")
    @Test fun receiptExportRejectsFailedOrStaleShare() = verifyLiveReceipt("share_receipt_button")

    @Test fun receiptExportKeepsSummaryBytesWhenDetailBecomesAvailable() =
        verifyLiveReceipt("copy_receipt_text_button", summary = true)

    private fun verifyLiveReceipt(action: String, denial: Int? = null, summary: Boolean = false) {
        val company = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789B")
        val actor = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789C")
        val device = ClientUuid("3fa85f64-5717-4562-b3fc-2c963f66afa6")
        var scope = CurrentAuthScope(company, actor, device, "synthetic-invoice-read-credential", 1L, 1000L)
        var now = 999L
        val row = MerchantReadAdapter.toDomainInvoiceRecord(item("12.346", "posted")).copy(customerNote = "Reviewed customer")
        val reads = java.util.concurrent.atomic.AtomicInteger()
        var beforeReply: () -> Unit = {}
        var status = if (summary) 503 else 200
        var body = receiptResponse()
        val wire = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                check(request.path == "/api/mobile/v1/companies/${company.value}/sales/invoices/${row.id}")
                check(request.method == com.example.data.mobile.readclient.HttpMethod.GET)
                check(request.headers["Authorization"] == "Bearer ${scope.token}")
                reads.incrementAndGet()
                beforeReply()
                return TransportResponse(status, body = if (status == 200) body else "{}")
            }
        }
        val origin = "https://shop.example"
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(wire, origin) { scope.token }, company, actor, device,
            permissions = setOf("sales.invoice.view"), authScopeProvider = { scope },
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            merchantReadClient = MerchantReadClient(wire, origin, tokenProvider = { _, _ -> scope.token })
        )
        repo.clock = { now }
        val vm = TraderViewModel(repo, if (denial == 401) AppLanguage.EN else AppLanguage.AR)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val shadow = org.robolectric.Shadows.shadowOf(app)
        fun tap(tag: String) {
            compose.onNodeWithTag(tag).performScrollTo().performClick()
            compose.waitForIdle()
        }
        try {
            vm.openInvoiceReceipt(row)
            awaitReceiptRead { !vm.uiState.value.isLoadingInvoiceDetail }
            assertEquals(summary, vm.uiState.value.selectedInvoiceDetail == null)
            status = 200
            compose.setContent {
                val reviewed = vm.uiState.collectAsState().value
                SmallTraderTheme(isRtl = reviewed.language == AppLanguage.AR) {
                    ReceiptScreen(reviewed, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                        canExportReceipt = { vm.canExportDocument(reviewed, TraderScreen.RECEIPT) },
                        verifyReceiptExport = { vm.verifyReceiptExport(reviewed) })
                }
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
            tap("toggle_invoice_details_button")
            assertEquals(1, reads.get())
            val problems = if (denial != null) listOf("denial")
                else listOf("offline", "error", "malformed", "changed", "expiry", "rotation", "offlineDuringRead")
            for (problem in problems) {
                val prior = reads.get()
                when (problem) {
                    "offline" -> repo.isNetworkOffline = true
                    "error" -> status = 503
                    "malformed" -> body = "{}"
                    "changed" -> body = receiptResponse().replace("12.346", "12.347")
                    "expiry" -> beforeReply = { now = 1000L }
                    "rotation" -> beforeReply = { scope = scope.copy(token = scope.token + "x") }
                    "offlineDuringRead" -> beforeReply = { repo.isNetworkOffline = true }
                    "denial" -> status = requireNotNull(denial)
                }
                tap(action)
                assertNull(problem, shadow.nextStartedActivity)
                assertEquals(problem, "unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
                assertEquals(problem, prior + if (problem == "offline") 0 else 1, reads.get())
                if (problem != "denial") compose.onNodeWithTag("receipt_share_feedback").assertExists()
                repo.isNetworkOffline = false
                now = 999L
                beforeReply = {}
                status = 200
                body = receiptResponse()
            }
            if (denial != null) {
                assertTrue(vm.uiState.value.invoiceAccessDenied)
                assertNull(vm.uiState.value.selectedInvoiceDetail)
                compose.onNodeWithTag("receipt_access_denied").assertExists()
            } else {
                assertFalse(vm.uiState.value.invoiceAccessDenied)
                val reviewedText = vm.formatReceiptShareText()
                assertEquals(!summary, reviewedText.contains("Reviewed line"))
                assertEquals(summary, reviewedText.startsWith("ملخّص الفاتورة فقط."))
                val prior = reads.get()
                tap(action)
                assertEquals(prior + 1, reads.get())
                if (action == "copy_receipt_text_button") {
                    assertEquals(reviewedText, clipboard.primaryClip!!.getItemAt(0).text.toString())
                    assertNull(shadow.nextStartedActivity)
                } else {
                    val send = shadow.nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
                    assertEquals(reviewedText, send.getStringExtra(Intent.EXTRA_TEXT))
                    assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
                }
            }
        } finally {
            repo.close()
        }
    }

    @Test fun receiptRechecksExpiryBeforeBothActions() = checkDocumentExpiry(statement = false)

    @Test
    fun postedHistoryWithoutLinesSharesOnlyALabelledSummaryUntilDetailArrives() {
        val sale = item("12.346", "posted")
        val posted = MerchantReadAdapter.toDomainInvoiceRecord(sale)
        val missingLines = MerchantReadAdapter.toLiveInvoiceRecord(sale)
        val loaded = missingLines.copy(lines = listOf(SalesInvoiceDetailLine(
            id = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67804"), productId = null, productName = "History line",
            unit = "box", quantity = BigDecimal.ONE, unitPrice = sale.total, lineTotal = sale.total,
            taxRate = BigDecimal.ZERO, discount = BigDecimal.ZERO
        )))
        val state = mutableStateOf(TraderUiState(activeReceipt = posted, isNewlyCompletedSale = false,
            currentSession = TraderUiState().currentSession.copy(isDemoSession = false, permissions = setOf("sales.invoice.view"))))
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val shadow = org.robolectric.Shadows.shadowOf(app)
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language == AppLanguage.AR) {
                ReceiptScreen(state.value, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                    canExportReceipt = { true }, verifyReceiptExport = { true })
            }
        }
        fun export(summary: Boolean): String {
            compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
            compose.onNodeWithTag("copy_receipt_text_button").performScrollTo().performClick()
            compose.waitForIdle()
            val text = clipboard.primaryClip!!.getItemAt(0).text.toString()
            compose.onNodeWithTag("share_receipt_button").performScrollTo().performClick()
            compose.waitForIdle()
            val chooser = shadow.nextStartedActivity
            val title = if (summary) state.value.language.tr("مشاركة الملخّص", "Share summary")
                else state.value.language.tr("مشاركة الفاتورة / الإيصال", "Share Invoice / Receipt")
            assertEquals(title, chooser.getCharSequenceExtra(Intent.EXTRA_TITLE))
            val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(text, send.getStringExtra(Intent.EXTRA_TEXT))
            return text
        }
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            val label = lang.tr("ملخّص الفاتورة فقط. تفاصيل الأصناف غير متاحة.", "Invoice summary only. Item details unavailable.")
            for (detail in listOf(null, missingLines, loaded.copy(serverInvoiceUlid = "01JCV8X9M2NQW3TYZ4R5S67803"))) {
                compose.runOnIdle { state.value = state.value.copy(language = lang, selectedInvoiceDetail = detail) }
                val summary = export(summary = true)
                assertEquals(label, summary.lineSequence().first())
                assertTrue(summary.contains("INV-801"))
                assertFalse(summary.contains("History line"))
                compose.onNodeWithTag("receipt_summary_notice").performScrollTo().assertTextEquals(label)
                compose.onNodeWithTag("paper_summary_notice", useUnmergedTree = true).assertTextEquals(label)
                compose.onNodeWithText("0 lines", substring = true).assertDoesNotExist()
                compose.onNodeWithText("0 صنف", substring = true).assertDoesNotExist()
                compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
            }
            compose.runOnIdle { state.value = state.value.copy(selectedInvoiceDetail = loaded) }
            compose.onNodeWithTag("receipt_summary_notice").assertDoesNotExist()
            val complete = export(summary = false)
            assertFalse(complete.contains(label))
            assertTrue(complete.contains("History line"))
            assertTrue(complete.contains("box"))
            compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
            compose.onNodeWithTag("open_sales_return_preview_button").assertDoesNotExist()
            compose.onNodeWithTag("print_bluetooth_receipt_button").assertDoesNotExist()
        }
    }

    private fun awaitReceiptRead(done: () -> Boolean) = compose.waitUntil(5_000) {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        done()
    }

    @Test fun cachedReceiptForbidden() = verifyReceiptDenial(403)

    @Test fun cachedReceiptUnauthenticated() = verifyReceiptDenial(401)

    @Test fun cachedReceiptForbiddenWithUnreadableBody() = verifyReceiptDenial(403, unreadable = true)

    private fun verifyReceiptDenial(status: Int, unreadable: Boolean = false) {
        val company = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789B")
        val actor = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789C")
        val device = ClientUuid("3fa85f64-5717-4562-b3fc-2c963f66afa6")
        val scope = CurrentAuthScope(company, actor, device, "synthetic-invoice-read-credential", 1L, Long.MAX_VALUE)
        val page = """{"company_id":"${company.value}","count":1,"has_more":false,"next_cursor":null,
            "invoices":[{"id":"01JCV8X9M2NQW3TYZ4R5S67801","invoice_number":"INV-801",
            "status":"posted","customer_id":"01JCV8X9M2NQW3TYZ4R5S67802","customer_name":"Draft Customer",
            "date":"2026-12-03","subtotal":"12.346","discount":"0","tax":"0","total":"12.346","paid":"0",
            "remaining":"12.346","currency":"JOD","currency_minor_units":3,"payment_status":"ON_CREDIT","created_at":null}]}"""
        var historyOnline = true
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val wire = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.path.endsWith("/sales/invoices")) {
                    if (!historyOnline) throw java.io.IOException("Interrupted")
                    return TransportResponse(200, body = page)
                }
                check(request.path.endsWith("/sales/invoices/01JCV8X9M2NQW3TYZ4R5S67801"))
                if (attempts.incrementAndGet() == 1) {
                    throw HttpTransportException(HttpTransportException.CATEGORY_TIMEOUT, "No response (403 in text only)")
                }
                if (unreadable) throw HttpTransportException(HttpTransportException.CATEGORY_TIMEOUT,
                    "Unreadable response", httpStatusCode = status)
                return TransportResponse(status, body = "{}")
            }
        }
        val origin = "https://shop.example"
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(wire, origin) { scope.token }, company, actor, device,
            permissions = setOf("sales.invoice.view"), authScopeProvider = { scope },
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            merchantReadClient = MerchantReadClient(wire, origin, tokenProvider = { _, _ -> scope.token })
        )
        try {
            val vm = TraderViewModel(repo, AppLanguage.EN)
            val history = TraderScreen.INVOICES_HISTORY
            vm.navigateTo(history)
            vm.loadScreen(history)
            awaitReceiptRead { vm.uiState.value.invoices.isNotEmpty() }
            val row = vm.uiState.value.invoices.single()
            vm.openInvoiceReceipt(row)
            awaitReceiptRead { !vm.uiState.value.isLoadingInvoiceDetail }
            assertTrue(vm.canExportDocument(vm.uiState.value, TraderScreen.RECEIPT))
            assertTrue(vm.formatReceiptShareText().contains("INV-801"))
            assertEquals("", vm.recordReceiptCopy())
            assertEquals("", vm.recordReceiptShare())
            val reviewed = vm.uiState.value
            vm.retryReceiptDetail(reviewed)
            awaitReceiptRead { !vm.uiState.value.isLoadingInvoiceDetail }
            vm.syncFromRepository()
            val denied = vm.uiState.value
            assertTrue(denied.invoiceAccessDenied)
            assertEquals(ReadStatus.FAILED, denied.readStatus[history])
            assertTrue(denied.invoices.isEmpty())
            assertNull(denied.activeReceipt)
            assertNull(denied.selectedInvoiceDetail)
            assertNull(denied.lastSharedReceiptText)
            assertEquals(0, denied.receiptCopyCount)
            assertFalse(vm.canExportDocument(reviewed, TraderScreen.RECEIPT))
            assertFalse(vm.canExportDocument(denied, TraderScreen.RECEIPT))
            assertEquals("", vm.recordReceiptShare(row))
            assertEquals("", vm.recordReceiptCopy(row))
            vm.openInvoiceReceipt(row)
            assertNull(vm.uiState.value.activeReceipt)
            assertEquals(2, attempts.get())

            compose.setContent {
                val state = vm.uiState.collectAsState().value
                SmallTraderTheme(isRtl = state.language == AppLanguage.AR) {
                    ReceiptScreen(state, {}, onStartNewSale = {}, onBackToHome = { vm.navigateBack() })
                }
            }
            compose.onNodeWithText("You don’t have access to invoices.").assertExists()
            compose.onNodeWithTag("share_receipt_button").assertDoesNotExist()
            compose.onNodeWithTag("copy_receipt_text_button").assertDoesNotExist()
            compose.onNodeWithTag("toggle_invoice_details_button").assertDoesNotExist()
            compose.runOnIdle { vm.toggleLanguage() }
            compose.onNodeWithText("لا تملك صلاحية عرض الفواتير.").assertExists()
            compose.onNodeWithTag("receipt_home_button").performClick()
            assertEquals(history, vm.uiState.value.currentScreen)
            historyOnline = false
            vm.loadScreen(history, retry = true)
            awaitReceiptRead { vm.uiState.value.readStatus[history] == ReadStatus.FAILED }
            assertTrue(vm.uiState.value.invoiceAccessDenied)
            assertEquals("", vm.formatReceiptShareText(row))
            historyOnline = true
            vm.loadScreen(history, retry = true)
            awaitReceiptRead { vm.uiState.value.readStatus[history] == ReadStatus.READY }
            assertFalse(vm.uiState.value.invoiceAccessDenied)
            assertEquals(row, vm.uiState.value.invoices.single())
            assertNull(vm.uiState.value.activeReceipt)
        } finally {
            repo.close()
        }
    }

    @Test
    fun staleHistoryAndDetailCannotReopenDeniedReceiptOrErasePendingSale() {
        val sale = item("12.346", "posted")
        val row = MerchantReadAdapter.toDomainInvoiceRecord(sale)
        val pending = row.copy(id = "pending", localReceiptNumber = "LOCAL-9", outboxStatus = "pending",
            serverInvoiceUlid = null, serverInvoiceNumber = null, serverLifecycleStatus = null, serverPaymentStatus = null)
        val rows = kotlinx.coroutines.flow.MutableStateFlow(listOf(row, pending))
        val recent = HomeRecentInvoice(sale.id, sale.invoiceNumber, "Customer", sale.date, sale.total,
            sale.paid, sale.remaining, sale.currency, sale.paymentStatus)
        val business = HomeBusinessInfo("محل", "Shop", "", "", "", "", "JOD", 3)
        val home = kotlinx.coroutines.flow.MutableStateFlow<HomeResponse?>(HomeResponse(
            ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789B"), sale.date, 1, sale.total, null, 2, null, null,
            listOf(recent), business))
        val demo = OfflineDemoTraderRepository()
        val page = kotlinx.coroutines.CompletableDeferred<Unit>()
        val detail = kotlinx.coroutines.CompletableDeferred<Unit>()
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val repository = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(
                isDemoSession = false, permissions = setOf("sales.invoice.view"))
            override val invoicesFlow = rows
            override val homeMetricsFlow = home
            override fun getInvoices() = rows.value
            override suspend fun refreshInvoices(query: SalesInvoicesQuery): Result<List<InvoiceRecord>> {
                page.await()
                rows.value = listOf(pending, row)
                return Result.success(rows.value)
            }
            override suspend fun getSalesInvoiceDetail(invoicePublicId: String): Result<SalesInvoiceDetailResponse> {
                when (attempts.incrementAndGet()) {
                    2 -> detail.await()
                    3 -> return Result.failure(SecurityException("Denied"))
                }
                return Result.success(detailResponse(sale, settled = true))
            }
        }
        val vm = TraderViewModel(repository)
        val history = TraderScreen.INVOICES_HISTORY
        vm.loadScreen(history)
        vm.openInvoiceReceipt(row)
        awaitReceiptRead { vm.uiState.value.selectedInvoiceDetail != null }
        assertEquals(1, vm.uiState.value.liveHomeMetrics?.recentInvoices?.size)
        val oldDetail = vm.uiState.value.selectedInvoiceDetail
        var completed: Boolean? = null
        try {
            vm.loadInvoiceDetail(row.id) { completed = it }
            awaitReceiptRead { attempts.get() == 2 }
            assertEquals("", vm.recordReceiptCopy(row))
            vm.openInvoiceReceipt(row)
            awaitReceiptRead { !vm.uiState.value.isLoadingInvoiceDetail }
            assertTrue(vm.uiState.value.invoiceAccessDenied)
        } finally {
            detail.complete(Unit)
            page.complete(Unit)
        }
        awaitReceiptRead { completed != null && rows.value.first() == pending }
        assertEquals(false, completed)
        vm.syncFromRepository()
        assertTrue(vm.uiState.value.invoiceAccessDenied)
        assertNull(vm.uiState.value.selectedInvoiceDetail)
        assertEquals("", vm.formatReceiptShareText(row, oldDetail))
        assertEquals(listOf(pending), vm.uiState.value.invoices)
        assertEquals("", vm.recordReceiptCopy())
        val redacted = requireNotNull(vm.uiState.value.liveHomeMetrics)
        assertTrue(redacted.recentInvoices.isEmpty())
        assertNull(redacted.salesTodayTotal)
        assertEquals(2, redacted.lowStockCount)
        vm.openInvoiceReceipt(MerchantReadAdapter.toDomainInvoiceRecord(recent))
        assertNull(vm.uiState.value.activeReceipt)
        vm.openInvoiceReceipt(pending)
        assertEquals(pending, vm.uiState.value.activeReceipt)
        assertTrue(vm.formatReceiptShareText().contains("LOCAL-9"))
        assertEquals("", vm.recordReceiptCopy())
        assertEquals("", vm.recordReceiptShare(row))
    }

    @Test
    fun aFailedHistoryReadRetriesOnlyTheActiveInvoiceAndPreservesAReviewedSummary() {
        val sale = item("12.346", "posted")
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val releaseFirst = kotlinx.coroutines.CompletableDeferred<Unit>()
        val releaseRetry = kotlinx.coroutines.CompletableDeferred<Unit>()
        val demo = OfflineDemoTraderRepository()
        val repository = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)
            override suspend fun getSalesInvoiceDetail(invoicePublicId: String): Result<SalesInvoiceDetailResponse> {
                check(invoicePublicId == sale.id.value)
                if (attempts.incrementAndGet() == 1) {
                    releaseFirst.await()
                    return Result.failure(java.io.IOException("Synthetic read interruption"))
                }
                releaseRetry.await()
                val line = SalesInvoiceDetailLine(
                    id = ServerUlid("01JCV8X9M2NQW3TYZ4R5S67804"), productId = null, productName = "Reloaded item",
                    unit = "box", quantity = BigDecimal.ONE, unitPrice = sale.total, lineTotal = sale.total,
                    taxRate = BigDecimal.ZERO, discount = BigDecimal.ZERO
                )
                return Result.success(detailResponse(sale, settled = true, lines = listOf(line)))
            }
        }
        val vm = TraderViewModel(repository, AppLanguage.EN)
        vm.openInvoiceReceipt(MerchantReadAdapter.toDomainInvoiceRecord(sale))
        compose.setContent {
            val reviewed = vm.uiState.collectAsState().value
            SmallTraderTheme(isRtl = false) {
                ReceiptScreen(reviewed, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                    onRetryReceiptDetail = { vm.retryReceiptDetail(reviewed) }, canExportReceipt = { true })
            }
        }
        fun awaitDetail(condition: () -> Boolean) = compose.waitUntil(5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            condition()
        }
        try {
            awaitDetail { attempts.get() == 1 }
            val loading = vm.uiState.value
            compose.onNodeWithTag("receipt_detail_retry").performScrollTo().assertIsNotEnabled()
            vm.retryReceiptDetail(loading)
            releaseFirst.complete(Unit)
            awaitDetail { !vm.uiState.value.isLoadingInvoiceDetail }
            compose.onNodeWithTag("receipt_summary_notice").assertExists()
            val failed = vm.uiState.value
            assertNull(failed.selectedInvoiceDetail)
            assertTrue(vm.formatReceiptShareText().startsWith("Invoice summary only. Item details unavailable."))
            vm.retryReceiptDetail(loading)
            assertFalse(vm.uiState.value.isLoadingInvoiceDetail)
            compose.onNodeWithTag("receipt_detail_retry").performScrollTo().performClick()
            awaitDetail { attempts.get() == 2 }
            compose.onNodeWithTag("receipt_detail_retry").assertIsNotEnabled()
            vm.retryReceiptDetail(failed)
            vm.retryReceiptDetail(vm.uiState.value)
            releaseRetry.complete(Unit)
            awaitDetail { vm.uiState.value.selectedInvoiceDetail != null }
            assertFalse(vm.uiState.value.isLoadingInvoiceDetail)
            assertEquals(2, attempts.get())
            compose.onNodeWithTag("receipt_detail_retry").assertDoesNotExist()
            compose.onNodeWithTag("receipt_summary_notice").assertDoesNotExist()
            compose.onNodeWithText("Reloaded item", substring = true).performScrollTo().assertIsDisplayed()
            assertFalse(vm.formatReceiptShareText().contains("Invoice summary only"))
            assertTrue(vm.formatReceiptShareText().contains("Reloaded item"))
            vm.navigateTo(TraderScreen.USER_PROFILE)
            vm.retryReceiptDetail(vm.uiState.value)
            assertFalse(vm.uiState.value.isLoadingInvoiceDetail)
        } finally {
            releaseFirst.complete(Unit)
            releaseRetry.complete(Unit)
        }
    }

    private fun detailResponse(
        sale: SalesInvoiceListItem,
        settled: Boolean,
        lines: List<SalesInvoiceDetailLine> = emptyList()
    ): SalesInvoiceDetailResponse {
        val paid = if (settled) sale.total else BigDecimal.ZERO
        return SalesInvoiceDetailResponse(
            id = sale.id, companyId = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789B"),
            invoiceNumber = "INV-801", status = "posted",
            paymentStatus = if (settled) "PAID_CASH" else "ON_CREDIT",
            customerId = sale.customerId, customerName = sale.customerName, date = sale.date,
            currency = sale.currency, currencyMinorUnits = sale.currencyMinorUnits,
            subtotal = sale.subtotal, discount = sale.discount, tax = sale.tax,
            total = sale.total, paid = paid, remaining = sale.total.subtract(paid),
            lines = lines, thermalReceipt = null
        )
    }

    @Test
    fun lateRefreshCannotReplaceNewerDetailAfterReopeningTheSameInvoice() {
        val sale = item("12.346", "posted")
        val receipt = MerchantReadAdapter.toDomainInvoiceRecord(sale)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val resumeEarlier = kotlinx.coroutines.CompletableDeferred<Unit>()
        val demo = OfflineDemoTraderRepository()
        val repository = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)

            override suspend fun getSalesInvoiceDetail(invoicePublicId: String): Result<SalesInvoiceDetailResponse> {
                val index = requests.incrementAndGet()
                if (index == 2) resumeEarlier.await()
                return Result.success(detailResponse(sale, settled = index == 3))
            }
        }
        val vm = TraderViewModel(repository)
        fun awaitDetail(condition: () -> Boolean) = compose.waitUntil(5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            condition()
        }
        vm.openInvoiceReceipt(receipt)
        awaitDetail { vm.uiState.value.selectedInvoiceDetail != null }
        var superseded: Boolean? = null
        vm.loadInvoiceDetail(sale.id.value) { superseded = it }
        try {
            awaitDetail { requests.get() == 2 }
            vm.openInvoiceReceipt(receipt)
            awaitDetail { vm.uiState.value.selectedInvoiceDetail?.paymentStatus == "PAID_CASH" }
        } finally {
            resumeEarlier.complete(Unit)
        }
        awaitDetail { superseded != null }
        val latest = vm.uiState.value.selectedInvoiceDetail!!
        assertEquals("PAID_CASH", latest.paymentStatus)
        assertEquals(0, latest.remainingDebitExact.compareTo(BigDecimal.ZERO))
        assertEquals(false, superseded)
    }

    @Test
    fun returningFromProfileReloadsMissingDetailWithoutEnablingOffscreenExport() {
        val sale = item("12.346", "posted")
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val demo = OfflineDemoTraderRepository()
        val repository = object : TraderRepository by demo {
            override fun getCurrentSession() = demo.getCurrentSession().copy(isDemoSession = false)

            override suspend fun getSalesInvoiceDetail(invoicePublicId: String): Result<SalesInvoiceDetailResponse> {
                val index = requests.incrementAndGet()
                if (index <= 2) release.await()
                return Result.success(detailResponse(sale, settled = index == 3))
            }
        }
        val vm = TraderViewModel(repository)
        vm.openInvoiceReceipt(MerchantReadAdapter.toDomainInvoiceRecord(sale))
        var completed: Boolean? = null
        try {
            compose.waitUntil(5_000) { requests.get() == 1 }
            vm.loadInvoiceDetail(sale.id.value) { completed = it }
            compose.waitUntil(5_000) { requests.get() == 2 }
            vm.navigateTo(TraderScreen.USER_PROFILE)
            assertEquals(TraderScreen.USER_PROFILE, vm.uiState.value.currentScreen)
        } finally {
            release.complete(Unit)
        }
        compose.waitUntil(5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            completed != null
        }
        assertEquals(false, completed)
        assertNull(vm.uiState.value.selectedInvoiceDetail)
        assertFalse(vm.canExportDocument(vm.uiState.value, TraderScreen.RECEIPT))
        assertTrue(vm.navigateBack())
        assertEquals(TraderScreen.RECEIPT, vm.uiState.value.currentScreen)
        compose.waitUntil(5_000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            vm.uiState.value.selectedInvoiceDetail?.paymentStatus == "PAID_CASH"
        }
        assertEquals(0, vm.uiState.value.selectedInvoiceDetail!!.remainingDebitExact.compareTo(BigDecimal.ZERO))
        vm.navigateTo(TraderScreen.USER_PROFILE)
        assertTrue(vm.navigateBack())
        assertEquals(3, requests.get())
    }

    @Test
    fun statementExportRequiresAnUnchangedOnlineReadForEveryAction() {
        val company = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789B")
        val actor = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789C")
        val device = ClientUuid("3fa85f64-5717-4562-b3fc-2c963f66afa6")
        val customer = Customer("01ARZ3NDEKTSV4RRFFQ69G5FC1", "اسم قديم", "Cached name",
            phone = "5550147", creditLimitExact = java.math.BigDecimal("741.21"))
        var scope = CurrentAuthScope(company, actor, device, "test_statement_credential_123456789", 1L, 1000L)
        var now = 999L
        var reads = 0
        var beforeReply: () -> Unit = {}
        var status = 200
        var exact = "12.341"
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (!request.path.endsWith("/statement")) return TransportResponse(404, body = "{}")
                reads++
                beforeReply()
                val body = if (status != 200) """{"error":{"code":"FORBIDDEN","message":"private"}}""" else
                    """{"customer_id":"${customer.id}","customer_name":"Amal","from_date":null,"to_date":null,
                    "currencies":{"ILS":{"currency":"ILS","opening_balance":"$exact","closing_balance":"$exact",
                    "total_debits":"0","total_credits":"0","entries":[],"aging":{"unspecified":"0","current":"$exact",
                    "days_1_30":"0","days_31_60":"0","days_61_90":"0","days_90_plus":"0","total":"$exact"}}}}"""
                return TransportResponse(status, mapOf("Content-Type" to "application/json"), body)
            }
        }
        val origin = "https://shop.example"
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(transport, origin) { scope.token }, company, actor, device,
            permissions = setOf("customers.view", "sales.statement.view"),
            authScopeProvider = { scope }, ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            merchantReadClient = MerchantReadClient(transport, origin, tokenProvider = { _, _ -> scope.token })
        )
        repo.clock = { now }
        val vm = TraderViewModel(repo, AppLanguage.EN)
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val shadow = org.robolectric.Shadows.shadowOf(app)
        val open = "share_customer_statement_button"
        val preview = compose.onNodeWithTag("customer_statement_preview_text")
        val copy = "copy_customer_statement_button"
        val share = "share_reviewed_statement_button"
        fun review() {
            compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasTestTag(open))
            compose.onNodeWithTag(open).performClick()
            preview.assertTextContains("12.34", substring = true)
        }
        try {
            vm.selectCustomerForDetail(customer)
            compose.setContent {
                val reviewed = vm.uiState.collectAsState().value
                SmallTraderTheme {
                    CustomerDetailScreen(reviewed, {}, {}, {},
                        canExportStatement = { vm.canExportDocument(reviewed, TraderScreen.CUSTOMER_DETAIL) },
                        verifyStatementExport = { vm.verifyStatementExport(reviewed) },
                        onFormatStatementText = { vm.formatCustomerStatementText(customer) },
                        onRetryStatement = { vm.loadCustomerStatement(it) })
                }
            }
            review()
            assertEquals(1, reads)
            compose.onNodeWithTag(copy).performClick()
            compose.waitForIdle()
            assertEquals(2, reads)
            val reviewedText = clipboard.primaryClip!!.getItemAt(0).text.toString()
            preview.assertTextEquals(reviewedText)
            fun assertStatementIdentity(text: String) {
                assertTrue(text.contains("Amal"))
                assertFalse(text.contains(customer.nameEn))
                assertFalse(text.contains(customer.nameAr))
                assertFalse(text.contains(customer.phone!!))
                assertFalse(text.contains("741.21"))
                assertFalse(text.contains("Debt alert") || text.contains("تنبيه الدين") || text.contains("Credit Limit") || text.contains("سقف الائتمان"))
            }
            assertStatementIdentity(reviewedText)
            compose.onNodeWithTag(share).performClick()
            compose.waitForIdle()
            assertEquals(3, reads)
            val send = shadow.nextStartedActivity.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(reviewedText, send.getStringExtra(Intent.EXTRA_TEXT))
            compose.runOnIdle {
                vm.setLanguage(AppLanguage.AR)
                assertStatementIdentity(vm.formatCustomerStatementText(customer))
                vm.setLanguage(AppLanguage.EN)
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("", "untouched"))
            for (action in listOf(copy, share)) {
                for (problem in listOf("offline", "changed", "error", "denied", "revoked", "expiry", "rotation", "grant")) {
                    val prior = reads
                    when (problem) {
                        "offline" -> repo.isNetworkOffline = true
                        "changed" -> exact = "12.342" // Same 2dp display, different economic value.
                        "error" -> status = 503
                        "denied" -> status = 403
                        "revoked" -> status = 401
                        "expiry" -> beforeReply = { now = 1000L }
                        "rotation" -> beforeReply = { scope = scope.copy(token = scope.token + "x") }
                        "grant" -> beforeReply = {
                            vm.switchUserSession(repo.getCurrentSession().copy(permissions = setOf("customers.view")))
                        }
                    }
                    compose.onNodeWithTag(action).performClick()
                    compose.waitForIdle()
                    assertEquals(problem, prior + if (problem == "offline") 0 else 1, reads)
                    assertNull(problem, shadow.nextStartedActivity)
                    assertEquals(problem, "untouched", clipboard.primaryClip!!.getItemAt(0).text.toString())
                    preview.assertDoesNotExist()
                    if (problem in listOf("denied", "revoked", "grant")) {
                        assertNull(vm.uiState.value.selectedCustomerStatement)
                        assertTrue(vm.formatCustomerStatementText(customer).isBlank())
                        assertEquals(customer.id, vm.uiState.value.selectedCustomerForDetail?.id)
                        compose.onNodeWithTag("customer_currency_statement_ILS").assertDoesNotExist()
                    }
                    now = 999L
                    beforeReply = {}
                    status = 200
                    exact = "12.341"
                    repo.isNetworkOffline = false
                    if (problem == "grant") {
                        compose.onNodeWithTag(open).assertDoesNotExist()
                        compose.onNodeWithTag("customer_statement_loading").assertDoesNotExist()
                        compose.runOnIdle { vm.switchUserSession(repo.getCurrentSession()) }
                    } else if (problem == "denied") {
                        val retry = "customer_statement_retry_button"
                        compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasTestTag(retry))
                        compose.onNodeWithTag(retry).performClick()
                    } else {
                        compose.runOnIdle { vm.loadCustomerStatement(customer.id) }
                    }
                    review()
                }
            }
        } finally {
            repo.close()
        }
    }

    @Test fun statementRechecksExpiryBeforeBothActions() = checkDocumentExpiry(statement = true)

    private fun checkDocumentExpiry(statement: Boolean) {
        val company = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789B")
        val actor = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789C")
        val device = ClientUuid("3fa85f64-5717-4562-b3fc-2c963f66afa6")
        val coordinator = FakeStaffSessionCoordinator(company, actor, device)
        val ready = coordinator.createReadReadyState(company, "Test shop", currencyMinorUnits = 2)
        coordinator.authState = ready
        var current = coordinator
        val scope = WorkspaceScope(coordinator, { current }, ready, coordinator.currentGeneration)
        val customer = Customer(id = "01ARZ3NDEKTSV4RRFFQ69G5FC1", nameAr = "الأمل", nameEn = "Amal", phone = "")
        val origin = "https://shop.example"
        val receiptReads = java.util.concurrent.atomic.AtomicInteger()
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.path.endsWith("/sales/invoices/01JCV8X9M2NQW3TYZ4R5S67801")) {
                    receiptReads.incrementAndGet()
                    val invoice = receiptResponse()
                    return TransportResponse(200, mapOf("Content-Type" to "application/json"), invoice)
                }
                if (!request.path.endsWith("/statement")) return TransportResponse(404, body = "{}")
                val body = """{"customer_id":"${customer.id}","customer_name":"Amal","from_date":null,"to_date":null,
                    "currencies":{"ILS":{"currency":"ILS","opening_balance":"-12.34","closing_balance":"-12.34",
                    "total_debits":"0","total_credits":"0","entries":[],"aging":{"unspecified":"0","current":"0",
                    "days_1_30":"0","days_31_60":"0","days_61_90":"0","days_90_plus":"0","total":"0"}}}}"""
                return TransportResponse(200, mapOf("Content-Type" to "application/json"), body)
            }
        }
        var supplyExpiry = true
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(transport, origin) { ready.session.token }, company, actor, device,
            permissions = if (statement) setOf("customers.view", "sales.statement.view") else setOf("sales.invoice.view"),
            authScopeProvider = { if (supplyExpiry) scope() else scope()?.copy(expiresAtEpochMs = null) },
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            merchantReadClient = MerchantReadClient(transport, origin, tokenProvider = { _, _ -> scope()?.token })
        )
        val expires = java.time.Instant.parse(ready.session.expiresAt).toEpochMilli()
        var now = expires - 1
        repo.clock = { now }
        val vm = TraderViewModel(repo, if (statement) AppLanguage.AR else AppLanguage.EN)
        if (statement) {
            vm.selectCustomerForDetail(customer)
        } else {
            vm.openInvoiceReceipt(MerchantReadAdapter.toDomainInvoiceRecord(item("12.346", "posted")))
            compose.waitUntil(5_000) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                vm.uiState.value.selectedInvoiceDetail?.invoiceNumber == "INV-801"
            }
        }
        val reviewed = vm.uiState.value
        assertFalse(vm.canExportDocument(reviewed,
            if (statement) TraderScreen.RECEIPT else TraderScreen.CUSTOMER_DETAIL))
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val shadow = org.robolectric.Shadows.shadowOf(app)
        val share = if (statement) "share_reviewed_statement_button" else "share_receipt_button"
        val copy = if (statement) "copy_customer_statement_button" else "copy_receipt_text_button"
        fun tap(tag: String) {
            val button = compose.onNodeWithTag(tag)
            if (!statement) button.performScrollTo()
            button.performClick()
            compose.waitForIdle()
        }
        // Control only the printed minute. Authorization still uses the repository clock.
        val dateLine = Regex("""(?m)^تاريخ الكشف: \d{4}-\d{2}-\d{2} \d{2}:\d{2}$""")
        val firstDate = "تاريخ الكشف: 2026-12-27 14:23"
        var displayDate = firstDate
        fun previewText() = compose.onNodeWithTag("customer_statement_preview_text")
            .fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        fun preview() {
            if (!statement) return
            val tag = "share_customer_statement_button"
            compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasTestTag(tag))
            tap(tag)
            compose.onNodeWithTag("customer_statement_preview_text").assertExists()
        }
        try {
            compose.setContent {
                SmallTraderTheme(isRtl = statement) {
                    if (statement) {
                        CustomerDetailScreen(reviewed, {}, {}, {},
                            canExportStatement = { vm.canExportDocument(reviewed, TraderScreen.CUSTOMER_DETAIL) },
                            verifyStatementExport = { vm.verifyStatementExport(reviewed) },
                            onFormatStatementText = {
                                vm.formatCustomerStatementText(customer).replaceFirst(dateLine, displayDate)
                            })
                    } else {
                        ReceiptScreen(reviewed, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {},
                            canExportReceipt = { vm.canExportDocument(reviewed, TraderScreen.RECEIPT) },
                            verifyReceiptExport = { vm.verifyReceiptExport(reviewed) })
                    }
                }
            }
            if (!statement) tap("toggle_invoice_details_button")
            preview()
            val firstPreview = if (statement) previewText() else null
            tap(copy)
            if (!statement) assertEquals(2, receiptReads.get())
            val copied = clipboard.primaryClip!!.getItemAt(0).text.toString()
            assertTrue(copied.contains(if (statement) "Amal" else "INV-801"))
            if (statement) assertFalse(copied.contains(customer.nameAr))
            if (!statement) {
                assertTrue(copied.contains("Reviewed customer"))
                assertTrue(copied.contains("Reviewed line"))
                assertFalse(copied.contains("Draft Customer"))
                compose.onNodeWithText("Customer: Reviewed customer").assertExists()
                compose.onNodeWithText("Reviewed customer").assertExists()
            } else {
                assertEquals(firstPreview, copied)
                assertTrue(copied.contains(firstDate))
                assertTrue(copied.contains("رصيد مقدم للزبون"))
                compose.onNodeWithTag("customer_statement_preview_text").assertTextEquals(copied)
            }
            tap(share)
            if (!statement) assertEquals(3, receiptReads.get())
            val chooser = shadow.nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            assertEquals(copied, chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
                .getStringExtra(Intent.EXTRA_TEXT))
            // Returning from a dismissed chooser does not send another intent or discard the document.
            if (statement) {
                compose.onNodeWithTag("customer_statement_preview_text").assertTextEquals(copied)
                compose.onNodeWithText("إغلاق").performClick()
                compose.onNodeWithTag("customer_statement_preview_text").assertDoesNotExist()
                preview()
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
            for ((index, action) in listOf(share, copy, share, copy).withIndex()) {
                if (index > 0) {
                    now = expires - 1
                    preview()
                }
                now = expires + (index / 2)
                tap(action)
                assertNull(shadow.nextStartedActivity)
                assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
                if (statement) compose.onNodeWithTag("customer_statement_preview_text").assertDoesNotExist()
            }
            supplyExpiry = false
            assertFalse(repo.canExportDocument())
            supplyExpiry = true
            // A replaced coordinator or a different actor must fail even at the same generation.
            now = expires - 1
            val other = FakeStaffSessionCoordinator(company, actor, device)
            other.authState = ready
            for (action in listOf(copy, share)) {
                for (change in listOf("actor", "coordinator", "generation")) {
                    preview()
                    when (change) {
                        "actor" -> coordinator.authState = ready.copy(session = ready.session.copy(
                            actorUlid = ServerUlid("01JCV8X9M2NQW3TYZ4R5S6789D")
                        ))
                        "coordinator" -> current = other
                        "generation" -> coordinator.currentGeneration++
                    }
                    tap(action)
                    assertNull(shadow.nextStartedActivity)
                    assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
                    current = coordinator
                    coordinator.authState = ready
                    if (change == "generation") coordinator.currentGeneration--
                }
            }
            // A rotated credential for the same workspace supplies its own expiry.
            now = expires
            coordinator.authState = ready.copy(session = ready.session.copy(
                token = "rotated_test_credential_for_same_workspace",
                expiresAt = java.time.Instant.ofEpochMilli(expires + 10_000).toString()
            ))
            preview()
            if (statement) assertEquals(copied, previewText())
            tap(copy)
            assertEquals(copied, clipboard.primaryClip!!.getItemAt(0).text.toString())
            if (statement) {
                // Reopening across a minute boundary must copy the newly reviewed text.
                compose.onNodeWithText("إغلاق").performClick()
                compose.onNodeWithTag("customer_statement_preview_text").assertDoesNotExist()
                displayDate = "تاريخ الكشف: 2026-12-27 14:24"
                preview()
                val reopened = previewText()
                assertEquals(copied.replaceFirst(firstDate, displayDate), reopened)
                tap(copy)
                assertEquals(reopened, clipboard.primaryClip!!.getItemAt(0).text.toString())
            }
        } finally {
            repo.close()
        }
    }

    @Test
    fun documentExportRechecksTheRepositoryEvenBeforeRecomposition() {
        val demo = OfflineDemoTraderRepository()
        var active = true
        val vm = TraderViewModel(object : TraderRepository by demo {
            override fun isScopeActive() = active
        })
        val outgoing = vm.uiState.value
        assertFalse(vm.canExportDocument(outgoing, TraderScreen.RECEIPT))
        assertFalse(vm.canExportDocument(outgoing, TraderScreen.CUSTOMER_DETAIL))
        vm.openInvoiceReceipt(MerchantReadAdapter.toDomainInvoiceRecord(item("12.34", "posted"))
            .copy(serverInvoiceUlid = null))
        val reviewed = vm.uiState.value
        assertFalse(vm.canExportDocument(reviewed, TraderScreen.CUSTOMER_DETAIL))
        assertTrue(vm.canExportDocument(reviewed, TraderScreen.RECEIPT))
        active = false
        assertFalse(vm.canExportDocument(reviewed, TraderScreen.RECEIPT))
        active = true
        vm.toggleLanguage()
        assertFalse(vm.canExportDocument(reviewed, TraderScreen.RECEIPT))
    }

    @Test
    fun pendingStatementCheckDisablesBothActionsAndCannotExportAfterDismissalOrReplacement() {
        val customer = Customer("01ARZ3NDEKTSV4RRFFQ69G5FC1", "الأمل", "Amal")
        val statement = LiveCustomerStatement(customer.id, "Amal", null, null, emptyMap())
        val state = mutableStateOf(TraderUiState(
            language = AppLanguage.EN, currentScreen = TraderScreen.CUSTOMER_DETAIL,
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false,
                permissions = setOf("customers.view", "sales.statement.view")),
            selectedCustomerForDetail = customer, selectedCustomerStatement = statement
        ))
        var response = kotlinx.coroutines.CompletableDeferred<Boolean>()
        var checks = 0
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        clipboard.setPrimaryClip(ClipData.newPlainText("", "untouched"))
        compose.setContent {
            SmallTraderTheme {
                CustomerDetailScreen(state.value, {}, {}, {}, canExportStatement = { true },
                    verifyStatementExport = { checks++; response.await() },
                    onFormatStatementText = { "Reviewed" })
            }
        }
        val button = "share_customer_statement_button"
        val copy = compose.onNodeWithTag("copy_customer_statement_button")
        val share = compose.onNodeWithTag("share_reviewed_statement_button")
        for (attempt in 1..2) {
            compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasTestTag(button))
            compose.onNodeWithTag(button).performClick()
            if (attempt == 1) copy.performClick() else share.performClick()
            copy.assertIsNotEnabled()
            share.assertIsNotEnabled()
            assertEquals(attempt, checks)
            if (attempt == 1) compose.onNodeWithText("Close").performClick()
            else compose.runOnIdle { state.value = state.value.copy(customerStatementRevision = 2L) }
            compose.onNodeWithTag("customer_statement_preview_text").assertDoesNotExist()
            response.complete(true)
            compose.waitForIdle()
            assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
            assertEquals("untouched", clipboard.primaryClip!!.getItemAt(0).text.toString())
            response = kotlinx.coroutines.CompletableDeferred()
        }
    }

    @Test
    fun statement_onlySharesTheReviewedLiveText_andClosesOnLossOfScope() {
        val customer = Customer(id = "01ARZ3NDEKTSV4RRFFQ69G5FC1", nameAr = "الأمل", nameEn = "Amal", phone = "")
        val statement = LiveCustomerStatement(customer.id, customer.nameEn, null, null, emptyMap())
        val ready = TraderUiState(
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false, permissions = setOf("customers.view", "sales.statement.view")),
            selectedCustomerForDetail = customer, selectedCustomerStatement = statement
        )
        val state = mutableStateOf(ready)
        var active = true
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        compose.setContent {
            val current = state.value
            SmallTraderTheme(isRtl = current.language == AppLanguage.AR) {
                CustomerDetailScreen(current, {}, {}, {}, canExportStatement = { active }, verifyStatementExport = { active }, onFormatStatementText = { id ->
                    assertEquals(customer.id, id)
                    current.language.tr("الأمل 12.34 USD", "Amal 12.34 USD")
                })
            }
        }
        val button = "share_customer_statement_button"
        fun scrollToPreviewButton() {
            compose.onAllNodes(hasScrollAction())[0].performScrollToNode(hasTestTag(button))
        }
        val preview = compose.onNodeWithTag("customer_statement_preview_text")
        val share = compose.onNodeWithTag("share_reviewed_statement_button")
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
            compose.runOnIdle { state.value = ready.copy(language = lang) }
            scrollToPreviewButton()
            compose.onNodeWithTag(button).performClick()
            val expected = lang.tr("الأمل 12.34 USD", "Amal 12.34 USD")
            preview.assertTextEquals(expected)
            share.assertIsDisplayed().performClick()
            compose.waitForIdle()
            val chooser = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("text/plain", send.type)
            assertEquals(setOf(Intent.EXTRA_TEXT), send.extras!!.keySet())
            assertEquals(expected, send.getStringExtra(Intent.EXTRA_TEXT))
            val clipboard = app.getSystemService(ClipboardManager::class.java)!!
            clipboard.setPrimaryClip(ClipData.newPlainText("", "unchanged"))
            active = false
            share.performClick()
            compose.waitForIdle()
            assertNull(org.robolectric.Shadows.shadowOf(app).nextStartedActivity)
            preview.assertDoesNotExist()
            compose.onNodeWithTag(button).performClick()
            preview.assertDoesNotExist()
            active = true
            compose.onNodeWithTag(button).performClick()
            preview.assertExists()
            active = false
            compose.onNodeWithTag("copy_customer_statement_button").performClick()
            assertEquals("unchanged", clipboard.primaryClip!!.getItemAt(0).text.toString())
            preview.assertDoesNotExist()
            active = true
            compose.onNodeWithTag(button).performClick()
            compose.runOnIdle { state.value = ready.copy(language = lang, isScopeInvalidated = true) }
            preview.assertDoesNotExist()
            share.assertDoesNotExist()
        }
        compose.runOnIdle { state.value = ready }
        scrollToPreviewButton()
        compose.onNodeWithTag(button).performClick()
        preview.assertExists()
        compose.runOnIdle {
            state.value = ready.copy(language = AppLanguage.EN, currentSession = ready.currentSession.copy(
                permissions = setOf("customers.view", "customers.statement.view", "sales.document.share")
            ))
        }
        compose.onNodeWithTag("customer_detail_screen").assertExists()
        compose.onNodeWithTag(button).assertDoesNotExist()
        compose.onNodeWithText("Transaction History").assertDoesNotExist()
        preview.assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(selectedCustomerStatement = null, isLoadingCustomerStatement = true) }
        compose.onNodeWithTag("customer_statement_loading").assertDoesNotExist()
        for (unavailable in listOf(
            ready.copy(selectedCustomerStatement = statement.copy(customerId = "another")),
            ready.copy(isLoadingCustomerStatement = true),
            ready.copy(customerStatementError = "restricted"),
            ready.copy(isScopeInvalidated = true)
        )) {
            compose.runOnIdle { state.value = unavailable }
            if (unavailable.isScopeInvalidated) {
                // Losing the company removes the entire detail screen, including its controls.
                compose.onNodeWithTag(button).assertDoesNotExist()
                share.assertDoesNotExist()
                compose.onNodeWithTag("copy_customer_statement_button").assertDoesNotExist()
            } else {
                scrollToPreviewButton()
                compose.onNodeWithTag(button).assertIsNotEnabled()
            }
            preview.assertDoesNotExist()
        }
        compose.runOnIdle {
            state.value = ready.copy(language = AppLanguage.EN, currentSession = ready.currentSession.copy(isDemoSession = true))
        }
        scrollToPreviewButton()
        compose.onNodeWithTag(button).performClick()
        val sample = "Demo statement\nAmal 12.34 USD"
        preview.assertTextEquals(sample)
        compose.onNodeWithText("Preview before copying").assertIsDisplayed()
        compose.onNodeWithText("Demo statement").assertDoesNotExist()
        share.assertDoesNotExist()
        compose.onNodeWithTag("copy_customer_statement_button").performClick()
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        assertEquals(sample, clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    fun drafts_zeroAndNonzero_listFallbackAndLoadedDetail_neverOfferIssuance_inArabicAndEnglish() {
        val state = mutableStateOf(TraderUiState())
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language == AppLanguage.AR) {
                ReceiptScreen(state.value, onPrintReceipt = { error("Draft print action exposed") },
                    onStartNewSale = {}, onBackToHome = {})
            }
        }
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
            if (vm.uiState.value.language != lang) vm.toggleLanguage()
            for (total in listOf("0.000000", "12.345678")) {
                val draft = MerchantReadAdapter.toDomainInvoiceRecord(item(total))
                for (loaded in listOf(false, true)) {
                    val detail = if (loaded) MerchantReadAdapter.toLiveInvoiceRecord(item(total)) else null
                    // Loaded lifecycle overrides even a stale posted list record.
                    val fallback = if (loaded) draft.copy(serverLifecycleStatus = "posted") else draft
                    val amounts = resolveReceiptAmounts(fallback, detail)
                    assertFalse(amounts.canIssueDocument)
                    assertFalse(amounts.isVoid)
                    assertFalse(amounts.isPaidInFull)
                    assertEquals(BigDecimal(total), amounts.netTotalExact)
                    assertEquals(BigDecimal.ZERO, amounts.paidExact)
                    assertEquals(BigDecimal.ZERO, amounts.returnedExact)
                    assertEquals(BigDecimal(total), amounts.remainingDueExact)
                    compose.runOnIdle {
                        state.value = TraderUiState(activeReceipt = fallback, selectedInvoiceDetail = detail,
                            language = lang, isNewlyCompletedSale = true)
                    }
                    compose.onNodeWithText(lang.tr("مسودة فاتورة — غير مرحّلة", "Draft invoice — not posted")).assertIsDisplayed()
                    assertTrue(compose.onAllNodesWithText(WesternFormatters.formatReceiptMoneyBidi(
                        BigDecimal(total), "JOD", lang), substring = true).fetchSemanticsNodes().isNotEmpty())
                    for (tag in listOf("receipt_completion_banner", "thermal_receipt_paper",
                        "toggle_invoice_details_button", "share_receipt_button", "copy_receipt_text_button",
                        "print_bluetooth_receipt_button")) compose.onNodeWithTag(tag).assertDoesNotExist()
                    assertEquals("", vm.formatReceiptShareText(fallback, overrideDetail = detail))
                }
                vm.openInvoiceReceipt(draft)
                assertEquals("", vm.recordReceiptShare())
                assertEquals("", vm.recordReceiptCopy())
                vm.simulateThermalPrint()
                assertEquals(PrinterStatus.ERROR, vm.uiState.value.printerStatus)
                assertEquals(0, vm.uiState.value.activeReceipt?.printCount)
                assertEquals(0, vm.uiState.value.receiptShareCount)
                assertEquals(0, vm.uiState.value.receiptCopyCount)
            }
        }
    }

    @Test
    fun postedCreditInvoice_keepsReceiptThermalAndShare_inArabicAndEnglish() {
        val state = mutableStateOf(TraderUiState())
        compose.setContent {
            SmallTraderTheme(isRtl = state.value.language == AppLanguage.AR) {
                ReceiptScreen(state.value, onPrintReceipt = {}, onStartNewSale = {}, onBackToHome = {})
            }
        }
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val posted = MerchantReadAdapter.toDomainInvoiceRecord(item("12.345678", "posted"))
        for (lang in listOf(AppLanguage.AR, AppLanguage.EN)) {
            if (vm.uiState.value.language != lang) vm.toggleLanguage()
            for (loaded in listOf(false, true)) {
                val detail = if (loaded) MerchantReadAdapter.toLiveInvoiceRecord(item("12.345678", "posted")) else null
                // A fresh posted detail also supersedes a stale draft list record.
                val fallback = if (loaded) posted.copy(serverLifecycleStatus = "draft") else posted
                compose.runOnIdle { state.value = TraderUiState(activeReceipt = fallback,
                    selectedInvoiceDetail = detail, language = lang, isNewlyCompletedSale = true) }
                compose.onNodeWithText(lang.tr("تم تسجيل البيع الآجل بالذمة", "Credit Invoice Posted")).performScrollTo().assertIsDisplayed()
                compose.onNodeWithTag("receipt_unissued_document").assertDoesNotExist()
                compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
                compose.onNodeWithTag("thermal_receipt_paper").assertExists()
                // Collapse again so the next scenario verifies expansion independently.
                compose.onNodeWithTag("toggle_invoice_details_button").performScrollTo().performClick()
                val share = vm.formatReceiptShareText(fallback, overrideDetail = detail)
                assertTrue(share.contains(lang.tr("فاتورة مبيعات آجلة", "Credit Sales Invoice")))
                assertFalse(share.contains(lang.tr("مسودة فاتورة — غير مرحّلة", "Draft invoice — not posted")))
                assertTrue(resolveReceiptAmounts(fallback, detail).canIssueDocument)
            }
        }
        vm.openInvoiceReceipt(posted)
        vm.simulateThermalPrint()
        assertEquals(PrinterStatus.PRINTED_SUCCESS, vm.uiState.value.printerStatus)
        assertEquals(1, vm.uiState.value.activeReceipt?.printCount)
    }

    @Test
    fun homeAndHistory_showDraftLifecycleInsteadOfCredit_forZeroAndNonzeroDrafts_inBothLanguages() {
        val invoice = mutableStateOf(MerchantReadAdapter.toDomainInvoiceRecord(item("0")))
        val lang = mutableStateOf(AppLanguage.EN)
        val history = mutableStateOf(false)
        compose.setContent {
            SmallTraderTheme(isRtl = lang.value == AppLanguage.AR) {
                if (history.value) InvoicesHistoryScreen(TraderUiState(invoices = listOf(invoice.value), language = lang.value),
                    onOpenInvoice = {}, onStartNewSale = {})
                else RecentInvoiceRow(invoice.value, lang.value, onClick = {})
            }
        }
        for (language in listOf(AppLanguage.AR, AppLanguage.EN)) {
            for (total in listOf("0", "12.345678")) {
                for (isHistory in listOf(false, true)) {
                    compose.runOnIdle {
                        invoice.value = MerchantReadAdapter.toDomainInvoiceRecord(item(total))
                        lang.value = language
                        history.value = isHistory
                    }
                    assertTrue(compose.onAllNodesWithText(language.tr("مسودة فاتورة — غير مرحّلة", "Draft invoice — not posted"))
                        .fetchSemanticsNodes().isNotEmpty())
                }
            }
        }
    }

    @Test
    fun homeSummaryWithoutLifecycle_neverInfersVoidOrIssuesReceipt() {
        val lang = mutableStateOf(AppLanguage.EN)
        val summary = HomeRecentInvoice(item("0").id, "INV-801", "Customer", "2026-12-03",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "JOD", "ON_CREDIT")
        compose.setContent {
            SmallTraderTheme(isRtl = lang.value == AppLanguage.AR) {
                RecentInvoiceRow(MerchantReadAdapter.toDomainInvoiceRecord(summary), lang.value, onClick = {}, demo = false)
            }
        }
        val fallback = MerchantReadAdapter.toDomainInvoiceRecord(summary)
        val amounts = resolveReceiptAmounts(fallback, null)
        assertFalse(amounts.isVoid)
        assertFalse(amounts.canIssueDocument)
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        assertEquals("", vm.formatReceiptShareText(fallback))
        for (language in listOf(AppLanguage.AR, AppLanguage.EN)) {
            compose.runOnIdle { lang.value = language }
            compose.onNodeWithText(language.tr("حالة الفاتورة غير متاحة", "Invoice status unavailable")).assertIsDisplayed()
            compose.onNodeWithText(language.tr("ملغاة", "Void")).assertDoesNotExist()
        }
        assertTrue(resolveReceiptAmounts(fallback.copy(serverLifecycleStatus = "void"), null).isVoid)
        // Ordinary local/outbox captures keep their existing provisional receipt workflow.
        val local = OfflineDemoTraderRepository().getInvoices().first()
        assertTrue(resolveReceiptAmounts(local.copy(outboxStatus = "PENDING"), null).canIssueDocument)
    }
}

package com.example

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.data.TraderRepository
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.model.Customer
import com.example.ui.screens.CustomerDetailScreen
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.HomeRecentInvoice
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.data.mobile.merchantread.SalesInvoiceListItem
import com.example.model.AppLanguage
import com.example.model.PrinterStatus
import com.example.model.WesternFormatters
import com.example.ui.screens.InvoicesHistoryScreen
import com.example.ui.screens.ReceiptScreen
import com.example.ui.screens.RecentInvoiceRow
import com.example.ui.screens.RecentLiveInvoiceRow
import com.example.ui.screens.resolveReceiptAmounts
import com.example.ui.theme.SmallTraderTheme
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
        remaining = BigDecimal(total).setScale(3, java.math.RoundingMode.HALF_UP),
        currency = "JOD", currencyMinorUnits = 3, paymentStatus = "ON_CREDIT", createdAt = null,
        returned = BigDecimal.ZERO, totalExact = BigDecimal(total), paidExact = BigDecimal.ZERO,
        returnedExact = BigDecimal.ZERO, remainingExact = BigDecimal(total)
    )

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

    @Test fun receiptShare_failureRetryAndCopyEnglish() = checkSharing(AppLanguage.EN)

    @Test fun receiptShare_failureRetryAndCopyArabic() = checkSharing(AppLanguage.AR)

    private fun checkSharing(lang: AppLanguage) {
        val posted = MerchantReadAdapter.toDomainInvoiceRecord(item("12.345678", "posted"))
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
        assertEquals(lang.tr("مشاركة الفاتورة / الإيصال", "Share Invoice / Receipt"),
            chooser.getCharSequenceExtra(Intent.EXTRA_TITLE))
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals(setOf(Intent.EXTRA_TEXT), send.extras!!.keySet())
        val text = send.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(text.contains("INV-801"))
        assertTrue(text.contains(lang.tr("فاتورة مبيعات آجلة", "Credit Sales Invoice")))
        val code = WesternFormatters.formatInvoiceCode(posted.invoiceNumber)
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
    fun documentExportRechecksTheRepositoryEvenBeforeRecomposition() {
        val demo = OfflineDemoTraderRepository()
        var active = true
        val vm = TraderViewModel(object : TraderRepository by demo {
            override fun isScopeActive() = active
        })
        val reviewed = vm.uiState.value
        assertTrue(vm.canExportDocument(reviewed))
        active = false
        assertFalse(vm.canExportDocument(reviewed))
        active = true
        vm.toggleLanguage()
        assertFalse(vm.canExportDocument(reviewed))
    }

    @Test
    fun statement_onlySharesTheReviewedLiveText_andClosesOnLossOfScope() {
        val customer = Customer(id = "01ARZ3NDEKTSV4RRFFQ69G5FC1", nameAr = "الأمل", nameEn = "Amal", phone = "")
        val statement = LiveCustomerStatement(customer.id, customer.nameEn, null, null, emptyMap())
        val ready = TraderUiState(
            currentSession = SampleCatalog.demoStaff.first().copy(isDemoSession = false),
            selectedCustomerForDetail = customer, selectedCustomerStatement = statement
        )
        val state = mutableStateOf(ready)
        var active = true
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        compose.setContent {
            val current = state.value
            SmallTraderTheme(isRtl = current.language == AppLanguage.AR) {
                CustomerDetailScreen(current, {}, {}, {}, canExportStatement = { active }, onFormatStatementText = { id ->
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
        for (unavailable in listOf(
            ready.copy(selectedCustomerStatement = statement.copy(customerId = "another")),
            ready.copy(isLoadingCustomerStatement = true),
            ready.copy(customerStatementError = "restricted"),
            ready.copy(isScopeInvalidated = true)
        )) {
            compose.runOnIdle { state.value = unavailable }
            scrollToPreviewButton()
            compose.onNodeWithTag(button).assertIsNotEnabled()
            preview.assertDoesNotExist()
        }
        compose.runOnIdle {
            state.value = ready.copy(language = AppLanguage.EN, currentSession = ready.currentSession.copy(isDemoSession = true))
        }
        scrollToPreviewButton()
        compose.onNodeWithTag(button).performClick()
        val sample = "Demo statement\nAmal 12.34 USD"
        preview.assertTextEquals(sample)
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
                RecentLiveInvoiceRow(summary, lang.value, onClick = {})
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

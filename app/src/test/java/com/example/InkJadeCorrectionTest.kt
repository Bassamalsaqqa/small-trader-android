package com.example

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.SampleCatalog
import com.example.model.*
import com.example.ui.components.DocumentPreviewText
import com.example.ui.components.SimulatedBarcodeScannerSheet
import com.example.ui.screens.*
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.quantityWithUnitLabel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
class InkJadeCorrectionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var lang by mutableStateOf(AppLanguage.EN)
    private fun field(tag: String) = rule.onNodeWithTag(tag)
    private fun layout(node: SemanticsNodeInteraction): TextLayoutResult {
        assertEquals("Clipped text", node.getUnclippedBoundsInRoot(), node.getBoundsInRoot())
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        val text = layout.layoutInput.text.text
        // Compose can reconstruct a simple Text's paragraph at the parent's max width.
        // Measure each line against the actual node, including labels aligned to the right.
        assertFalse(text, layout.didOverflowHeight)
        assertEquals(text, text.length, layout.getLineEnd(layout.lineCount - 1))
        for (line in 0 until layout.lineCount) {
            assertFalse(text, layout.isLineEllipsized(line))
            val width = layout.getLineRight(line) - layout.getLineLeft(line)
            assertTrue("$text needs $width px in ${layout.size}", width <= layout.size.width + 1f)
        }
        return layout
    }

    private fun bill(type: String, due: BigDecimal) = SettlementTarget(
        type, "b", "TEST-01", "2026-01-02", originalAmountExact = due,
        allocatedAmountExact = BigDecimal.ZERO, remainingAmountExact = due
    )

    @Test fun invalidBillNeverProjectsCreditAndCorrectionRestoresExactRemainders() {
        val due = BigDecimal("480.00")
        var targets by mutableStateOf(listOf(bill("invoice", due)))
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                CustomerPaymentCollectionDialog(Customer("a", "علي", "Ali", balanceExact = due), lang, {},
                    onConfirmPaymentExact = { _, _, _, _, _ -> error("Preview only") }, settlementTargets = targets)
            }
        }
        field("target_checkbox_invoice_b").performScrollTo().performClick()
        val amount = field("target_allocation_input_invoice_b")
        val submit = field("confirm_customer_payment_button")
        val balance = field("payment_projected_balance_banner")
        val remaining = field("target_remainder_invoice_b")
        amount.performScrollTo().performTextReplacement("500.00")
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            balance.assertDoesNotExist()
            remaining.assertDoesNotExist()
            submit.assertIsNotEnabled()
            val error = rule.onNodeWithTag("target_error_invoice_b", useUnmergedTree = true)
            error.performScrollTo().assertIsDisplayed().assertTextContains("\u2066480.00\u00A0₪\u2069", substring = true)
            val result = layout(error)
            val text = result.layoutInput.text.text
            assertEquals(result.getLineForOffset(text.indexOf("480")), result.getLineForOffset(text.indexOf('₪')))
            assertTrue(result.getBoundingBox(text.indexOf("480")).left < result.getBoundingBox(text.indexOf('₪')).left)
        }
        amount.performTextReplacement("١٠٠٫٥٠")
        submit.assertIsEnabled()
        remaining.assertTextContains("379.50", substring = true)
        balance.assertTextContains("379.50", substring = true)
        rule.runOnIdle { targets = emptyList() }
        submit.assertIsNotEnabled()
        balance.assertDoesNotExist()
    }

    @Test fun supplierExcessBlocksBothProjectionsButAllowsARealAdvance() {
        val due = BigDecimal("80.00")
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                PaySupplierDialog(Supplier("s", "مورد", "Supplier", balanceOwedExact = due, advancesExact = BigDecimal.ZERO),
                    lang, {}, onPaySupplier = { _, _, _ -> error("Unexpected payment") },
                    onPaySupplierExactWithResult = { _, _, _, _, _, done -> done(Result.failure(IllegalArgumentException("Rejected"))) },
                    settlementTargets = listOf(bill("purchase", due)))
            }
        }
        field("target_checkbox_purchase_b").performScrollTo().performClick()
        val amount = field("supplier_pay_amount_input")
        val submit = field("confirm_supplier_payment_button")
        val balance = field("supplier_payment_projected_balance_banner")
        val remaining = field("target_remainder_purchase_b")
        amount.performScrollTo().performTextReplacement("75")
        submit.assertIsNotEnabled()
        balance.assertDoesNotExist()
        remaining.assertDoesNotExist()
        field("supplier_allocation_summary_card").assertTextContains("5.00\u00A0₪", substring = true)
        amount.performTextReplacement("100")
        balance.assertTextContains("Our credit after payment", substring = true).assertTextContains("20.00", substring = true)
        remaining.assertTextContains("0.00", substring = true)
        submit.assertIsEnabled().performClick()
        field("supplier_pay_inline_error").assertExists()
        balance.assertDoesNotExist()
        remaining.assertDoesNotExist()
        field("clear_supplier_allocations_button").performScrollTo().performClick()
        field("supplier_unapplied_advance_notice").assertExists()
        balance.assertTextContains("20.00", substring = true)
        submit.assertIsEnabled()
    }

    @Test fun stockPresetsTranslateWhileTypedTextAndQuantitySurviveDirectionAndLanguageChanges() {
        val product = SampleCatalog.initialProducts.first().copy(stockCountExact = BigDecimal("18.125"))
        var saved: Pair<Int, String>? = null
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                ProductDetailScreen(TraderUiState(language = lang, selectedProductForDetail = product), {},
                    { _, _, _ -> error("Unexpected price") }, { _, qty, note -> saved = qty to note })
            }
        }
        field("product_detail_list").performScrollToNode(hasTestTag("adjust_product_stock_button"))
        field("adjust_product_stock_button").performScrollTo().performClick()
        val reason = field("stock_reason_input")
        reason.assertTextContains("New stock received")
        rule.runOnIdle { lang = AppLanguage.AR }
        reason.assertTextContains("استلام بضاعة جديدة للمستودع")
        rule.onNodeWithText("خصم / تالف (−)").performScrollTo().performClick()
        reason.assertTextContains("تالف أو منتهي الصلاحية")
        rule.onNodeWithText("تصحيح جرد فعلي (عجز)").performScrollTo().performClick()
        rule.runOnIdle { lang = AppLanguage.EN }
        reason.assertTextContains("Audit count correction (shortage)")
        field("stock_delta_input").performScrollTo().performTextReplacement("٣")
        rule.onNodeWithText("15.125", substring = true).assertExists()
        reason.performScrollTo().performTextReplacement("New stock received")
        rule.onNodeWithText("Add Stock (+)").performScrollTo().performClick()
        rule.runOnIdle { lang = AppLanguage.AR }
        reason.assertTextContains("New stock received")
        field("stock_delta_input").assertTextContains("3")
        field("confirm_stock_adjust_button").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(3 to "New stock received", saved) }
    }

    @Test fun everyAvailableInvoiceFilterIsWholeAndSelectableWithoutHorizontalScrollingAtDoubleText() {
        val invoices = SampleCatalog.initialInvoices(SampleCatalog.initialProducts)
        val first = invoices.first()
        val returned = first.copy(id = "returned", invoiceNumber = 800, serverPaymentStatus = "PAID",
            serverPaidExact = BigDecimal.ZERO, serverReturnedExact = first.netTotalExact)
        val controls = InvoiceHistoryControls()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    InvoicesHistoryScreen(TraderUiState(language = lang, invoices = invoices + returned), {}, {}, controls = controls)
                }
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            for (filter in InvoiceFilter.entries) {
                val chip = field("invoice_filter_${filter.name}")
                chip.assert(!hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)))
                chip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                assertEquals(chip.getUnclippedBoundsInRoot(), chip.getBoundsInRoot())
                val label = rule.onNode(hasText(language.tr(filter.ar, filter.en) + " (", substring = true) and
                    hasAnyAncestor(hasTestTag("invoice_filter_${filter.name}")), useUnmergedTree = true)
                assertEquals(1, layout(label).lineCount)
                chip.performTouchInput { click() }.assertIsSelected()
                rule.runOnIdle { assertEquals(filter, controls.filter) }
            }
        }
    }

    @Test fun numberedUnitsKeepExactQuantitiesIncludingWholeValuesBeyondLongRange() {
        assertEquals("9,223,372,036,854,775,808 × 1L", quantityWithUnitLabel(BigDecimal("9223372036854775808.00"), "1L"))
        assertEquals("0.000001 × 1L", quantityWithUnitLabel(BigDecimal("0.00000100"), "1L"))
    }

    @Test fun receiptDefaultsFollowLanguageUntilEditedAndNumberedUnitsStayDistinct() {
        val products = SampleCatalog.initialProducts
        val bill = PurchaseBill("b", "TEST-01", "s", totalExact = BigDecimal("30.00"),
            expectedProductId = products.first().id, expectedQuantity = 3)
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) { PhysicalGoodsReceiptDialog(bill, products, lang, {}) }
        }
        val note = field("grn_note_input")
        note.assertTextContains("Goods received against bill #TEST-01")
        rule.onNodeWithText("3 × 1L Bottle").assertExists()
        field("grn_qty_label").assertTextEquals("0 × 1L Bottle")
        rule.runOnIdle { lang = AppLanguage.AR }
        note.assertTextContains("استلام مخزني", substring = true)
        note.performScrollTo().performTextReplacement("Lot A / ١٢٣")
        rule.runOnIdle { lang = AppLanguage.EN }
        note.assertTextContains("Lot A / ١٢٣")
    }

    @Test fun previewIsolatesPhonesDatesReferencesAndSignedMoneyWithoutAlteringTheReviewedText() {
        val original = "نابلس • 09-2381042 (0599-123456)\n2026-12-29 11:45 | فاتورة #INV-1042 | +\u2066185.00 ₪\u2069"
        rule.setContent {
            SmallTraderTheme(isRtl = true) {
                DocumentPreviewText(original, MaterialTheme.typography.bodyMedium, Modifier.testTag("preview"))
            }
        }
        val node = field("preview").assertTextEquals(original)
        val result = layout(node)
        val drawn = result.layoutInput.text.text
        for (token in listOf("09-2381042", "0599-123456", "2026-12-29 11:45", "#INV-1042", "+185.00\u00A0₪")) {
            assertTrue(drawn, drawn.contains("\u2066$token\u2069"))
            val start = drawn.indexOf(token)
            for (offset in start until start + token.lastIndex) {
                if (result.getLineForOffset(offset) == result.getLineForOffset(offset + 1)) {
                    assertTrue(token, result.getBoundingBox(offset).left < result.getBoundingBox(offset + 1).left)
                }
            }
        }
    }

    @Test fun scannerAvailabilityHasRoomBesideALongPackNameInBothLanguages() {
        val product = SampleCatalog.initialProducts.first { it.id == "p_zaatar_jenin" }
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                SimulatedBarcodeScannerSheet(TraderUiState(language = lang, products = listOf(product)), {}, {}, {}, {}, {}, {})
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            val available = rule.onNodeWithText(language.tr("• متاح 24", "• Avail 24"), useUnmergedTree = true)
            available.performScrollTo().assertIsDisplayed()
            assertEquals(1, layout(available).lineCount)
            rule.onNodeWithText("0.00\u00A0₪", substring = true, useUnmergedTree = true).assertExists()
        }
    }
}

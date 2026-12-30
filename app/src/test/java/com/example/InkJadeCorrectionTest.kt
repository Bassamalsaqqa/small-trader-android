package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.example.data.OfflineDemoTraderRepository
import com.example.data.SampleCatalog
import com.example.model.*
import com.example.ui.components.BluetoothPrinterModalSheet
import com.example.ui.components.DocumentPreviewText
import com.example.ui.components.SimulatedBarcodeScannerSheet
import com.example.ui.components.TraderFilter
import com.example.ui.screens.*
import com.example.ui.staff.MfaMode
import com.example.ui.staff.StaffMfaScreen
import com.example.ui.staff.StaffWorkspaceUiState
import com.example.ui.theme.SmallTraderTheme
import com.example.ui.theme.TraderTheme
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.quantityWithUnitLabel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.math.BigDecimal
import kotlin.math.roundToInt

internal fun SemanticsNodeInteraction.readable(): TextLayoutResult {
    assertIsDisplayed()
    assertEquals("Clipped text", getUnclippedBoundsInRoot(), getBoundsInRoot())
    val results = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
    val layout = results.single()
    val text = layout.layoutInput.text.text
    // Compose reconstructs simple Text at the parent's maximum width for semantics.
    // The edges are paragraph coordinates. The line itself must fit the measured node.
    val nodeWidth = fetchSemanticsNode().boundsInRoot.width
    assertFalse(text, layout.didOverflowHeight)
    assertEquals(text, text.length, layout.getLineEnd(layout.lineCount - 1))
    for (line in 0 until layout.lineCount) {
        assertFalse(text, layout.isLineEllipsized(line))
        val left = layout.getLineLeft(line)
        val right = layout.getLineRight(line)
        val width = right - left
        assertTrue("$text starts at $left", left >= -1f)
        assertTrue("$text ends at $right in ${layout.multiParagraph.width}", right <= layout.multiParagraph.width + 1f)
        assertTrue("$text needs $width px in ${layout.size}", width <= layout.size.width + 1f)
        assertTrue("$text needs $width px in $nodeWidth", width <= nodeWidth + 1f)
    }
    return layout
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
class InkJadeCorrectionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var lang by mutableStateOf(AppLanguage.EN)
    private fun field(tag: String) = rule.onNodeWithTag(tag)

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
            val result = error.readable()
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

    @Config(fontScale = 2f)
    @Test fun stockPresetsTranslateWhileTypedTextAndQuantitySurviveDirectionAndLanguageChanges() {
        val product = SampleCatalog.initialProducts.first().copy(stockCountExact = BigDecimal("18.125"))
        var saved: Pair<Int, String>? = null
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                ProductDetailScreen(TraderUiState(language = lang, selectedProductForDetail = product), {},
                    { _, _, _ -> error("Unexpected price") }, { _, qty, note -> saved = qty to note })
            }
        }
        // Jump directly to the stock card. Animated list prefetch can loop on Robolectric's virtual clock.
        field("product_detail_list").performScrollToIndex(2)
        field("adjust_product_stock_button").performSemanticsAction(SemanticsActions.OnClick)
        val reason = field("stock_reason_input")
        reason.assertTextContains("New stock received")
        rule.runOnIdle { lang = AppLanguage.AR }
        reason.assertTextContains("استلام بضاعة جديدة للمستودع")
        fun chooseDirection(text: String) {
            val chip = rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
            assertEquals(chip.getUnclippedBoundsInRoot(), chip.getBoundsInRoot())
            val label = rule.onNodeWithText(text, useUnmergedTree = true)
            assertEquals(2f, label.readable().layoutInput.density.fontScale, 0f)
            chip.performTouchInput { click() }.assertIsSelected()
        }
        chooseDirection("خصم / تالف (−)")
        reason.assertTextContains("تالف أو منتهي الصلاحية")
        rule.onNodeWithText("تصحيح جرد فعلي (عجز)").performScrollTo().performClick()
        rule.runOnIdle { lang = AppLanguage.EN }
        reason.assertTextContains("Audit count correction (shortage)")
        field("stock_delta_input").performScrollTo().performTextReplacement("٣")
        rule.onNodeWithText("15.125", substring = true).assertExists()
        reason.performScrollTo().performTextReplacement("New stock received")
        chooseDirection("Add Stock (+)")
        rule.runOnIdle { lang = AppLanguage.AR }
        reason.assertTextContains("New stock received")
        field("stock_delta_input").assertTextContains("3")
        field("confirm_stock_adjust_button").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(3 to "New stock received", saved) }
    }

    // The mdpi host lets us sample the painted selection mark independently of the chip's semantics.
    private fun assertMark(chip: SemanticsNodeInteraction, selected: Boolean, capture: String? = null) {
        rule.mainClock.advanceTimeBy(480)
        val node = chip.assertIsDisplayed().fetchSemanticsNode()
        assertEquals(selected, node.config[SemanticsProperties.Selected])
        val bounds = node.boundsInWindow
        val cx = bounds.center.x.roundToInt()
        val cy = bounds.bottom.roundToInt() - 5
        val bitmap = rule.runOnIdle {
            val view = rule.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            val fill = bitmap.getPixel(cx - 16, cy)
            // Include dots alongside the rounded ends as well as descenders above the line.
            if (selected) for (y in cy - 4..cy - 3) for (x in cx - 20..cx + 20) {
                assertEquals("Mark touches the label at ($x, $y)", fill, bitmap.getPixel(x, y))
            }
            for (y in cy - 1..cy + 1) for (x in cx - 8..cx + 8) {
                val pixel = bitmap.getPixel(x, y)
                if (selected) assertTrue("Low-contrast selection at ($x, $y)", ColorUtils.calculateContrast(pixel, fill) >= 3.0)
                else assertEquals("Unexpected selection at ($x, $y)", fill, pixel)
            }
            if (capture != null) System.getenv("TRADER_VISUAL_OUTPUT_DIR")?.let { dir ->
                File(dir).mkdirs()
                File(dir, "$capture.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun everyAvailableInvoiceFilterIsWholeAndSelectableWithoutHorizontalScrollingAtDoubleText() {
        val invoices = SampleCatalog.initialInvoices(SampleCatalog.initialProducts)
        val first = invoices.first()
        val returned = first.copy(id = "returned", invoiceNumber = 800, serverPaymentStatus = "PAID",
            serverPaidExact = BigDecimal.ZERO, serverReturnedExact = first.netTotalExact)
        val controls = InvoiceHistoryControls()
        var dark by mutableStateOf(false)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl, darkTheme = dark) {
                    Surface(color = TraderTheme.palette.canvas) {
                        InvoicesHistoryScreen(TraderUiState(language = lang, invoices = invoices + returned), {}, {}, controls = controls)
                    }
                }
            }
        }
        for (language in AppLanguage.entries) for (night in listOf(false, true)) {
            rule.runOnIdle { lang = language; dark = night }
            for (filter in InvoiceFilter.entries) {
                val chip = field("invoice_filter_${filter.name}")
                chip.assert(!hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)))
                chip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                assertEquals(chip.getUnclippedBoundsInRoot(), chip.getBoundsInRoot())
                val label = rule.onNode(hasText(language.tr(filter.ar, filter.en) + " (", substring = true) and
                    hasAnyAncestor(hasTestTag("invoice_filter_${filter.name}")), useUnmergedTree = true)
                assertEquals(1, label.readable().lineCount)
                val before = chip.getUnclippedBoundsInRoot()
                chip.performTouchInput { click() }.assertIsSelected()
                rule.runOnIdle { assertEquals(filter, controls.filter) }
                chip.performScrollTo()
                assertEquals(before, chip.getBoundsInRoot())
                val theme = if (night) "dark" else "light"
                assertMark(chip, true, "invoice-${language.code}-$theme-320dp-200-${filter.name}")
                for (other in InvoiceFilter.entries - filter) field("invoice_filter_${other.name}").assertIsNotSelected()
            }
        }
    }

    @Test fun selectionIsVisibleInBothThemesWithoutMovingOrReplacingCustomIcons() {
        var dark by mutableStateOf(false)
        var selected by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var expectedIcon = Color.Unspecified
        var actualIcon = Color.Unspecified
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl, darkTheme = dark) {
                    Column(Modifier.padding(16.dp)) {
                        expectedIcon = if (selected) TraderTheme.palette.onSelection else TraderTheme.palette.secondary
                        TraderFilter(selected, { selected = !selected },
                            label = { Text(lang.tr("تصحيح جرد فعلي (زيادة)", "Audit count correction (add)"), Modifier.testTag("reason")) },
                            leadingIcon = {
                                actualIcon = LocalContentColor.current
                                Icon(Icons.Default.Add, null, Modifier.size(16.dp).testTag("add"))
                            },
                            modifier = Modifier.testTag("option"), enabled = enabled)
                    }
                }
            }
        }
        val chip = field("option")
        val label = rule.onNodeWithTag("reason", useUnmergedTree = true)
        val icon = rule.onNodeWithTag("add", useUnmergedTree = true)
        for (language in AppLanguage.entries) for (night in listOf(false, true)) {
            rule.runOnIdle { lang = language; dark = night; selected = false; enabled = true }
            assertMark(chip, false)
            assertEquals(expectedIcon, actualIcon)
            val before = listOf(chip, label, icon).map { it.getUnclippedBoundsInRoot() }
            chip.performTouchInput { click() }
            assertMark(chip, true)
            assertEquals(expectedIcon, actualIcon)
            assertEquals(before, listOf(chip, label, icon).map { it.getBoundsInRoot() })
            label.readable()
            assertTrue(label.getBoundsInRoot().bottom <= chip.getBoundsInRoot().bottom - 8.dp)
            icon.assertIsDisplayed().assertWidthIsAtLeast(16.dp).assertHeightIsAtLeast(16.dp)
            rule.runOnIdle { enabled = false }
            chip.assertIsSelected().assertIsNotEnabled()
            rule.runOnIdle { enabled = true }
            chip.performTouchInput { click() }
            assertMark(chip, false)
        }
    }

    @Config(fontScale = 2f)
    @Test fun narrowChoicePairsRemainFullyReachableAtDoubleText() {
        val pairs = listOf(
            "staff_mfa_chip_totp" to "staff_mfa_chip_recovery",
            "paper_width_58_chip" to "paper_width_80_chip",
            "purchase_bill_mode_structured" to "purchase_bill_mode_financial"
        )
        var screen by mutableIntStateOf(0)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(isRtl = lang.isRtl) {
                    key(lang, screen) {
                        var mode by remember { mutableStateOf(MfaMode.TOTP) }
                        var paper by remember { mutableIntStateOf(58) }
                        when (screen) {
                            0 -> StaffMfaScreen(StaffWorkspaceUiState(language = lang, mfaMode = mode),
                                { _, _ -> error("No login") }, { mode = it }, {})
                            1 -> BluetoothPrinterModalSheet(TraderUiState(language = lang, receiptPaperWidthMm = paper),
                                {}, {}, {}, {}, { paper = it }, { error("No print") })
                            else -> ReceivePurchaseBillDialog(TraderUiState(language = lang, suppliers = SampleCatalog.initialSuppliers), {})
                        }
                    }
                }
            }
        }
        for (language in AppLanguage.entries) for ((index, pair) in pairs.withIndex()) {
            rule.runOnIdle { lang = language; screen = index }
            field(pair.first).assertIsSelected()
            for (tag in listOf(pair.second, pair.first)) {
                val chip = field(tag).performScrollTo().assertIsDisplayed()
                assertEquals(tag, chip.getUnclippedBoundsInRoot(), chip.getBoundsInRoot())
                chip.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
                val label = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and
                    hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                assertEquals(tag, 2f, label.readable().layoutInput.density.fontScale, 0f)
                chip.performTouchInput { click() }.assertIsSelected()
            }
        }
    }

    @Test fun stockPreviewShowsOnlyRecordedPricesAndExplainsItsLimit() {
        val products = SampleCatalog.initialProducts
        val pack = products.single { it.id == "p_zaatar_jenin" }
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                ProductsCatalogScreen(TraderUiState(language = lang, products = products), {}, {}, {})
            }
        }
        field("catalog_tools").performClick()
        field("open_stock_transfer_preview_button").performClick()
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            rule.onNodeWithText(language.tr("أول 4 من 6", "first 4 of 6"), substring = true).assertExists()
            rule.onNodeWithText("\u2068ثلاجة الألبان المركزية \u2066#1\u2069\u2069", substring = true).assertExists()
            val unit = pack.unit(language)
            rule.onNodeWithText("16.50\u00A0₪\u2069 / $unit", substring = true)
                .performScrollTo().assertIsDisplayed().assertTextContains(pack.name(language), substring = true)
            val tub = products.single { it.id == "p_nabulsi_cheese" }
            val row = rule.onNodeWithText("32.00\u00A0₪\u2069 / ${tub.unit(language)}", substring = true)
            row.performScrollTo().assertIsDisplayed().assertTextContains(tub.name(language), substring = true)
            rule.onNodeWithText("0.250", substring = true).assertDoesNotExist()
            rule.onNodeWithText("4.13", substring = true).assertDoesNotExist()
        }
    }

    @Config(fontScale = 2f)
    @Test fun productEditorShowsTheFullExpiryDateAndLabelAtDoubleText() {
        val product = SampleCatalog.initialProducts.first()
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                ProductEditorDialog(product, lang, onDismiss = {},
                    onConfirmSave = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> error("No save") })
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            field("product_editor_expiry_input").performScrollTo().assertIsDisplayed()
                .assertTextContains(requireNotNull(product.expiryDate))
            val label = rule.onNodeWithText(language.tr("تاريخ الصلاحية", "Expiry Date"), useUnmergedTree = true)
            label.readable()
        }
    }

    @Test fun purchaseReturnExplainsTheSupplierCreditAndStockEffectInBothLanguages() {
        val supplier = SampleCatalog.initialSuppliers.first()
        rule.setContent { SmallTraderTheme(isRtl = lang.isRtl) { PurchaseReturnPreviewDialog(supplier, lang, {}) } }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            val effect = rule.onNodeWithText(supplier.name(language), substring = true)
            effect.assertTextContains(language.tr("تخرج البضاعة من المخزون", "removes the goods from stock"), substring = true)
                .assertTextContains(language.tr("يقلّ المبلغ المستحق", "reduces what we owe"), substring = true)
                .assertTextContains(language.tr("رصيدًا لنا لدى المورد", "our credit with the supplier"), substring = true)
            rule.onNodeWithText(language.tr("للمعاينة فقط", "Preview only"), substring = true).assertExists()
        }
    }

    @Test fun demoStatementExplainsEqualChargesAndPaymentsWithoutChangingTheRecordedBalance() {
        val vm = TraderViewModel(OfflineDemoTraderRepository())
        val state = vm.uiState.value
        val tx = state.customerTransactions.single { it.invoiceNumber == 1042 }
        val customer = state.customers.single { it.id == tx.customerId }
        assertEquals(0, tx.debitExact.compareTo(tx.creditExact))
        assertEquals(0, requireNotNull(tx.runningBalanceExact).compareTo(requireNotNull(customer.balanceExact)))
        for (language in AppLanguage.entries) {
            if (vm.uiState.value.language != language) vm.toggleLanguage()
            val line = vm.formatCustomerStatementText(customer).lineSequence().single { it.contains("#INV-1042") }
            assertTrue(line, line.contains("+\u206685.00 ₪\u2069 / -\u206685.00 ₪\u2069"))
            assertTrue(line, line.contains(language.tr("دون تغيير في الرصيد", "balance unchanged")))
            assertTrue(line, line.endsWith("\u2066185.00 ₪\u2069"))
        }
    }

    @Test fun heldDraftKeepsTheDateBeforeTheTimeInEitherDirection() {
        val timestamp = "2026-12-30 00:38"
        val draft = SaleDraft("draft", "TEST-01", "TEST-01", timestamp, listOf(BasketItem(SampleCatalog.initialProducts.first(), 1)))
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                InvoiceReviewScreen(TraderUiState(language = lang, savedDrafts = listOf(draft)), {}, {}, {}, {}, {}, {}, {}, {}, {},
                    onResumeDraft = { error("No resume") })
            }
        }
        for (language in AppLanguage.entries) {
            rule.runOnIdle { lang = language }
            val node = rule.onNodeWithText("\u2066$timestamp\u2069", substring = true, useUnmergedTree = true)
            val result = node.performScrollTo().assertIsDisplayed().readable()
            val start = result.layoutInput.text.text.indexOf(timestamp)
            val time = start + timestamp.indexOf("00:38")
            if (result.getLineForOffset(start) == result.getLineForOffset(time)) {
                assertTrue(result.getBoundingBox(start).left < result.getBoundingBox(time).left)
            } else assertTrue(result.getLineForOffset(start) < result.getLineForOffset(time))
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
        val result = node.readable()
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
            assertEquals(1, available.readable().lineCount)
            rule.onNodeWithText("0.00\u00A0₪", substring = true, useUnmergedTree = true).assertExists()
        }
    }
}

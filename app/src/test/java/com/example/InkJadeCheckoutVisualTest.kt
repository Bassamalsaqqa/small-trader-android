package com.example

import androidx.compose.ui.platform.testTag
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import com.example.ui.components.TraderDialog
import com.example.ui.screens.partyReference
import com.example.viewmodel.quantityWithUnitLabel
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.example.model.*
import com.example.ui.screens.CashPaymentScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.PartialSaleReview
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.partialSaleReview
import com.example.viewmodel.partialExceedsLimit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class InkJadeCheckoutVisualTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun line(code: String, ar: String, en: String, price: String, qty: Int) = BasketItem(
        Product(
            id = code, sku = code, nameAr = ar, nameEn = en, category = ProductCategory.ALL,
            barcode = "", priceExact = BigDecimal(price), unitAr = "قطعة", unitEn = "piece",
            stockCount = 0, accentHex = 0xFF006B57L, isStockTracked = false,
            saleCurrencyMinorUnits = 2, taxRateExact = BigDecimal.ZERO
        ), qty
    )

    private fun sale(lang: AppLanguage): TraderUiState {
        val party = Customer(
            id = "01JCV8X9M2NQW3TYZ4R5S67892", nameAr = "مكتبة الندى", nameEn = "Al Nada Books",
            code = "C-200", balanceExact = BigDecimal.ZERO, isDetailLoaded = true
        )
        val base = TraderUiState(language = lang)
        return base.copy(
            businessInfo = base.businessInfo.copy(defaultCurrency = "ILS", defaultCurrencyMinorUnits = 2),
            currentSession = base.currentSession.copy(isDemoSession = false, permissions = setOf(
                "sales.invoice.create", "sales.invoice.post", "money.receipt.create",
                "money.receipt.allocate", "customers.view"
            )),
            customers = listOf(party), selectedCustomerId = party.id, cashInputText = "100.00",
            basket = listOf(
                line("ST-301", "ورق تصوير A4", "A4 copy paper", "25.00", 4),
                line("ST-302", "دفتر جامعي", "College notebook", "12.00", 3),
                line("ST-303", "علبة أقلام حبر", "Box of pens", "18.00", 2)
            )
        )
    }

    private fun capture(name: String, dialog: Boolean = false) {
        rule.mainClock.advanceTimeBy(350)
        rule.waitForIdle()
        val bitmap = rule.runOnIdle {
            val window = if (dialog) requireNotNull(requireNotNull(ShadowDialog.getLatestDialog()).window)
                else rule.activity.window
            val view = window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it))
            }
        }
        try {
            val dir = File(System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: "build/native-renders")
            dir.mkdirs()
            val file = File(dir, "jade-$name.png")
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            assertTrue(file.absolutePath, file.length() > 1000)
            println("EVIDENCE_RENDER: $file ${bitmap.width}x${bitmap.height} API35")
        } finally {
            bitmap.recycle()
        }
    }

    private fun inspect(node: SemanticsNodeInteraction, amount: String) {
        val token = "\u2066$amount ₪\u2069"
        node.assertIsDisplayed().assertTextContains(token, substring = true)
        assertEquals(amount, node.getUnclippedBoundsInRoot(), node.getBoundsInRoot())
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        // An intrinsically measured Row can report paragraph overflow for a shorter
        // child. Check the actual laid-out lines and every glyph, including currency.
        assertFalse(amount, layout.didOverflowHeight)
        for (i in 0 until layout.lineCount) {
            assertFalse(amount, layout.isLineEllipsized(i))
            assertTrue("$amount starts outside line $i", layout.getLineLeft(i) >= -1f)
            assertTrue("$amount ends outside line $i", layout.getLineRight(i) <= layout.size.width + 1f)
        }
        val start = layout.layoutInput.text.text.indexOf(token)
        assertTrue(amount, start >= 0)
        val row = layout.getLineForOffset(start + 1)
        assertFalse(amount, layout.isLineEllipsized(row))
        for (offset in start + 1..start + token.length - 2) {
            assertEquals(amount, row, layout.getLineForOffset(offset))
            if (layout.layoutInput.text.text[offset] == ' ') continue
            val box = layout.getBoundingBox(offset)
            assertTrue("$amount $box", box.width > 0f && box.left >= -1f &&
                box.right <= layout.size.width + 1f && box.top >= -1f && box.bottom <= layout.size.height + 1f)
        }
    }

    private fun exercise(lang: AppLanguage, dark: Boolean, width: Int) {
        val normal = sale(lang)
        val large = normal.copy(basket = listOf(line("ST-901", "صنف", "Item", "12345.67", 1)), cashInputText = "")
        assertEquals(0, normal.calculatedDiscountExact.signum())
        assertEquals(0, normal.basketNetTotalExact.compareTo(BigDecimal("172.00")))
        val review = requireNotNull(normal.partialSaleReview())
        assertEquals(0, review.cash.compareTo(BigDecimal("100.00")))
        assertEquals(0, review.due.compareTo(BigDecimal("72.00")))
        assertNull(normal.copy(isNetworkOffline = true).partialSaleReview())
        val frame = mutableStateOf(1f to false)
        val inset = mutableStateOf(0.dp)
        val changed = mutableStateOf<TraderUiState?>(null)
        val submitted = mutableListOf<PartialSaleReview>()
        rule.setContent {
            val (scale, stress) = frame.value
            key(scale, stress) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    SmallTraderTheme(darkTheme = dark, isRtl = lang.isRtl) {
                        Surface(Modifier.fillMaxSize().padding(bottom = inset.value)) {
                            val current = changed.value ?: if (stress) large else normal
                            CashPaymentScreen(
                                current, onSetExactAmount = { changed.value = current.copy(cashInputText = "12345.67") },
                                onUpdateCashText = { changed.value = current.copy(cashInputText = it) },
                                onAssignCustomer = { changed.value = current.copy(selectedCustomerId = it?.id) },
                                onSelectDenomination = {},
                                onCompleteSale = { error("Unexpected full sale") },
                                onCompletePartialSale = { submitted.add(it) }
                            )
                        }
                    }
                }
            }
        }
        for (scale in listOf(1f, 1.5f, 2f)) {
            val name = "${lang.code}-${if (dark) "dark" else "light"}-${width}dp-${(scale * 100).toInt()}"
            rule.runOnIdle { frame.value = scale to false }
            val total = rule.onNodeWithTag("payment_total_due_text", useUnmergedTree = true)
            total.assertIsDisplayed()
            capture("$name-total")
            inspect(total, "172.00")
            fun checkReview() {
                val button = rule.onNodeWithTag("review_partial_payment")
                    .assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
                assertEquals(button.getUnclippedBoundsInRoot(), button.getBoundsInRoot())
                val status = rule.onNodeWithTag("partial_payment_status").assertIsDisplayed()
                    .assertTextContains("72.00\u00A0₪", substring = true)
                val layouts = mutableListOf<TextLayoutResult>()
                status.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                val layout = layouts.single()
                val start = layout.layoutInput.text.text.indexOf("72.00")
                assertEquals(layout.getLineForOffset(start), layout.getLineForOffset(start + 6))
                rule.onNodeWithTag("complete_sale_button").assertDoesNotExist()
            }
            checkReview()
            val tender = rule.onNodeWithTag("cash_tender_input")
            tender.performScrollTo().performClick().assertIsFocused()
            checkReview()
            rule.runOnIdle { inset.value = 320.dp }
            tender.assertIsFocused().assertIsDisplayed()
            checkReview()
            capture("$name-resized")
            rule.onNodeWithTag("recover_exact_cash_button").assertDoesNotExist()
            rule.onNodeWithTag("review_partial_payment").performClick()
            rule.onNodeWithTag("confirm_partial_payment").assertIsDisplayed()
            rule.onNodeWithText(lang.tr("إلغاء", "Cancel")).performClick()
            rule.runOnIdle { inset.value = 0.dp }
            checkReview()
            val button = rule.onNodeWithTag("review_partial_payment")
            if (scale == 2f) {
                for (stale in listOf(normal.copy(cashInputText = "101"), normal.copy(isActionBusy = true),
                    normal.copy(isSubmittingSale = true),
                    normal.copy(customers = listOf(normal.customers.single().copy(creditLimitExact = BigDecimal("71")))),
                    normal.copy(selectedCustomerId = null))) {
                    button.performClick()
                    rule.onNodeWithTag("confirm_partial_payment").assertIsDisplayed()
                    rule.runOnIdle { changed.value = stale }
                    rule.onNodeWithTag("confirm_partial_payment").assertDoesNotExist()
                    rule.onNodeWithText(lang.tr("استلم كامل المبلغ", "Collect full amount"), substring = true).assertDoesNotExist()
                    if (stale.isActionBusy || stale.isSubmittingSale) {
                        button.assertIsDisplayed().assertIsNotEnabled()
                        rule.onNodeWithTag("payment_mode_credit_tab").assertIsNotEnabled()
                        rule.onNodeWithTag("convert_to_credit_sale_button").assertDoesNotExist()
                        capture(if (stale.isSubmittingSale) "$name-submitting" else "$name-busy")
                    }
                    if (stale.selectedCustomerId == null) {
                        rule.onNodeWithTag("partial_payment_choose_customer").assertIsDisplayed().assertIsEnabled().performClick()
                        rule.onNodeWithTag("customer_option_${normal.customers.single().id}").performScrollTo().performClick()
                        checkReview()
                    } else if (stale.partialExceedsLimit) {
                        rule.onNodeWithText(lang.tr("سيتجاوز الدين مبلغ التنبيه", "Above debt alert"), substring = true).assertIsDisplayed()
                        capture("$name-alert")
                        button.assertIsDisplayed().assertIsEnabled()
                    }
                    rule.runOnIdle { changed.value = null }
                    checkReview()
                }
            }
            button.performClick()
            val confirm = rule.onNodeWithTag("confirm_partial_payment").assertIsDisplayed().assertIsEnabled()
            confirm.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            assertEquals(confirm.getUnclippedBoundsInRoot(), confirm.getBoundsInRoot())
            // The three amounts and the confirmation must be visible together on opening.
            capture("$name-partial", dialog = true)
            for (caption in listOf(review.customer.name(lang), "\u2066C-200\u2069", lang.tr("إجمالي الفاتورة:", "Invoice total:"),
                lang.tr("المقبوض نقداً:", "Cash received:"), lang.tr("المتبقي على حساب الزبون:", "Balance due on account:"))) {
                rule.onNode(hasAnyAncestor(isDialog()) and hasText(caption), useUnmergedTree = true).readable()
            }
            for (amount in listOf("172.00", "100.00", "72.00")) {
                val label = rule.onNode(hasAnyAncestor(isDialog()) and
                    hasText("\u2066$amount ₪\u2069", substring = true), useUnmergedTree = true)
                inspect(label, amount)
            }
            assertTrue(submitted.isEmpty())
            confirm.performClick()
            rule.runOnIdle {
                assertEquals(listOf(review), submitted)
                submitted.clear()
                frame.value = scale to true
            }
            capture("$name-large")
            inspect(total, "12,345.67")
            val input = rule.onNodeWithTag("cash_tender_input")
            input.performScrollTo().assertIsDisplayed().assertTextContains("", substring = false)
            rule.onNodeWithText(lang.tr("أدخل المبلغ", "Enter amount"), useUnmergedTree = true).assertIsDisplayed()
            rule.onNodeWithTag("cash_exact_button").performScrollTo().performClick()
            input.assertTextContains("12345.67")
            rule.onNodeWithTag("keypad_btn_C").performScrollTo().performClick()
            input.assertTextContains("", substring = false).performTextInput("100")
            rule.onNodeWithTag("review_partial_payment").assertIsDisplayed().assertIsEnabled()
            rule.runOnIdle { changed.value = null }
        }
    }

    @Test @Config(qualifiers = "ar-rEG-w320dp-h720dp-mdpi")
    fun ar320Dark() = exercise(AppLanguage.AR, true, 320)

    @Test @Config(qualifiers = "en-rUS-w320dp-h720dp-mdpi")
    fun en320Light() = exercise(AppLanguage.EN, false, 320)

    @Test @Config(qualifiers = "ar-rEG-w360dp-h800dp-mdpi")
    fun ar360Light() = exercise(AppLanguage.AR, false, 360)

    @Test @Config(qualifiers = "ar-rEG-w360dp-h800dp-mdpi")
    fun ar360Dark() = exercise(AppLanguage.AR, true, 360)

    @Test @Config(qualifiers = "ar-rEG-w800dp-h1280dp-mdpi")
    fun ar800Light() = exercise(AppLanguage.AR, false, 800)

    @Test @Config(qualifiers = "ar-rEG-w800dp-h1280dp-mdpi")
    fun ar800Dark() = exercise(AppLanguage.AR, true, 800)

    @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
    fun en360Light() = exercise(AppLanguage.EN, false, 360)

    @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-mdpi")
    fun en360Dark() = exercise(AppLanguage.EN, true, 360)

    @Test @Config(qualifiers = "en-rUS-w800dp-h1280dp-mdpi")
    fun en800Light() = exercise(AppLanguage.EN, false, 800)

    @Test @Config(qualifiers = "en-rUS-w800dp-h1280dp-mdpi")
    fun en800Dark() = exercise(AppLanguage.EN, true, 800)

    @Test fun demoReferencesKeepTheirPrefixWithoutExpandingLiveIdentifiers() {
        assertEquals("\u2066#cust_01\u2069", partyReference("cust_01", null, demo = true))
        assertEquals("\u2066#123456\u2069", partyReference("private-123456", null))
        assertEquals("\u2066C02\u2069", partyReference("cust_01", "C02", demo = true))
        assertEquals("2 × 1L Bottle", quantityWithUnitLabel(BigDecimal("2.00"), "1L Bottle"))
        assertEquals("2 × زجاجة 1 لتر", quantityWithUnitLabel(BigDecimal("2.00"), "زجاجة 1 لتر"))
        assertEquals("0.5 × كيس ٥٠٠ غم", quantityWithUnitLabel(BigDecimal("0.50"), "كيس ٥٠٠ غم"))
        assertEquals("2.75 kg", quantityWithUnitLabel(BigDecimal("2.75"), "kg"))
    }

    @Test
    @Config(sdk = [35], qualifiers = "w640dp-h320dp-land-mdpi")
    fun shortDialogActionsAreReachableAtDoubleScale() {
        val clicks = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                SmallTraderTheme(darkTheme = false, isRtl = false) {
                    TraderDialog(
                        onDismissRequest = {},
                        title = { Text("Review changes") },
                        text = { Text("Check the details") },
                        dismissButton = {
                            TextButton({ clicks.add("cancel") }, Modifier.fillMaxWidth().testTag("cancel")) { Text("Discard changes") }
                        },
                        confirmButton = {
                            TextButton({ clicks.add("confirm") }, Modifier.fillMaxWidth().testTag("confirm")) { Text("Save changes") }
                        }
                    )
                }
            }
        }
        val last = rule.onNodeWithTag("confirm")
        assertNotEquals(last.getUnclippedBoundsInRoot(), last.getBoundsInRoot())
        for (action in listOf("cancel", "confirm")) {
            val button = rule.onNodeWithTag(action).performScrollTo().assertIsDisplayed()
            assertEquals(button.getUnclippedBoundsInRoot(), button.getBoundsInRoot())
            capture("dialog-compact-200-$action", dialog = true)
            button.performClick()
        }
        rule.runOnIdle { assertEquals(listOf("cancel", "confirm"), clicks) }
    }
}

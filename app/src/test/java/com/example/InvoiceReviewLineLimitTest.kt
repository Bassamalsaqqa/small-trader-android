package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.OfflineDemoTraderRepository
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.TraderScreen
import com.example.ui.screens.InvoiceReviewScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ScopedProductAvailability
import com.example.viewmodel.TraderViewModel
import java.io.File
import java.math.BigDecimal
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h1050dp-port-mdpi")
class InvoiceReviewLineLimitTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun english() = verifyLimits(AppLanguage.EN)
    @Test fun arabic() = verifyLimits(AppLanguage.AR)

    private fun verifyLimits(lang: AppLanguage) {
        val demo = TraderViewModel(OfflineDemoTraderRepository(), lang).uiState.value
        val warehouse = requireNotNull(demo.activeWarehouseScope).copy(isDemoSession = false)
        val loose = demo.products.first().copy(
            id = "grain", productUnitId = "kg", nameEn = "Rice", nameAr = "أرز",
            unitEn = "KG", unitAr = "كغم", conversionToBaseExact = BigDecimal.ONE,
            isStockTracked = true, stockCountExact = BigDecimal.TEN, priceExact = BigDecimal("10.00")
        )
        val box = loose.copy(
            productUnitId = "box", unitEn = "Box", unitAr = "علبة",
            conversionToBaseExact = BigDecimal("6"), priceExact = BigDecimal("54.00")
        )
        // Both lines share twelve base units in this warehouse. Product snapshots still show ten.
        val state = demo.copy(
            currentScreen = TraderScreen.INVOICE_REVIEW,
            currentSession = demo.currentSession.copy(isDemoSession = false),
            activeWarehouseScope = warehouse,
            warehouseAvailabilityScope = warehouse,
            warehouseAvailabilityByProduct = mapOf(loose.id to ScopedProductAvailability(true, BigDecimal("12"))),
            products = listOf(loose),
            basket = listOf(
                BasketItem(box, BigDecimal.ONE, lineId = "box"),
                BasketItem(loose, BigDecimal("6"), lineId = "loose")
            )
        )
        rule.setContent {
            SmallTraderTheme(isRtl = lang.isRtl) {
                InvoiceReviewScreen(
                    state = state, onAddMoreItems = {}, onIncrementProduct = {}, onDecrementProduct = {},
                    onRemoveProduct = {}, onSelectDiscountPreset = {}, onUpdateCustomDiscount = {},
                    onUpdateCustomerNote = {}, onAssignCustomer = {}, onProceedToCashPayment = {},
                    onIncrementLine = { error("No remaining stock") },
                    onUpdateLineQuantity = { _, _ -> error("Over-limit change accepted") }
                )
            }
        }
        rule.waitForIdle()
        capture(lang)

        fun verifyLine(id: String, limit: String, excessive: String) {
            rule.onNode(hasScrollToKeyAction()).performScrollToKey(id)
            rule.onNodeWithTag("inc_line_$id").assertIsDisplayed().assertIsNotEnabled()
            rule.onNodeWithText(
                lang.tr("الحد الأقصى لهذا السطر ($limit)", "Maximum for this line ($limit)"),
                useUnmergedTree = true
            ).readable()
            rule.onNodeWithTag("qty_line_$id").performClick()
            rule.onNodeWithText(
                lang.tr("المتاح لهذا السطر: $limit", "Available for line: $limit"),
                useUnmergedTree = true
            ).readable()
            rule.onNodeWithTag("edit_line_quantity_input").performTextReplacement(excessive)
            rule.onNodeWithTag("confirm_line_quantity_button").performClick()
            rule.onNodeWithTag("edit_line_quantity_error").assertIsDisplayed()
                .assertTextContains(lang.tr("الكمية تتجاوز المتاح ($limit)", "Quantity exceeds available ($limit)"))
            rule.onNodeWithTag("cancel_line_quantity_button").performClick()
        }
        verifyLine("box", lang.tr("1 علبة", "1 Box"), "2")
        verifyLine("loose", lang.tr("6 كغم", "6 KG"), "6.001")
    }

    private fun capture(lang: AppLanguage) {
        val output = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return
        val bitmap = rule.runOnIdle {
            val view = rule.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            File(output).mkdirs()
            File(output, "review-mixed-limit-$lang.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }
}

package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.OfflineDemoTraderRepository
import com.example.model.*
import com.example.ui.screens.NewSaleScreen
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.ScopedProductAvailability
import com.example.viewmodel.TraderViewModel
import java.io.File
import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h1000dp-port-mdpi")
class SaleStockNoticeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String) {
        val output = System.getenv("TRADER_VISUAL_OUTPUT_DIR") ?: return
        val bitmap = rule.runOnIdle {
            val view=rule.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            File(output).mkdirs()
            File(output,"$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
    }

    @Test fun phone() = messages(false)
    @Test @Config(qualifiers = "w960dp-h900dp-land-mdpi")
    fun tablet() = messages(true)

    private fun messages(wide: Boolean) {
        val demo = TraderViewModel(OfflineDemoTraderRepository(), AppLanguage.EN).uiState.value
        val seed = demo.products.first().copy(id="grain", productUnitId="kg", nameEn="Rice", nameAr="أرز",
            isStockTracked=true, unitEn="KG", unitAr="كغم", conversionToBaseExact=BigDecimal.ONE,
            stockCountExact=BigDecimal("1.25"), priceExact=BigDecimal("10.00"))
        var lang by mutableStateOf(AppLanguage.EN)
        var product by mutableStateOf(seed)
        var basket by mutableStateOf(listOf(BasketItem(seed,BigDecimal("0.75"),lineId="one")))
        var scoped by mutableStateOf<BigDecimal?>(null)
        val warehouse = requireNotNull(demo.activeWarehouseScope).copy(isDemoSession = false)
        rule.setContent {
            val plain = demo.copy(language = lang, products = listOf(product), basket = basket)
            val state = scoped?.let {
                plain.copy(
                    currentSession = plain.currentSession.copy(isDemoSession = false),
                    warehouseAvailabilityScope = warehouse,
                    activeWarehouseScope = warehouse,
                    warehouseAvailabilityByProduct = mapOf(product.id to ScopedProductAvailability(true, it))
                )
            } ?: plain
            SmallTraderTheme(isRtl=lang.isRtl) {
                NewSaleScreen(state, {}, {}, { error("Unexpected add") }, {}, {}, {}, {}, {}, {})
            }
        }
        fun field(tag:String) = rule.onNodeWithTag(tag,useUnmergedTree=true)
        val catalog = hasAnyAncestor(hasTestTag("product_catalog_list"))
        fun text(value:String, inCatalog:Boolean) {
            rule.onNode(hasText(value) and if(inCatalog) catalog else !catalog, useUnmergedTree=true).readable()
        }
        val toggle=field("toggle_basket_drawer_button")
        val inc=field("inc_product_grain")
        val step=field("basket_inc_grain")
        val screen=if (wide) "wide" else "phone"
        for (locale in AppLanguage.entries) {
            rule.runOnIdle {
                lang=locale
                product=seed
                basket=listOf(BasketItem(seed,BigDecimal("0.75"),lineId="one"))
            }
            text(lang.tr("متبقي 0.5","Only 0.5 left"),true)
            inc.assertIsNotEnabled().assertIsDisplayed()
            if (!wide) toggle.performClick()
            text(lang.tr("متبقي 0.5 كغم","Only 0.5 KG left"),false)
            step.assertIsNotEnabled().assertIsDisplayed()
            capture("stock-$screen-$lang-fraction")
            rule.runOnIdle { basket=listOf(basket.single().copy(quantity=BigDecimal("1.25"))) }
            text(lang.tr("الحد الأقصى (1.25 كغم)","Max stock (1.25 KG)"),false)
            step.assertIsNotEnabled()
            if (!wide) toggle.performClick()
            text(lang.tr("الحد الأقصى (1.25)","Max (1.25)"),true)
            rule.runOnIdle { basket=listOf(basket.single().copy(quantity=BigDecimal("0.25"))) }
            text(lang.tr("متبقي 1","Only 1 left"),true)
            inc.assertIsEnabled()
            rule.runOnIdle { basket=listOf(basket.single().copy(quantity=BigDecimal("1.250001"))) }
            text(lang.tr("يتجاوز المتاح (1.25)","Exceeds available (1.25)"),true)
            inc.assertIsNotEnabled()
            val box=seed.copy(unitAr="علبة",unitEn="Box",productUnitId="box",stockCountExact=BigDecimal.TEN,
                conversionToBaseExact=BigDecimal("6"))
            rule.runOnIdle {
                product=box
                basket=listOf(BasketItem(box,BigDecimal.ONE,lineId="one"))
            }
            text(lang.tr("الحد الأقصى (1)","Max (1)"),true)
            inc.assertIsNotEnabled()
            if (!wide) toggle.performClick()
            text(lang.tr("الحد الأقصى (1 علبة)","Max stock (1 Box)"),false)
            step.assertIsNotEnabled()
            capture("stock-$screen-$lang-pack")
            if (!wide) toggle.performClick()
            rule.runOnIdle {
                product=seed.copy(stockCountExact=BigDecimal.TEN)
                basket=basket+BasketItem(product,BigDecimal("3.625"),lineId="two")
            }
            text(lang.tr("متبقي 0.375","Only 0.375 left"),true)
            inc.assertIsNotEnabled()
            capture("stock-$screen-$lang-mixed")
            // A retained warehouse quantity overrides both 10-unit product snapshots.
            rule.runOnIdle {
                scoped = BigDecimal("12")
                basket = listOf(basket.first(), basket.last().copy(quantity = BigDecimal("6")))
            }
            inc.assertIsNotEnabled()
            if (!wide) toggle.performClick()
            fun limits(over: Boolean) {
                val boxLimit = if (over) lang.tr("يتجاوز المتاح (0 علبة)", "Exceeds available (0 Box)")
                    else lang.tr("الحد الأقصى (1 علبة)", "Max stock (1 Box)")
                val looseLimit = if (over) lang.tr("يتجاوز المتاح (6 كغم)", "Exceeds available (6 KG)")
                    else lang.tr("الحد الأقصى (6 كغم)", "Max stock (6 KG)")
                text(boxLimit, false)
                text(looseLimit, false)
                field("basket_inc_one").assertIsDisplayed().assertIsNotEnabled()
                field("basket_inc_two").assertIsDisplayed().assertIsNotEnabled()
            }
            limits(false)
            capture("stock-$screen-$lang-mixed-limits")
            rule.runOnIdle {
                basket = listOf(basket.first(), basket.last().copy(quantity = BigDecimal("6.001")))
            }
            limits(true)
            capture("stock-$screen-$lang-mixed-excess")
            rule.runOnIdle {
                scoped = BigDecimal.ZERO
                basket = listOf(basket.last())
            }
            step.assertIsDisplayed().assertIsNotEnabled()
            text(lang.tr("غير متوفر بالمخزون (0 كغم)", "Out of stock (0 KG)"), false)
            if (!wide) toggle.performClick()
            text(lang.tr("نفد", "Out"), true)
            inc.assertIsNotEnabled()
            capture("stock-$screen-$lang-scoped-zero")
            rule.runOnIdle {
                scoped = null
                product=product.copy(isStockTracked=false,stockCountExact=BigDecimal.ZERO)
                basket=listOf(BasketItem(product,BigDecimal("2"),lineId="one"))
            }
            inc.assertIsEnabled()
            rule.onNode(hasText(lang.tr("نفد","Out")) and catalog,useUnmergedTree=true).assertDoesNotExist()
            rule.runOnIdle {
                product=box.copy(stockCountExact=BigDecimal("5.999"))
                basket=emptyList()
            }
            text(lang.tr("المتاح أقل من عبوة واحدة","Less than 1 package available"),true)
            field("add_product_grain").assertIsNotEnabled()
        }
    }
}

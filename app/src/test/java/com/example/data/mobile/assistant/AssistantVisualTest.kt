package com.example.data.mobile.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.mobile.contract.StrictJsonParser
import com.example.model.AppLanguage
import com.example.ui.assistant.AssistantScreen
import com.example.ui.assistant.Workspace
import com.example.ui.theme.SmallTraderTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule as TestRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class AssistantVisualTest {
    @get:TestRule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun compact() = exercise(320, 2f)

    @Test @Config(qualifiers = "w393dp-h852dp-mdpi")
    fun phone() = exercise(393, 1f)

    @Test @Config(qualifiers = "w640dp-h320dp-land-mdpi")
    fun landscape() = exercise(640, 1.5f)

    @Test @Config(qualifiers = "w840dp-h1050dp-mdpi")
    fun tablet() = exercise(840, 1.5f)

    @Test @Config(qualifiers = "w1440dp-h900dp-land-mdpi")
    fun wide() = exercise(1440, 1f)

    private fun exercise(width: Int, scale: Float) {
        val sale = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json"))
        val other = StrictJsonParser.parseObject(contractFile("v1/examples/other.json"))
        val profiles = profileExample("capabilities")
        val screens = linkedMapOf(
            "home" to Workspace(actions = listOf("sale.cash.partial", "record.balance"), profiles = profiles),
            "balance" to Workspace(card = other.obj("balance")),
            "choice" to Workspace(card = other.obj("choice")),
            "prior" to Workspace(card = sale.obj("prior")),
            "review" to Workspace(card = sale.obj("revised")),
            "expired" to Workspace(card = sale.obj("revised"), stale = true, error = "STALE_REVIEW"),
            "unknown" to Workspace(pending = true),
            "absence" to Workspace(card = sale.obj("absent"), pending = true, retryReview = sale.obj("revised")),
            "receipt" to Workspace(card = sale.obj("receipt"), pending = true),
            "collection-reversed" to Workspace(card = sale.obj("receipt"), pending = true, documentStatus = DocumentStatus.Reversed),
            "continue" to Workspace(card = profileExample("workspace"), profiles = profiles),
            "audio" to Workspace(card = profileExample("media/review")),
            "report" to Workspace(card = profileExample("ask"))
        )
        for (i in 0..3) {
            val review = workExample("prepare", i)
            screens["work-$i"] = Workspace(card = review, form = review.formForTest())
            screens["document-$i"] = Workspace(card = workExample("confirm", i), pending = true, pendingWork = review.moneyAction())
        }
        screens["reversed"] = screens.getValue("document-0").copy(documentStatus = DocumentStatus.Reversed)
        val selected = mutableStateOf("home")
        val language = mutableStateOf(AppLanguage.EN)
        val night = mutableStateOf(false)
        val output = System.getenv("TRADER_VISUAL_OUTPUT_DIR")?.let { File(it, "assistant").apply { mkdirs() } }
        compose.setContent {
            val lang = language.value
            key(selected.value, lang, night.value) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                    SmallTraderTheme(darkTheme = night.value, isRtl = lang.isRtl) {
                        Surface(Modifier.fillMaxSize()) {
                            AssistantScreen(lang, lang.tr("مكتبة الساحة", "Square Books"), lang.tr("موظف التجربة", "Test operator"),
                                screens.getValue(selected.value), { error("Unexpected submission") }, close = {})
                        }
                    }
                }
            }
        }
        for (lang in listOf(AppLanguage.EN, AppLanguage.AR)) {
            val themes = if (output == null) listOf(lang.isRtl) else listOf(false, true)
            for (dark in themes) for (name in screens.keys) {
                compose.runOnIdle { language.value = lang; night.value = dark; selected.value = name }
                compose.waitForIdle()
                val approval = compose.onNodeWithText(lang.tr("اعتماد البيع", "Approve sale"), substring = true)
                val prefix = "assistant-$width-${(scale * 100).toInt()}-${lang.code}-${if (dark) "dark" else "light"}-$name"
                if (output != null) capture(File(output, "$prefix.png"))
                if (name in listOf("prior", "review")) {
                    if (scale > 1.3f) approval.performScrollTo()
                    approval.assertIsDisplayed().assertIsEnabled()
                    assertEquals(approval.getUnclippedBoundsInRoot(), approval.getBoundsInRoot())
                    approval.assertHeightIsAtLeast(48.dp)
                    if (output != null && scale > 1.3f) capture(File(output, "$prefix-approval.png"))
                } else approval.assertDoesNotExist()
                if (name.startsWith("document-") || name == "reversed") {
                    compose.onNodeWithText(lang.tr("وقت الترحيل الأصلي", "Originally posted at"), substring = true)
                        .performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(lang.tr("المستند مرحّل", "Document posted")).assertDoesNotExist()
                }
                if (name == "collection-reversed") {
                    compose.onNodeWithText(lang.tr("عُكس سند القبض لاحقًا.", "The payment was later reversed."), substring = true)
                        .performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(lang.tr("المتبقي عند البيع ", "Due at sale "), substring = true)
                        .performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(lang.tr("سند القبض مرحّل", "Payment posted")).assertDoesNotExist()
                }
                if (name == "reversed") {
                    compose.onNodeWithText(lang.tr("رُحّلت الحركة ثم عُكست لاحقًا. لا تكرّرها.",
                        "Posted, then reversed. Do not enter it again.")).performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(lang.tr("تحقّق من الطلب الأصلي", "Check original request")).assertDoesNotExist()
                }
                if (name == "unknown") compose.onNodeWithText(lang.tr("تحقّق من الطلب الأصلي", "Check original request"))
                    .performScrollTo().assertIsDisplayed()
                if (name == "receipt") compose.onNodeWithText("CASH-0086", substring = true).performScrollTo().assertIsDisplayed()
            }
        }
    }

    private fun capture(file: File) {
        val bitmap = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            assertTrue(file.name, file.length() > 1000)
        } finally {
            bitmap.recycle()
        }
    }
}

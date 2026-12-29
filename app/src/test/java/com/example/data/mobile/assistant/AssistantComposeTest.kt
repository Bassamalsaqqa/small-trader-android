package com.example.data.mobile.assistant

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.mobile.contract.StrictJsonParser
import com.example.model.AppLanguage
import com.example.ui.assistant.AssistantScreen
import com.example.ui.assistant.Workspace
import com.example.ui.theme.SmallTraderTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule as TestRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
class AssistantComposeTest {
    @get:TestRule val compose = createComposeRule()

    @Test fun englishReview() = review(AppLanguage.EN)
    @Test fun arabicReview() = review(AppLanguage.AR)

    private fun review(lang: AppLanguage) {
        val file = listOf(File(".."), File(".")).map { File(it, "contracts/assistant/v1/examples/sale.json") }.first { it.exists() }
        val card = StrictJsonParser.parseObject(file.readText()).obj("revised")
        var commands = 0
        compose.setContent {
            SmallTraderTheme(darkTheme = lang.isRtl, isRtl = lang.isRtl) {
                AssistantScreen(lang, "Shop", "Operator", Workspace(card = card), { commands++ }, close = {})
            }
        }
        val approve = compose.onNodeWithText(lang.tr("اعتماد البيع", "Approve sale"), substring = true)
        approve.assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("68.00 ILS", substring = true).assertIsDisplayed()
        compose.onNodeWithText(lang.tr("مصدر السعر", "Price source"), substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(lang.tr("المقبوض نقدًا", "Cash received") + " · ", substring = true).performScrollTo().performClick()
        approve.assertIsNotEnabled()
        compose.onNodeWithText(lang.tr("تراجع", "Discard edit")).performScrollTo().performClick()
        assertEquals(0, commands)
        approve.assertIsEnabled().performClick()
        assertEquals(1, commands)
    }
}

package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.ui.components.SelectAllNumericField
import com.example.ui.components.TraderField
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.style.TextDirection
import com.example.ui.theme.SmallTraderTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-mdpi")
class InkJadeFieldTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun wholeFieldIncludesBothSlotsAndHasNoEdgeOrIndicator() = checkFields(numeric = false)

    @Test fun numericEditorIncludesBothSlotsAndHasNoEdgeOrIndicator() = checkFields(numeric = true)

    private fun checkFields(numeric: Boolean) {
        var dark by mutableStateOf(false)
        var rtl by mutableStateOf(false)
        rule.setContent {
            SmallTraderTheme(darkTheme = dark, isRtl = rtl) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (id in listOf("idle", "active", "invalid", "disabled")) {
                            var value by remember { mutableStateOf("100.00") }
                            if (numeric) SelectAllNumericField(
                                value, { value = it }, Modifier.testTag(id),
                                enabled = id != "disabled", isError = id == "invalid",
                                label = { Text(if (rtl) "المبلغ" else "Amount", Modifier.testTag("$id-label")) },
                                leadingIcon = { Text("₪") }, trailingIcon = { Text("ILS") },
                                errorDescription = if (rtl) "تحقّق من المبلغ" else "Check the amount",
                                singleLine = true
                            ) else TraderField(
                                value, { value = it }, Modifier.testTag(id),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
                                enabled = id != "disabled", isError = id == "invalid",
                                label = { Text(if (rtl) "المبلغ" else "Amount", Modifier.testTag("$id-label")) },
                                leadingIcon = { Text("₪") }, trailingIcon = { Text("ILS") },
                                errorDescription = if (rtl) "تحقّق من المبلغ" else "Check the amount",
                                singleLine = true
                            )
                        }
                    }
                }
            }
        }
        for (night in listOf(false, true)) for (arabic in listOf(false, true)) {
            rule.runOnIdle { dark = night; rtl = arabic }
            rule.onNodeWithTag("disabled").assertIsNotEnabled()
            rule.onNodeWithTag("active").performClick().assertIsFocused()
            fun verify(editingError: Boolean) {
                val focus = if (night) 0xFFC4E6FF else 0xFF153F70
                val idle = if (night) 0xFF304B6A else 0xFFE4EDF8
                val invalid = if (night) 0xFF562633 else 0xFFFFE0E3
                val disabled = if (night) 0xFF23354A else 0xFFEEF1F6
                val expected = mapOf("idle" to idle, "active" to if (editingError) idle else focus,
                    "invalid" to if (editingError) focus else invalid, "disabled" to disabled)
                rule.waitForIdle()
                val bitmap = rule.runOnIdle {
                    val view = rule.activity.window.decorView
                    Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
                }
                try {
                    val family = if (numeric) "numeric" else "fields"
                    val name = "$family-${if (arabic) "ar" else "en"}-${if (night) "dark" else "light"}-${if (editingError) "edit" else "rest"}"
                    System.getenv("TRADER_VISUAL_OUTPUT_DIR")?.let {
                        File(it).mkdirs()
                        File(it, "$name.png").outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    }
                    expected.forEach { (id, fill) ->
                        val bounds = rule.onNodeWithTag(id).fetchSemanticsNode().boundsInWindow
                        val left = bounds.left.roundToInt()
                        val right = bounds.right.roundToInt() - 1
                        val label = rule.onNodeWithTag("$id-label", useUnmergedTree = true).fetchSemanticsNode()
                        val top = label.boundsInWindow.bottom.roundToInt() + 6
                        val middle = (left + right) / 2
                        for (x in listOf(left, left + 1, right - 1, right)) {
                            assertEquals("$name $id side $x", fill.toInt(), bitmap.getPixel(x, top + 24))
                        }
                        for (y in listOf(top, top + 1, top + 46, top + 47)) {
                            assertEquals("$name $id edge $y", fill.toInt(), bitmap.getPixel(middle, y))
                        }
                    }
                } finally { bitmap.recycle() }
            }
            verify(false)
            rule.onNodeWithTag("invalid").performClick().assertIsFocused()
            rule.onNodeWithText(if (arabic) "تحقّق من المبلغ" else "Check the amount", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(if (arabic) "تحقّق من المبلغ" else "Check the amount",
                rule.onNodeWithTag("invalid").fetchSemanticsNode().config[SemanticsProperties.Error])
            verify(true)
        }
    }
}

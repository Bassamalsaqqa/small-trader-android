package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.InkJade
import com.example.ui.theme.TraderTheme

/** Keep Compose's String editor and the numeric editor's selection/IME state independent. */
@Composable
internal fun TraderField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    errorDescription: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    compactPadding: Boolean = false,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() }
) {
    FieldFrame(value.isEmpty(), enabled, isError, errorDescription, interactionSource, label, placeholder,
        leadingIcon, trailingIcon, supportingText, compactPadding) { paint, semantics, decoration ->
        BasicTextField(
            value = value, onValueChange = onValueChange, modifier = modifier.then(semantics),
            enabled = enabled, readOnly = readOnly, textStyle = textStyle.copy(color = paint.text),
            keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
            singleLine = singleLine, maxLines = maxLines, visualTransformation = visualTransformation,
            interactionSource = interactionSource, cursorBrush = SolidColor(TraderTheme.palette.caret),
            decorationBox = decoration
        )
    }
}

@Composable
internal fun NumericEditor(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    readOnly: Boolean,
    textStyle: TextStyle,
    label: @Composable (() -> Unit)?,
    placeholder: @Composable (() -> Unit)?,
    leadingIcon: @Composable (() -> Unit)?,
    trailingIcon: @Composable (() -> Unit)?,
    supportingText: @Composable (() -> Unit)?,
    isError: Boolean,
    errorDescription: String?,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    singleLine: Boolean,
    maxLines: Int,
    interactionSource: MutableInteractionSource
) {
    FieldFrame(value.text.isEmpty(), enabled, isError, errorDescription, interactionSource, label, placeholder,
        leadingIcon, trailingIcon, supportingText) { paint, semantics, decoration ->
        BasicTextField(
            value = value, onValueChange = onValueChange, modifier = modifier.then(semantics),
            enabled = enabled, readOnly = readOnly, textStyle = textStyle.copy(
                color = paint.text, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
            ),
            keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
            singleLine = singleLine, maxLines = maxLines, interactionSource = interactionSource,
            cursorBrush = SolidColor(TraderTheme.palette.caret), decorationBox = decoration
        )
    }
}

private typealias Decoration = @Composable (@Composable () -> Unit) -> Unit

/** The label and correction belong to the editor's semantics, outside its painted row. */
@Composable
private fun FieldFrame(
    empty: Boolean,
    enabled: Boolean,
    invalid: Boolean,
    errorDescription: String?,
    interactions: MutableInteractionSource,
    label: @Composable (() -> Unit)?,
    placeholder: @Composable (() -> Unit)?,
    leading: @Composable (() -> Unit)?,
    trailing: @Composable (() -> Unit)?,
    supporting: @Composable (() -> Unit)?,
    compactPadding: Boolean = false,
    editor: @Composable (InkJade.FieldPaint, Modifier, Decoration) -> Unit
) {
    val p = TraderTheme.palette
    val focused by interactions.collectIsFocusedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    val paint = InkJade.fieldPaint(p, enabled, focused, invalid, hovered)
    val correction = errorDescription ?: if (LocalLayoutDirection.current == LayoutDirection.Rtl)
        "تحقّق من القيمة المدخلة" else "Check the entered value"
    val semantics = if (invalid) Modifier.semantics { error(correction) } else Modifier
    val selection = remember(p) { TextSelectionColors(p.caret, p.textSelection.copy(alpha = 0.27f)) }
    CompositionLocalProvider(LocalTextSelectionColors provides selection) {
        editor(paint, semantics) { input ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (label != null) {
                    CompositionLocalProvider(LocalContentColor provides p.ink) {
                        ProvideTextStyle(MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium), label)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = InkJade.touchMin)
                        .background(paint.background, RoundedCornerShape(InkJade.fieldRadius))
                        .padding(
                            // The compact scanner has its own 48dp target with an inset icon.
                            // Keep the space at the typing edge for the first glyph and caret.
                            start = when {
                                leading != null -> 8.dp
                                compactPadding -> 12.dp
                                else -> 15.dp
                            },
                            end = when {
                                trailing == null -> 15.dp
                                compactPadding -> 0.dp
                                else -> 8.dp
                            }
                        ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompositionLocalProvider(LocalContentColor provides paint.icon) {
                        if (leading != null) Box(Modifier.widthIn(min = if (compactPadding) 24.dp else 32.dp),
                            contentAlignment = Alignment.Center) { leading() }
                        Box(Modifier.weight(1f).padding(vertical = if (compactPadding) 2.dp else 8.dp),
                            contentAlignment = Alignment.CenterStart) {
                            if (empty && placeholder != null) {
                                CompositionLocalProvider(LocalContentColor provides paint.hint) {
                                    ProvideTextStyle(MaterialTheme.typography.bodyLarge, placeholder)
                                }
                            }
                            input()
                        }
                        trailing?.invoke()
                    }
                }
                if (invalid || supporting != null) {
                    CompositionLocalProvider(LocalContentColor provides if (invalid) p.onError else p.secondary) {
                        Row(Modifier.semantics { if (invalid) liveRegion = LiveRegionMode.Polite },
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (invalid) Icon(Icons.Default.Error, null, Modifier.size(20.dp))
                            ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                                if (supporting != null) supporting() else Text(correction)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SearchPaper(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.padding(8.dp)) { content() }
    }
}

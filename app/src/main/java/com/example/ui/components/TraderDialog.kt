package com.example.ui.components

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.ui.theme.InkJade
import com.example.ui.theme.TraderTheme

/** Native modal window. Keep the form's own scroll state and its actions reachable independently. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TraderDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val phone = LocalConfiguration.current.screenWidthDp < 600
    val p = TraderTheme.palette
    Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setGravity(if (phone) Gravity.BOTTOM else Gravity.CENTER)
            window?.setDimAmount(0.59f)
        }
        CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides direction) {
            BoxWithConstraints(Modifier.navigationBarsPadding().displayCutoutPadding().imePadding()) {
                Surface(
                    modifier = modifier.widthIn(max = if (phone) maxWidth else 480.dp).fillMaxWidth()
                        .heightIn(max = maxHeight * if (phone) 0.92f else 0.9f),
                    color = p.paper, contentColor = p.ink,
                    shape = if (phone) RoundedCornerShape(topStart = InkJade.dialogRadius, topEnd = InkJade.dialogRadius)
                        else MaterialTheme.shapes.large
                ) {
                    val available = maxHeight
                    val constrained = maxHeight < 480.dp && density.fontScale > 1.15f
                    Column {
                        if (title != null) Box(Modifier.fillMaxWidth().background(p.overlayTitle)
                            .heightIn(max = available * 0.25f).verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 16.dp).semantics { heading() }) {
                            ProvideTextStyle(MaterialTheme.typography.titleLarge, title)
                        }
                        if (text != null) Box(Modifier.fillMaxWidth().weight(1f, fill = false)
                            .padding(horizontal = 24.dp, vertical = if (constrained) 4.dp else 20.dp)) {
                            CompositionLocalProvider(LocalContentColor provides p.ink) {
                                ProvideTextStyle(MaterialTheme.typography.bodyLarge, text)
                            }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().background(p.tray)
                                .heightIn(max = available * 0.35f).verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = if (constrained) 4.dp else 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            dismissButton?.invoke()
                            confirmButton()
                        }
                    }
                }
            }
        }
    }
}

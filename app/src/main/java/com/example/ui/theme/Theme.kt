package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private fun InkJade.Palette.material() = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = primary, onPrimary = onPrimary,
    primaryContainer = selection, onPrimaryContainer = onSelection,
    inversePrimary = if (dark) InkJade.light.primary else InkJade.dark.primary,
    secondary = secondary, onSecondary = paper,
    secondaryContainer = selection, onSecondaryContainer = onSelection,
    tertiary = onBalance, onTertiary = paper,
    tertiaryContainer = balance, onTertiaryContainer = onBalance,
    background = canvas, onBackground = ink,
    surface = paper, onSurface = ink,
    surfaceVariant = tray, onSurfaceVariant = secondary,
    surfaceTint = Color.Transparent,
    inverseSurface = ink, inverseOnSurface = canvas,
    error = onError, onError = if (dark) error else onDestructive,
    errorContainer = error, onErrorContainer = onError,
    outline = secondary, outlineVariant = divider,
    scrim = Color(0xFF081830),
    surfaceBright = paper, surfaceDim = canvas,
    surfaceContainerLowest = paper, surfaceContainerLow = rowAlt,
    surfaceContainer = paper, surfaceContainerHigh = paper, surfaceContainerHighest = band
)

private val LightColorScheme = InkJade.light.material()
private val DarkColorScheme = InkJade.dark.material()

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(InkJade.panelRadius),
    large = RoundedCornerShape(InkJade.dialogRadius),
    extraLarge = RoundedCornerShape(InkJade.dialogRadius)
)

/**
 * Accessor for app-wide financial status colors that adapt cleanly between light and dark modes.
 */
object TraderTheme {
    internal val palette: InkJade.Palette
        @Composable
        @ReadOnlyComposable
        get() = LocalInkJade.current


    val financial: FinancialColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFinancialColors.current
}

@Composable
fun SmallTraderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    isRtl: Boolean = true,
    navyHeader: Boolean = false,
    navyDock: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val financialColors = if (darkTheme) DarkFinancialColors else LightFinancialColors
    val layoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme && !navyHeader
            insetsController.isAppearanceLightNavigationBars = !darkTheme && !navyDock
        }
    }

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalInkJade provides InkJade.palette(darkTheme),
        LocalFinancialColors provides financialColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content
        )
    }
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    SmallTraderTheme(darkTheme = darkTheme, isRtl = true, content = content)
}

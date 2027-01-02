package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import com.example.model.AppLanguage
import com.example.model.WesternFormatters
import com.example.ui.theme.TraderTheme
import java.util.Locale
import java.math.BigDecimal

/**
 * Stitch Design System UI Components & BiDi Helpers for Small Trader (التاجر الصغير).
 *
 * Implements Google Stitch Canonical Direction (Project 15641450350510420845 / DESIGN_LOCK.md):
 * 1. Bidi-Safe Formatting: Isolates Western European numerals and alphanumeric codes (INV-1042)
 *    so punctuation and currency symbols (₪) do not hop or flip in RTL Android renderers.
 * 2. 48dp Touch Targets: All interactive components enforce minimum 48x48dp bounds.
 * 3. Consistent Geometry: Cards use neutral surfaces with 12dp corners;
 *    Buttons have 10dp corner radii; Status badges have 6-8dp corner radii.
 * 4. Microtype Safety: Arabic microtype is never rendered below 12sp.
 * 5. Expandable Containers: No fixed-height clipping on text containers.
 */

object StitchBidiUtils {
    // Existing isolated amounts, document references, ISO dates/times and hyphenated phone numbers.
    private val displayToken = Regex(
        """([+-]?)\u2066([^\u2066\u2069\n]+)\u2069|#[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*|\+?[0-9]+(?:-[0-9]+)+(?: [0-9]{2}:[0-9]{2})?"""
    )

    /** Layout only. Never feed these characters back to an editor or a shared document. */
    internal fun displayTokens(value: String): String = displayToken.replace(value) { match ->
        val isolated = match.groups[2]?.value
        val token = if (isolated == null) match.value else match.groupValues[1] + isolated.replace(' ', '\u00A0')
        "\u2066$token\u2069"
    }

    /**
     * Formats an alphanumeric invoice code safely without leading `#` which flips in RTL.
     * Example: "فاتورة INV-1042" instead of "#INV-1042"
     */
    fun formatInvoiceCode(number: Int, prefix: String = "فاتورة"): String {
        return "$prefix \u2066INV-${String.format(Locale.US, "%04d", number)}\u2069"
    }

    /**
     * Formats an alphanumeric bill code safely in RTL.
     */
    fun formatBillCode(number: Int, prefix: String = "شراء"): String {
        return "$prefix \u2066BILL-${String.format(Locale.US, "%04d", number)}\u2069"
    }

    fun formatBillCode(code: String, prefix: String = "شراء"): String {
        val clean = if (code.startsWith("#")) code.substring(1) else code
        return "$prefix \u2066$clean\u2069"
    }

    /**
     * Formats an ILS monetary amount with Western numerals and directional isolation.
     */
    fun formatIls(amount: Double): String {
        return "\u2066${WesternFormatters.formatIls(amount)}\u2069"
    }

    /**
     * Formats an exact BigDecimal ILS monetary amount with Western numerals and directional isolation.
     */
    fun formatIls(amount: java.math.BigDecimal?): String {
        return "\u2066${WesternFormatters.formatIls(amount)}\u2069"
    }

    fun formatCurrency(amount: Double, currency: String = "ILS", minorUnits: Int = 2): String {
        return "\u2066${WesternFormatters.formatCurrency(amount, currency, minorUnits)}\u2069"
    }

    fun formatCurrency(amount: java.math.BigDecimal?, currency: String = "ILS", minorUnits: Int = 2): String {
        return "\u2066${WesternFormatters.formatCurrency(amount, currency, minorUnits)}\u2069"
    }

    fun formatHumanMoney2dp(
        amount: java.math.BigDecimal?,
        currency: String?,
        lang: AppLanguage
    ): String {
        if (amount == null) return lang.tr("غير متاح", "Unavailable")
        return WesternFormatters.formatReceiptMoneyBidi(amount, currency, lang)
    }
    /** Give the original decimal alongside the usual display when a decision depends on it. */
    fun reviewMoney(amount: BigDecimal?, currency: String?, lang: AppLanguage): String {
        val display = formatHumanMoney2dp(amount, currency, lang)
        val exact = amount?.stripTrailingZeros() ?: return display
        if (exact.scale() <= 2) return display
        val tag = if (currency.isNullOrBlank()) "" else " " + WesternFormatters.formatReceiptCurrencyTag(currency, lang)
        val original = "\u2066${exact.toPlainString()}$tag\u2069"
        return display + lang.tr(" (بالضبط $original)", " (exactly $original)")
    }
}

/** Keep the logical text identical to the reviewed copy. Only the drawn layout needs directional marks. */
@Composable
internal fun DocumentPreviewText(document: String, style: TextStyle, modifier: Modifier = Modifier) {
    val display = remember(document) { StitchBidiUtils.displayTokens(document) }
    Text(display, modifier.semantics { text = AnnotatedString(document) }, style = style)
}

/** Scroll with the results, including when the keyboard resizes the list. */
internal fun LazyListScope.ListControls(compact: Boolean = false, content: @Composable () -> Unit) {
    item {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Column(
                Modifier.padding(horizontal = 8.dp, vertical = if (compact) 6.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)
            ) { content() }
        }
    }
}

@Composable
internal fun ListHeader(title: @Composable () -> Unit, action: @Composable (Alignment.Horizontal) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 300.dp * LocalDensity.current.fontScale) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                title()
                action(Alignment.Start)
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { title() }
                action(Alignment.End)
            }
        }
    }
}

@Composable
internal fun compactDirectory(): Boolean {
    val screen = androidx.compose.ui.platform.LocalConfiguration.current
    return screen.screenHeightDp < 600 || screen.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.5f
}

/** Show the available swipe directions in the gutters, clear of the scrollable content. */
@Composable
internal fun Modifier.filterScrollHints(
    state: ScrollableState,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    gutter: Dp = 18.dp
): Modifier {
    return padding(horizontal = gutter).drawWithContent {
        drawContent()
        fun hint(right: Boolean) {
            val edge = if (right) size.width else 0f
            val unit = if (right) 1.dp.toPx() else -1.dp.toPx()
            val tip = Offset(edge + (gutter.value - 3) * unit, center.y)
            for (dy in listOf(-5, 5)) {
                drawLine(tint, Offset(edge + (gutter.value - 9) * unit, center.y + dy.dp.toPx()), tip, 2.dp.toPx())
            }
        }
        val rtl = layoutDirection == LayoutDirection.Rtl
        if (state.canScrollBackward) hint(rtl)
        if (state.canScrollForward) hint(!rtl)
    }
}

/** Keep the numeric column at the reading end. Long amounts get the full width. */
@Composable
internal fun AmountLine(
    label: String,
    amount: String,
    valueModifier: Modifier = Modifier,
    prominent: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val stacked = prominent || LocalDensity.current.fontScale >= 1.25f || amount.length > 16
    val value: @Composable () -> Unit = {
        Text(amount, valueModifier, color = valueColor,
            style = if (prominent) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium,
            fontWeight = if (prominent) FontWeight.Bold else FontWeight.SemiBold)
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth()) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            value()
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            value()
        }
    }
}

enum class StitchBadgeTone {
    SUCCESS,
    WARNING,
    DANGER,
    UNPAID,
    NEUTRAL,
    PRIMARY
}

/**
 * High-contrast semantic status pill for Stitch lists and sheets.
 * Enforces >= 12sp typography and expandable width.
 */
@Composable
fun StitchBadge(
    text: String,
    modifier: Modifier = Modifier,
    tone: StitchBadgeTone = StitchBadgeTone.NEUTRAL,
    shape: Shape = RoundedCornerShape(10.dp)
) {
    val financial = TraderTheme.financial

    val (bgColor, textColor) = when (tone) {
        StitchBadgeTone.SUCCESS -> financial.incomeContainer to financial.income
        StitchBadgeTone.WARNING -> financial.warningContainer to financial.warning
        StitchBadgeTone.DANGER -> TraderTheme.palette.error to TraderTheme.palette.onError
        StitchBadgeTone.UNPAID -> financial.debitContainer to financial.debit
        StitchBadgeTone.PRIMARY -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.primary
        StitchBadgeTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = shape,
        color = bgColor,
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/**
 * Use an explicit border only when it communicates state.
 */
@Composable
fun StitchCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(16.dp),
    border: BorderStroke? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable () -> Unit
) {
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp),
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = border
        ) {
            Box(modifier = Modifier.padding(contentPadding)) {
                content()
            }
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = shape,
            color = containerColor,
            contentColor = contentColor,
            border = border
        ) {
            Box(modifier = Modifier.padding(contentPadding)) {
                content()
            }
        }
    }
}

/**
 * Primary action button adhering to Stitch guidelines (10dp radius, min 48dp height).
 */
@Composable
fun StitchPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(10.dp),
    minHeight: Dp = 48.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = minHeight),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = TraderTheme.palette.disabled,
            disabledContentColor = TraderTheme.palette.onDisabled
        ),
        contentPadding = contentPadding,
        content = content
    )
}

/**
 * Secondary tactile tonal button (10dp radius, min 48dp height).
 */
@Composable
fun StitchTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(10.dp),
    minHeight: Dp = 48.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    FilledTonalButton(
        onClick = onClick, modifier = modifier.heightIn(min = minHeight),
        enabled = enabled, shape = shape, contentPadding = contentPadding,
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = TraderTheme.palette.selection,
            contentColor = TraderTheme.palette.onSelection,
            disabledContainerColor = TraderTheme.palette.disabled,
            disabledContentColor = TraderTheme.palette.onDisabled
        ),
        content = content
    )
}

@Composable
internal fun TraderFilter(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = MaterialTheme.shapes.small,
    colors: SelectableChipColors = FilterChipDefaults.filterChipColors(
        containerColor = TraderTheme.palette.tray,
        labelColor = TraderTheme.palette.secondary,
        iconColor = TraderTheme.palette.secondary,
        selectedContainerColor = TraderTheme.palette.selection,
        selectedLabelColor = TraderTheme.palette.onSelection,
        selectedLeadingIconColor = TraderTheme.palette.onSelection
    )
) {
    val indicator = TraderTheme.palette.onSelection
    FilterChip(
        selected = selected, onClick = onClick, enabled = enabled, leadingIcon = leadingIcon,
        // Reserve room in both states. Selection must not move the label or displace a caller's icon.
        // Leave room below Arabic descenders and dots at large font scales.
        label = { Box(Modifier.padding(top = 8.dp, bottom = 12.dp)) { label() } },
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).drawWithContent {
            drawContent()
            if (selected) {
                val y = size.height - 5.dp.toPx()
                val half = 10.dp.toPx()
                drawLine(indicator, Offset(center.x - half, y), Offset(center.x + half, y),
                    strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            }
        },
        shape = shape, colors = colors, border = null
    )
}

/** Wrap whole labels, amounts and badges instead of squeezing the last item into a sliver. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailLine(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) { content() }
}

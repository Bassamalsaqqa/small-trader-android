package com.example.ui.components

import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.WesternFormatters
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.formatQuantityWithUnit
import com.example.viewmodel.quantityWithUnitLabel
import java.math.BigDecimal

internal enum class PendingAmount {
    PRICE, TAX;

    fun label(lang: AppLanguage) = when (this) {
        PRICE -> lang.tr("السعر قيد التحديد", "Price pending")
        TAX -> lang.tr("الضريبة قيد التحديد", "Tax pending")
    }
}

// A stored total stands on its own. Otherwise a missing price takes priority over a tax estimate.
internal fun BasketItem.pendingAmount(): PendingAmount? = when {
    precomputedLineTotalExact != null -> null
    product.priceExact == null -> PendingAmount.PRICE
    product.saleCurrencyMinorUnits != null && !hasResolvedTax -> PendingAmount.TAX
    else -> null
}

internal fun List<BasketItem>.pendingAmount(): PendingAmount? {
    var pending: PendingAmount? = null
    for (item in this) {
        when (item.pendingAmount()) {
            PendingAmount.PRICE -> return PendingAmount.PRICE
            PendingAmount.TAX -> pending = PendingAmount.TAX
            null -> Unit
        }
    }
    return pending
}

internal fun TraderUiState.basketPreview(amount: BigDecimal, pending: PendingAmount?): String = when (pending) {
    PendingAmount.PRICE -> PendingAmount.PRICE.label(language)
    PendingAmount.TAX -> language.tr("تقديري", "Est.") + " " + saleMoney(amount)
    null -> saleMoney(amount)
}

internal fun TraderUiState.saleMoney(amount: BigDecimal?): String =
    StitchBidiUtils.formatHumanMoney2dp(amount, businessInfo.defaultCurrency, language)

internal fun AppLanguage.basketLineCount(count: Int): String {
    val n = WesternFormatters.formatInt(count)
    return when (count) {
        1 -> tr("سطر واحد", "1 line")
        2 -> tr("سطران", "2 lines")
        in 3..10 -> tr("$n أسطر", "$n lines")
        else -> tr("$n سطر", "$n lines")
    }
}

// Separate lines can have identical display labels and different unit conversions.
internal fun List<BasketItem>.singleMeasuredLine(lang: AppLanguage): BasketItem? =
    singleOrNull()?.takeIf { it.product.unit(lang).isNotBlank() }

internal fun List<BasketItem>.basketSummary(lang: AppLanguage): String =
    singleMeasuredLine(lang)?.let { formatQuantityWithUnit(it.quantity, it.product, lang) }
        ?: lang.basketLineCount(size)

internal fun TraderUiState.stockDeductionSummary(): String {
    val trackedCount = basket.size - customLinesCount
    if (trackedCount == 0) return language.tr("لا خصم من المخزون", "No stock deduction")

    val product = basket.singleOrNull { it.product.isStockTracked }?.product
    // Product.stockUnit falls back to the sale label, which is unsafe for a converted pack.
    val unit = product?.let {
        when {
            it.conversionToBaseExact.signum() <= 0 -> null
            it.conversionToBaseExact.compareTo(BigDecimal.ONE) == 0 -> it.stockUnit(language)
            else -> language.tr(it.stockUnitAr.orEmpty(), it.stockUnitEn.orEmpty())
        }
    }?.trim()
    if (unit.isNullOrEmpty()) {
        val lines = language.basketLineCount(trackedCount)
        return language.tr("خصم مخزون: $lines", "Stock out: $lines")
    }
    val quantity = quantityWithUnitLabel(stockUnitsToDeductExact, unit)
    return language.tr("خصم مخزون: $quantity", "Stock: -$quantity")
}

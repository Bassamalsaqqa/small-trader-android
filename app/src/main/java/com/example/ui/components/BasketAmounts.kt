package com.example.ui.components

import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.viewmodel.TraderUiState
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

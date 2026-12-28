package com.example.viewmodel

import com.example.data.mobile.contract.ServerUlid
import com.example.model.BasketItem
import com.example.model.Customer
import java.math.BigDecimal

/** The terms the cashier actually reviewed. A changed basket or customer requires a new review. */
data class PartialSaleReview(
    val eventId: String,
    val customer: Customer,
    val basket: List<BasketItem>,
    val currency: String,
    val cash: BigDecimal,
    val due: BigDecimal
)

internal val TraderUiState.hasPartialTender: Boolean
    get() = !currentSession.isDemoSession && !isNetworkOffline && currentSession.canReadCustomers() &&
        saleBlock(paid = true) == null && cashTotalFitsEntry && !hasInvalidTender &&
        cashTenderedExact.signum() > 0 && remainingUnpaidExact.signum() > 0

internal val TraderUiState.partialExceedsLimit: Boolean
    get() {
        val limit = selectedCustomer?.creditLimitExact ?: return false
        val balance = selectedCustomer?.balanceExact ?: return false
        return balance + remainingUnpaidExact > limit
    }

internal fun TraderUiState.partialSaleReview(): PartialSaleReview? {
    val customer = selectedCustomer ?: return null
    if (!hasPartialTender || customer.isWalkIn || !ServerUlid.isValid(customer.id) || !customer.isDetailLoaded ||
        isCreditSaleBlockedByUnknownBalance || partialExceedsLimit || hasRecoveryScopeMismatch ||
        hasInsufficientBasketStock || hasUnresolvedSaleTax || hasUnsupportedProductionDiscount ||
        isSubmittingSale || isActionBusy || isPaymentUnverifiedHold || isSaleQueueLocked || isResumingDraft
    ) return null
    return PartialSaleReview(currentSaleClientEventId, customer, basket, businessInfo.defaultCurrency,
        cashTenderedExact, remainingUnpaidExact)
}

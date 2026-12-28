package com.example.viewmodel

import com.example.data.mobile.merchantread.LiveInvoiceRecord
import com.example.model.InvoiceRecord
import java.math.BigDecimal
import java.math.RoundingMode

// A server list summary may be linked to a captured sale. Its reviewed paper must never
// substitute cached product, unit or customer labels for the posted document.
internal val InvoiceRecord.needsPostedLines: Boolean
    get() = serverInvoiceUlid != null && (salePayloadDigest != null || clientEventId != null || items.isNotEmpty())

internal val InvoiceRecord.isCapturedCheckout: Boolean
    get() = salePayloadDigest != null && clientEventId != null && serverPaymentStatus == null

/** Compare the original checkout or summary with a new read, without replacing the reviewed paper. */
internal fun InvoiceRecord.matchesInvoiceForExport(fresh: LiveInvoiceRecord, walkInId: String): Boolean {
    // A server summary can also be linked to a local event. Its subtotal and status are authoritative.
    val captured = isCapturedCheckout
    val expectedCustomer = if (captured) customerId ?: walkInId else customerId
    if (serverLifecycleStatus != fresh.status ||
        (serverInvoiceNumber != null && serverInvoiceNumber != fresh.invoiceNumber) ||
        (!expectedCustomer.isNullOrBlank() && expectedCustomer != fresh.customerId) ||
        (serverPaymentStatus ?: paymentStatus.name) != fresh.paymentStatus ||
        normalizedCurrency != fresh.currency ||
        (currencyMinorUnits != null && currencyMinorUnits != fresh.currencyMinorUnits) ||
        discountExact.compareTo(fresh.discountExact) != 0 ||
        (taxExact != null && taxExact.compareTo(fresh.taxExact) != 0) ||
        netTotalExact.compareTo(fresh.totalExact) != 0 ||
        settledPaidExact.compareTo(fresh.paidExact) != 0 ||
        remainingDebitExact.compareTo(fresh.remainingDebitExact) != 0 ||
        (serverReturnedExact ?: BigDecimal.ZERO).compareTo(fresh.returnedExact ?: BigDecimal.ZERO) != 0
    ) return false

    if (captured) {
        val precision = currencyMinorUnits?.takeIf { it in 0..6 } ?: return false
        if (items.isEmpty() || taxExact == null) return false
        // The API subtotal includes inclusive tax. The paper splits all tax out for display.
        val subtotal = items.sumOf { it.quantity.multiply(it.unitPriceExact).setScale(precision, RoundingMode.HALF_UP) }
        if (subtotal.compareTo(fresh.subtotalExact) != 0) return false
    } else if (subtotalExact.compareTo(fresh.subtotalExact) != 0) return false

    if (items.isEmpty()) return true
    if (items.size != fresh.lines.size) return false
    // Preserve multiplicity even when the server orders two lines for one product differently.
    val unmatched = fresh.lines.toMutableList()
    return items.all { item ->
        val rate = item.taxRateExact ?: return false
        val total = item.lineTotalExact
        val index = unmatched.indexOfFirst { line ->
            line.productId?.value == item.product.id && line.discount.signum() == 0 &&
                line.quantity.compareTo(item.quantity) == 0 && line.unitPrice.compareTo(item.unitPriceExact) == 0 &&
                line.taxRate.compareTo(rate) == 0 && line.lineTotal.compareTo(total) == 0
        }
        if (index < 0) return false
        unmatched.removeAt(index)
        true
    }
}

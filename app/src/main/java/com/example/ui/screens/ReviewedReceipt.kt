package com.example.ui.screens

import com.example.data.mobile.merchantread.LiveInvoiceRecord
import com.example.model.AppLanguage
import com.example.model.BusinessInfo
import com.example.model.InvoiceRecord
import com.example.model.InvoicePaymentStatus
import com.example.model.WesternFormatters
import java.math.BigDecimal

/** Resolve the same historical identity and exact lines for both previews, Copy and Share. */
internal class ReviewedReceipt(
    receipt: InvoiceRecord,
    detail: LiveInvoiceRecord?,
    business: BusinessInfo,
    lang: AppLanguage,
    demo: Boolean
) {
    private val thermal = detail?.thermalReceipt
    val amounts = resolveReceiptAmounts(receipt, detail)
    val provisional = amounts.documentLifecycle == ReceiptDocumentLifecycle.LOCAL &&
        !receipt.outboxStatus.equals("confirmed", ignoreCase = true) &&
        (!demo || receipt.outboxStatus != null || receipt.localReceiptNumber != null)
    val warning = if (provisional) lang.tr(
        "إيصال مؤقت بانتظار تأكيد البيع",
        "Provisional receipt awaiting sale confirmation"
    ) else null
    val number = detail?.invoiceNumber.nonBlank() ?: receipt.documentReference(lang, demo)
    val storeName = localized(lang, thermal?.storeNameAr, thermal?.storeNameEn) ?: business.name(lang)
    val city = localized(lang, thermal?.cityAr, thermal?.cityEn) ?: business.city(lang)
    val phone = thermal?.phone.nonBlank() ?: business.phone
    val taxNumber = thermal?.taxNumber.nonBlank() ?: business.taxNumber
    val cashier = thermal?.cashier.nonBlank() ?: lang.tr(receipt.cashierNameAr, receipt.cashierNameEn)
    val customer = thermal?.customerName.nonBlank() ?: detail?.customerName.nonBlank() ?: receipt.customerNote
    val date = thermal?.dateTime.nonBlank() ?: detail?.date.nonBlank() ?: receipt.timestamp
    val lines = (thermal?.lines?.takeIf { it.isNotEmpty() } ?: detail?.lines)
        ?.takeIf { it.isNotEmpty() }?.map {
            Line(it.productName, it.quantity, it.unit, it.unitPrice, it.lineTotal)
        } ?: receipt.items.map {
            Line(it.product.name(lang), it.quantity, it.product.unit(lang), it.unitPriceExact, it.lineTotalExact)
        }

    // History initially has an authorized total without an itemized document.
    val summaryNotice = if (amounts.canIssueDocument && lines.isEmpty()) lang.tr(
        "ملخّص الفاتورة فقط. تفاصيل الأصناف غير متاحة.",
        "Invoice summary only. Item details unavailable."
    ) else null

    class Line(
        val productName: String,
        val quantity: BigDecimal,
        unit: String,
        val unitPrice: BigDecimal,
        val lineTotal: BigDecimal
    ) {
        val unitSuffix = if (unit.isBlank()) "" else " (${unit.trim()})"
    }

    private fun String?.nonBlank() = this?.takeIf { it.isNotBlank() }

    private fun localized(lang: AppLanguage, ar: String?, en: String?): String? =
        lang.tr(ar.orEmpty(), en.orEmpty()).nonBlank() ?: ar.nonBlank() ?: en.nonBlank()
}

// Only demo invoices have locally assigned invoice numbers. Never upgrade a
// provisional reference to an official number when a delivery is confirmed.
internal fun InvoiceRecord.documentReference(lang: AppLanguage, demo: Boolean): String {
    val confirmed = serverInvoiceUlid != null || outboxStatus.equals("confirmed", ignoreCase = true) ||
        serverLifecycleStatus != null
    if (confirmed) return serverInvoiceNumber?.takeIf { it.isNotBlank() }
        ?: lang.tr("رقم الفاتورة غير متاح", "Invoice number unavailable")
    localReceiptNumber?.takeIf { it.isNotBlank() }?.let { return it }
    return if (demo && outboxStatus == null) WesternFormatters.formatInvoiceCode(invoiceNumber)
        else lang.tr("إيصال محلي", "Local receipt")
}

internal enum class ReceiptSettlementKind {
    PAID_CASH,
    PAID_NON_CASH,
    SETTLED_BY_RETURN,
    SETTLED_NO_PAYMENT,
    PARTIAL,
    ON_CREDIT,
    UNISSUED
}

internal data class ResolvedReceiptAmounts(
    val txCurrency: String?,
    val settlementKind: ReceiptSettlementKind,
    val isCashFull: Boolean,
    val isPaidInFull: Boolean,
    val isPartial: Boolean,
    val hasReturns: Boolean,
    val isVoid: Boolean,
    val documentLifecycle: ReceiptDocumentLifecycle,
    val subtotalExact: BigDecimal,
    val discountExact: BigDecimal,
    val taxExact: BigDecimal?,
    val netTotalExact: BigDecimal,
    val paidExact: BigDecimal,
    val returnedExact: BigDecimal?,
    val remainingDueExact: BigDecimal
) {
    val canIssueDocument: Boolean get() = documentLifecycle == ReceiptDocumentLifecycle.LOCAL ||
        documentLifecycle == ReceiptDocumentLifecycle.POSTED || documentLifecycle == ReceiptDocumentLifecycle.VOID

    fun unissuedLabel(lang: AppLanguage): String? = when (documentLifecycle) {
        ReceiptDocumentLifecycle.DRAFT -> lang.tr("مسودة فاتورة — غير مرحّلة", "Draft invoice — not posted")
        ReceiptDocumentLifecycle.UNKNOWN -> lang.tr("حالة الفاتورة غير متاحة", "Invoice status unavailable")
        else -> null
    }
}

internal enum class ReceiptDocumentLifecycle { LOCAL, DRAFT, POSTED, VOID, UNKNOWN }

internal fun matchingReceiptDetail(receipt: InvoiceRecord, detail: LiveInvoiceRecord?): LiveInvoiceRecord? =
    // A shared local id cannot override two conflicting server identities.
    detail?.takeIf { (it.serverInvoiceUlid ?: it.id) == (receipt.serverInvoiceUlid ?: receipt.id) }

internal fun canShowDirectLocalCashTender(
    receipt: InvoiceRecord,
    amounts: ResolvedReceiptAmounts
): Boolean = receipt.hasLocalTenderDetails &&
    amounts.isCashFull &&
    !amounts.hasReturns &&
    receipt.cashReceivedExact.subtract(receipt.changeReturnedExact).compareTo(amounts.paidExact) == 0

internal fun resolveReceiptAmounts(
    receipt: InvoiceRecord,
    liveDetail: LiveInvoiceRecord?
): ResolvedReceiptAmounts {
    val txCurrency = liveDetail?.currency?.trim()?.takeIf { it.isNotEmpty() }
        ?: receipt.normalizedCurrency
    val netTotal = liveDetail?.totalExact ?: receipt.netTotalExact
    val paid = liveDetail?.paidExact ?: receipt.settledPaidExact
    val returned = if (liveDetail != null) liveDetail.returnedExact else receipt.serverReturnedExact
    val remaining = liveDetail?.remainingDebitExact ?: receipt.remainingDebitExact
    val hasReturns = returned != null && returned.signum() > 0
    val hasRemaining = remaining.signum() > 0
    val lifecycle = when (liveDetail?.status ?: receipt.serverLifecycleStatus) {
        "draft" -> ReceiptDocumentLifecycle.DRAFT
        "posted" -> ReceiptDocumentLifecycle.POSTED
        "void" -> ReceiptDocumentLifecycle.VOID
        else -> if (liveDetail != null || receipt.serverInvoiceUlid != null || receipt.serverPaymentStatus != null) {
            ReceiptDocumentLifecycle.UNKNOWN
        } else ReceiptDocumentLifecycle.LOCAL
    }
    val isVoid = lifecycle == ReceiptDocumentLifecycle.VOID

    val settlementKind = when {
        lifecycle == ReceiptDocumentLifecycle.DRAFT || lifecycle == ReceiptDocumentLifecycle.UNKNOWN -> ReceiptSettlementKind.UNISSUED
        isVoid -> ReceiptSettlementKind.ON_CREDIT
        liveDetail != null -> when {
            !hasRemaining && liveDetail.isPaidInFull -> when {
                paid.signum() > 0 -> if (liveDetail.isFullCashSale) ReceiptSettlementKind.PAID_CASH else ReceiptSettlementKind.PAID_NON_CASH
                hasReturns -> ReceiptSettlementKind.SETTLED_BY_RETURN
                netTotal.signum() <= 0 -> ReceiptSettlementKind.PAID_CASH
                else -> ReceiptSettlementKind.SETTLED_NO_PAYMENT
            }
            paid.signum() > 0 || liveDetail.paymentStatus == "PARTIAL" -> ReceiptSettlementKind.PARTIAL
            else -> ReceiptSettlementKind.ON_CREDIT
        }
        else -> when {
            receipt.serverPaymentStatus == "ON_CREDIT" -> ReceiptSettlementKind.ON_CREDIT
            receipt.serverPaymentStatus == "PARTIAL" -> ReceiptSettlementKind.PARTIAL
            receipt.isPaidInFull || !hasRemaining -> when {
                paid.signum() > 0 -> if (receipt.serverPaymentStatus == "PAID_CASH" ||
                    (receipt.serverPaymentStatus == null && receipt.paymentStatus == InvoicePaymentStatus.PAID_CASH)
                ) {
                    ReceiptSettlementKind.PAID_CASH
                } else {
                    ReceiptSettlementKind.PAID_NON_CASH
                }
                hasReturns -> ReceiptSettlementKind.SETTLED_BY_RETURN
                netTotal.signum() <= 0 -> ReceiptSettlementKind.PAID_CASH
                else -> ReceiptSettlementKind.SETTLED_NO_PAYMENT
            }
            receipt.paymentStatus == InvoicePaymentStatus.PARTIAL -> ReceiptSettlementKind.PARTIAL
            else -> ReceiptSettlementKind.ON_CREDIT
        }
    }

    val isPaidFull = settlementKind == ReceiptSettlementKind.PAID_CASH ||
        settlementKind == ReceiptSettlementKind.PAID_NON_CASH
    val isCashFull = settlementKind == ReceiptSettlementKind.PAID_CASH
    val isPartial = settlementKind == ReceiptSettlementKind.PARTIAL

    return ResolvedReceiptAmounts(
        txCurrency = txCurrency,
        settlementKind = settlementKind,
        isCashFull = isCashFull,
        isPaidInFull = isPaidFull,
        isPartial = isPartial,
        hasReturns = hasReturns,
        isVoid = isVoid,
        documentLifecycle = lifecycle,
        // V2 uses tax-inclusive line totals for the captured basket. Split out
        // its frozen tax only in this projection and prefer the posted detail.
        subtotalExact = liveDetail?.subtotalExact ?: if (
            receipt.salePayloadDigest != null && receipt.clientEventId != null && receipt.taxExact != null &&
            receipt.discountExact.signum() == 0 && receipt.subtotalExact.compareTo(receipt.netTotalExact) == 0
        ) receipt.netTotalExact.subtract(receipt.taxExact) else receipt.subtotalExact,
        discountExact = liveDetail?.discountExact ?: receipt.discountExact,
        taxExact = liveDetail?.taxExact ?: receipt.taxExact,
        netTotalExact = netTotal,
        paidExact = paid,
        returnedExact = returned,
        remainingDueExact = remaining
    )
}

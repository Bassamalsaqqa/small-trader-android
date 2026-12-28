package com.example.ui.screens

import com.example.data.mobile.merchantread.LiveInvoiceRecord
import com.example.model.AppLanguage
import com.example.model.BusinessInfo
import com.example.model.InvoiceRecord
import com.example.model.InvoicePaymentStatus
import com.example.model.WesternFormatters
import com.example.viewmodel.isCapturedCheckout
import java.math.BigDecimal

/** Resolve the same historical identity and exact lines for both previews, Copy and Share. */
internal class ReviewedReceipt(
    private val receipt: InvoiceRecord,
    detail: LiveInvoiceRecord?,
    business: BusinessInfo,
    private val lang: AppLanguage,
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
    // Local evidence stays visible until the cashier requests the posted invoice. Missing
    // identity fields in a server document must stay missing, even for a known walk-in.
    private val localPaper = demo || detail == null && (receipt.serverInvoiceUlid == null || receipt.isCapturedCheckout)
    val storeName = localized(lang, thermal?.storeNameAr, thermal?.storeNameEn) ?: if (localPaper) business.name(lang) else ""
    val city = localized(lang, thermal?.cityAr, thermal?.cityEn) ?: if (localPaper) business.city(lang) else ""
    val phone = thermal?.phone.nonBlank() ?: if (localPaper) business.phone else ""
    val taxNumber = thermal?.taxNumber.nonBlank() ?: if (localPaper) business.taxNumber else ""
    val cashier = thermal?.cashier.nonBlank() ?: if (localPaper) lang.tr(receipt.cashierNameAr, receipt.cashierNameEn) else ""
    val customer = thermal?.customerName.nonBlank() ?: detail?.customerName.nonBlank() ?: if (detail == null) receipt.customerNote else ""
    val date = displayDocumentDate(thermal?.dateTime.nonBlank() ?: detail?.date.nonBlank() ?: receipt.timestamp)
    val contact = listOf(city, phone).filter { it.isNotBlank() }.joinToString(" • ")
    val delivery = if (!provisional) null else when (receipt.outboxStatus?.lowercase()) {
        "pending" -> lang.tr("محفوظ على الجهاز، بانتظار الإرسال", "Saved on this device, waiting to send")
        null -> lang.tr("حالة الإرسال غير معروفة", "Sale status unavailable")
        else -> saleDeliveryLabel(lang, receipt.outboxStatus, local = true)
    }
    val lines = (thermal?.lines?.takeIf { it.isNotEmpty() } ?: detail?.lines)
        ?.takeIf { it.isNotEmpty() }?.map {
            Line(it.productName, it.quantity, it.unit, it.unitPrice, it.lineTotal)
        } ?: if (detail != null) emptyList() else receipt.items.map {
            Line(it.product.name(lang), it.quantity, it.product.unit(lang), it.unitPriceExact, it.lineTotalExact)
        }

    // History initially has an authorized total without an itemized document.
    val summaryNotice = if (amounts.canIssueDocument && lines.isEmpty()) lang.tr(
        "ملخّص الفاتورة فقط. تفاصيل الأصناف غير متاحة.",
        "Invoice summary only. Item details unavailable."
    ) else null

    val title: String = when {
        warning != null -> warning
        amounts.isPaidInFull && amounts.isCashFull && !amounts.hasReturns -> lang.tr("إيصال قبض وفاتورة مبيعات نقدية", "Cash Sales Invoice & Receipt")
        amounts.isPaidInFull && amounts.isCashFull -> lang.tr("فاتورة مبيعات نقدية (مع مرتجع)", "Cash Sales Invoice (With Return)")
        amounts.isPaidInFull && amounts.hasReturns -> lang.tr("فاتورة مبيعات مدفوعة (مع مرتجع)", "Paid Sales Invoice (With Return)")
        amounts.isPaidInFull -> lang.tr("فاتورة مبيعات مدفوعة", "Paid Sales Invoice")
        amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN -> lang.tr("فاتورة مبيعات — مرتجع بالكامل (غير مدفوعة)", "Sales Invoice — Returned in Full (Unpaid)")
        amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT -> lang.tr("فاتورة مبيعات — مسواة دون سداد", "Sales Invoice — Settled Without Payment")
        amounts.isVoid -> lang.tr("فاتورة مبيعات ملغاة", "Voided Sales Invoice")
        amounts.isPartial -> lang.tr("فاتورة مبيعات بسداد جزئي", "Partial-Payment Sales Invoice")
        else -> lang.tr("فاتورة مبيعات آجلة (ذمة على الحساب)", "Credit Sales Invoice (On Account)")
    }

    // One reviewed snapshot drives preview, clipboard and chooser, including
    // the same historical party, units, amounts and delivery state.
    val text by lazy { buildText() }
    val footer by lazy { buildFooter() }

    private fun moneyText(amount: BigDecimal?) = WesternFormatters.formatReceiptMoney(
        amount, amounts.txCurrency, lang.tr("العملة غير متاحة", "Currency unavailable"), lang
    )

    // Plain text leaves the app. Keep signs, comparisons and arithmetic in the same LTR run.
    private fun expression(text: String) = if (lang.isRtl) "\u2066$text\u2069" else text

    private fun fmtMoney(amount: BigDecimal?) = if (lang.isRtl) {
        WesternFormatters.formatReceiptMoneyBidi(amount, amounts.txCurrency, lang)
    } else moneyText(amount)

    private fun buildText(): String {
        if (!amounts.canIssueDocument) return ""
        val sb = StringBuilder()
        summaryNotice?.let { sb.appendLine(it) }
        if (storeName.isNotBlank()) sb.appendLine(storeName)
        if (contact.isNotBlank()) sb.appendLine(contact)
        if (taxNumber.isNotBlank()) sb.appendLine("${lang.tr("الرقم الضريبي", "Tax number")}: $taxNumber")
        sb.appendLine("--------------------------------")
        sb.appendLine("$title: $number")
        delivery?.let { sb.appendLine(it) }
        if (date.isNotBlank()) sb.appendLine("${lang.tr("التاريخ", "Date")}: $date")
        if (customer.isNotBlank()) sb.appendLine("${lang.tr("الزبون", "Customer")}: $customer")
        if (cashier.isNotBlank()) sb.appendLine("${lang.tr("الكاشير", "Cashier")}: $cashier")
        sb.appendLine("--------------------------------")
        lines.forEachIndexed { index, line ->
            val quantity = WesternFormatters.formatQuantity(line.quantity)
            val hasProse = amounts.txCurrency.isNullOrBlank() || listOf(line.unitPrice, line.lineTotal).any {
                it.signum() < 0 && WesternFormatters.isSubCent(it)
            }
            val calculation = if (lang.isRtl && hasProse) {
                "(${expression(quantity)} × ${fmtMoney(line.unitPrice)}) = ${fmtMoney(line.lineTotal)}"
            } else expression("($quantity × ${moneyText(line.unitPrice)}) = ${moneyText(line.lineTotal)}")
            sb.appendLine("${index + 1}. ${line.productName} $calculation${line.unitSuffix}")
        }
        if (lines.isNotEmpty()) sb.appendLine("--------------------------------")
        sb.append(footer)
        return sb.toString().trim()
    }

    private fun buildFooter(): String {
        if (!amounts.canIssueDocument) return ""
        val sb = StringBuilder()
        val settledPaid = amounts.paidExact
        val remainingDue = amounts.remainingDueExact
        val isPaidFull = amounts.isPaidInFull
        val isCashFull = amounts.isCashFull
        val isPartial = amounts.isPartial
        val isNeutralSettled = amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ||
            amounts.settlementKind == ReceiptSettlementKind.SETTLED_NO_PAYMENT ||
            amounts.isVoid

        val subtotal = amounts.subtotalExact
        val discount = amounts.discountExact
        val tax = amounts.taxExact
        val netTotal = amounts.netTotalExact
        val hasDiscount = discount.signum() > 0
        val hasTax = tax != null && tax.signum() > 0
        if (hasDiscount || hasTax) {
            sb.appendLine("${lang.tr("المجموع الفرعي", "Subtotal")}: ${fmtMoney(subtotal)}")
            if (hasTax) {
                sb.appendLine("${lang.tr("الضريبة", "Tax")}: ${fmtMoney(tax)}")
            }
            if (hasDiscount) {
                sb.appendLine("${lang.tr("الخصم", "Discount")}: ${fmtMoney(discount.negate())}")
            }
        }
        sb.appendLine("${lang.tr("الصافي المطلوب", "Net Total")}: ${fmtMoney(netTotal)}")

        fun appendIssueTender() {
            sb.appendLine("${lang.tr("المقبوض نقداً عند الإصدار", "Cash Tendered at Issue")}: ${fmtMoney(receipt.cashReceivedExact)}")
            if (receipt.changeReturnedExact.signum() > 0) {
                sb.appendLine("${lang.tr("الباقي للزبون عند الإصدار", "Change Returned at Issue")}: ${fmtMoney(receipt.changeReturnedExact)}")
            }
        }
        val directLocalCash = canShowDirectLocalCashTender(receipt, amounts)
        val isFullAmountPaid = settledPaid.compareTo(netTotal) >= 0
        if (isPaidFull) {
            val statusStr = when {
                isCashFull && amounts.hasReturns -> lang.tr("مدفوع نقداً ومرتجع (مسواة)", "Paid Cash & Returned (Settled)")
                isCashFull && !isFullAmountPaid && amounts.returnedExact == null -> lang.tr("مدفوع نقداً (مسواة)", "Paid Cash (Settled)")
                isCashFull -> lang.tr("مدفوع نقداً بالكامل", "Paid in Full (Cash)")
                amounts.hasReturns -> lang.tr("مدفوع ومرتجع (مسواة)", "Paid & Returned (Settled)")
                !isFullAmountPaid && amounts.returnedExact == null -> lang.tr("مدفوع (مسواة)", "Paid (Settled)")
                else -> lang.tr("مدفوع بالكامل", "Paid in Full")
            }
            if (!provisional) sb.appendLine("${lang.tr("الحالة", "Status")}: $statusStr")
            if (directLocalCash) {
                sb.appendLine("${lang.tr("المقبوض نقداً", "Cash Tendered")}: ${fmtMoney(receipt.cashReceivedExact)}")
                if (receipt.changeReturnedExact.signum() > 0) {
                    sb.appendLine("${lang.tr("الباقي للزبون", "Change Returned")}: ${fmtMoney(receipt.changeReturnedExact)}")
                }
            } else {
                sb.appendLine("${lang.tr("المدفوع", "Paid")}: ${fmtMoney(settledPaid)}")
                if (amounts.hasReturns && amounts.returnedExact != null) {
                    sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${fmtMoney(amounts.returnedExact)}")
                } else if (amounts.returnedExact == null && !isFullAmountPaid) {
                    sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${lang.tr("غير متاح", "Unavailable")}")
                }
                if (receipt.hasLocalTenderDetails && receipt.cashReceivedExact.signum() > 0) {
                    appendIssueTender()
                } else {
                    sb.appendLine("${lang.tr("المقبوض نقداً", "Cash Tendered")}: ${lang.tr("غير متاح", "Unavailable")}")
                    sb.appendLine("${lang.tr("الباقي للزبون", "Change Returned")}: ${lang.tr("غير متاح", "Unavailable")}")
                }
            }
        } else if (isNeutralSettled) {
            val statusStr = when {
                amounts.settlementKind == ReceiptSettlementKind.SETTLED_BY_RETURN ->
                    lang.tr("مرتجع بالكامل (غير مدفوع)", "Returned in Full (Unpaid)")
                amounts.isVoid -> lang.tr("فاتورة ملغاة", "Voided Invoice")
                else -> lang.tr("مسواة دون سداد", "Settled Without Payment")
            }
            if (!provisional) sb.appendLine("${lang.tr("الحالة", "Status")}: $statusStr")
            sb.appendLine("${lang.tr("المدفوع", "Paid")}: ${fmtMoney(settledPaid)}")
            sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${if (amounts.returnedExact != null) fmtMoney(amounts.returnedExact) else lang.tr("غير متاح", "Unavailable")}")
            sb.appendLine("${lang.tr("المتبقي بالذمة", "Balance Due on Account")}: ${fmtMoney(remainingDue)}")
        } else {
            val statusStr = when {
                isPartial && amounts.hasReturns -> lang.tr("سداد جزئي ومرتجع على حساب الزبون", "Partial Payment & Return — Balance on Account")
                isPartial -> lang.tr("سداد جزئي على حساب الزبون", "Partial Payment — Balance on Account")
                amounts.hasReturns -> lang.tr("ذمة آجلة مع مرتجع على حساب الزبون", "On Account — With Return")
                else -> lang.tr("ذمة آجلة على حساب الزبون", "Unpaid — On Customer Account")
            }
            if (!provisional) sb.appendLine("${lang.tr("الحالة", "Status")}: $statusStr")
            val localCashMatchesPaid = receipt.hasLocalTenderDetails && receipt.changeReturnedExact.signum() == 0 &&
                settledPaid.compareTo(receipt.cashReceivedExact) == 0
            if (localCashMatchesPaid) {
                if (receipt.cashReceivedExact.signum() > 0) {
                    sb.appendLine("${lang.tr("المدفوع عند الإصدار", "Cash Paid at Issue")}: ${fmtMoney(receipt.cashReceivedExact)}")
                }
            } else {
                if (settledPaid.signum() > 0) {
                    sb.appendLine("${lang.tr("المدفوع", "Paid")}: ${fmtMoney(settledPaid)}")
                }
                if (receipt.hasLocalTenderDetails && receipt.cashReceivedExact.signum() > 0) {
                    appendIssueTender()
                } else if (!receipt.hasLocalTenderDetails) {
                    sb.appendLine("${lang.tr("تفاصيل المقبوض والباقي", "Tender & Change")}: ${lang.tr("غير متاح", "Unavailable")}")
                }
            }
            if (amounts.hasReturns && amounts.returnedExact != null) {
                sb.appendLine("${lang.tr("المرتجع", "Returned")}: ${fmtMoney(amounts.returnedExact)}")
            }
            sb.appendLine("${lang.tr("المتبقي بالذمة", "Balance Due on Account")}: ${fmtMoney(remainingDue)}")
        }
        return sb.toString().trim()
    }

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

// ISO offset date-time for display only. Wire validators have different year and offset limits.
private val documentTimestamp = Regex(
    """([0-9]{4}|[+][0-9]{5,10}|-[0-9]{4,10})-([0-9]{2})-([0-9]{2})T""" +
        """((?:[01][0-9]|2[0-3]):[0-5][0-9])(?::([0-5][0-9])(?:\.[0-9]{0,9})?)?""" +
        """(?:[Zz]|([+-][0-9]{2})(?::([0-5][0-9])(?::([0-5][0-9]))?)?)"""
)

/** Keep the source offset explicit. A device zone must never change the posting day. */
internal fun displayDocumentDate(value: String): String {
    if ('T' !in value) return value
    val match = documentTimestamp.matchEntire(value) ?: return value
    val (yearText, month, day, clock, seconds, offsetHour, offsetMinute, offsetSecond) = match.destructured
    val year = yearText.toIntOrNull() ?: return value
    if (year !in -999999999..999999999 || (year == 0 && yearText.startsWith('-'))) return value

    // Use proleptic Gregorian dates, including year zero, without a calendar cutover.
    val lastDay = when (month.toInt()) {
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        1, 3, 5, 7, 8, 10, 12 -> 31
        else -> return value
    }
    if (day.toInt() !in 1..lastDay) return value

    val zone = if (offsetHour.isEmpty()) "UTC" else {
        val hours = offsetHour.drop(1).toInt()
        val minutes = offsetMinute.ifEmpty { "00" }
        val suffix = if (offsetSecond.isEmpty() || offsetSecond == "00") "" else ":$offsetSecond"
        if (hours > 18 || (hours == 18 && (minutes != "00" || suffix.isNotEmpty()))) return value
        if (hours == 0 && minutes == "00" && suffix.isEmpty()) "UTC" else "$offsetHour:$minutes$suffix"
    }
    val dateYear = when {
        year > 9999 -> "+$year"
        year < 0 -> "-" + (-year).toString().padStart(4, '0')
        else -> year.toString().padStart(4, '0')
    }
    val time = if (seconds.isEmpty() || seconds == "00") clock else "$clock:$seconds"
    return "$dateYear-$month-$day $time $zone"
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
    PAID,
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
                // PAID_CASH can include bank allocations. Only a local checkout proves cash at issue.
                paid.signum() > 0 -> ReceiptSettlementKind.PAID
                hasReturns -> ReceiptSettlementKind.SETTLED_BY_RETURN
                netTotal.signum() <= 0 -> ReceiptSettlementKind.PAID
                else -> ReceiptSettlementKind.SETTLED_NO_PAYMENT
            }
            paid.signum() > 0 || liveDetail.paymentStatus == "PARTIAL" -> ReceiptSettlementKind.PARTIAL
            else -> ReceiptSettlementKind.ON_CREDIT
        }
        else -> when {
            receipt.serverPaymentStatus == "ON_CREDIT" -> ReceiptSettlementKind.ON_CREDIT
            receipt.serverPaymentStatus == "PARTIAL" -> ReceiptSettlementKind.PARTIAL
            receipt.isPaidInFull || !hasRemaining -> when {
                lifecycle == ReceiptDocumentLifecycle.LOCAL && receipt.paymentStatus == InvoicePaymentStatus.PAID_CASH ->
                    ReceiptSettlementKind.PAID_CASH
                paid.signum() > 0 -> ReceiptSettlementKind.PAID
                hasReturns -> ReceiptSettlementKind.SETTLED_BY_RETURN
                netTotal.signum() <= 0 -> ReceiptSettlementKind.PAID
                else -> ReceiptSettlementKind.SETTLED_NO_PAYMENT
            }
            receipt.paymentStatus == InvoicePaymentStatus.PARTIAL -> ReceiptSettlementKind.PARTIAL
            else -> ReceiptSettlementKind.ON_CREDIT
        }
    }

    val isPaidFull = settlementKind == ReceiptSettlementKind.PAID_CASH ||
        settlementKind == ReceiptSettlementKind.PAID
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
        // Show the verified checkout total before tax even when the API subtotal includes tax.
        subtotalExact = if (receipt.isCapturedCheckout && receipt.taxExact != null &&
            receipt.discountExact.signum() == 0 && receipt.subtotalExact.compareTo(receipt.netTotalExact) == 0 &&
            (liveDetail == null || liveDetail.totalExact.compareTo(receipt.netTotalExact) == 0 &&
                liveDetail.taxExact.compareTo(receipt.taxExact) == 0 && liveDetail.discountExact.signum() == 0)
        ) receipt.netTotalExact.subtract(receipt.taxExact) else liveDetail?.subtotalExact ?: receipt.subtotalExact,
        discountExact = liveDetail?.discountExact ?: receipt.discountExact,
        taxExact = liveDetail?.taxExact ?: receipt.taxExact,
        netTotalExact = netTotal,
        paidExact = paid,
        returnedExact = returned,
        remainingDueExact = remaining
    )
}

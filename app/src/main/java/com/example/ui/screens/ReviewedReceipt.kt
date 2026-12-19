package com.example.ui.screens

import com.example.data.mobile.merchantread.LiveInvoiceRecord
import com.example.model.AppLanguage
import com.example.model.BusinessInfo
import com.example.model.InvoiceRecord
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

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
    lang: AppLanguage
) {
    private val thermal = detail?.thermalReceipt
    val amounts = resolveReceiptAmounts(receipt, detail)
    val number = detail?.invoiceNumber.nonBlank() ?: receipt.serverInvoiceNumber.nonBlank()
        ?: receipt.localReceiptNumber.nonBlank() ?: WesternFormatters.formatInvoiceCode(receipt.invoiceNumber)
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

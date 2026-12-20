package com.example.viewmodel

import com.example.data.PAYMENT_VERIFICATION_DENIED
import com.example.data.VerifiedPayment
import com.example.model.AppLanguage
import com.example.model.Customer
import com.example.model.CustomerTransaction
import com.example.model.Supplier
import com.example.model.SupplierBalance
import com.example.model.SupplierPayment
import com.example.ui.components.StitchBidiUtils
import java.math.BigDecimal

internal fun paymentProblem(message: String, lang: AppLanguage): String = when {
    message == PAYMENT_VERIFICATION_DENIED || message.contains("permission to verify") || message.contains("صلاحية التحقق") ->
        lang.tr("تحتاج إلى صلاحية التحقق من الدفعة. اطلب من صاحب المحل مراجعتها قبل إعادة المحاولة.",
            "You need permission to verify this payment. Ask the owner to check it before trying again.")
    message.contains("رصيد الصندوق غير كاف") ||
        message.contains("insufficient cash", ignoreCase = true) || message.contains("insufficient funds", ignoreCase = true) ||
        message.contains("enough cash in this drawer") -> lang.tr("رصيد الصندوق غير كافٍ للصرف.", "There isn’t enough cash in this drawer.")
    message.contains("forbidden", ignoreCase = true) || message.contains("permission", ignoreCase = true) || message.contains("صلاحية") ->
        lang.tr("ليست لديك صلاحية تسجيل هذه الدفعة.", "You don’t have permission to record this payment.")
    message.contains("allocation", ignoreCase = true) || message.contains("الفواتير") || message.contains("open bills") -> lang.tr("راجع رصيد الفواتير والمبالغ المرتبطة بها.", "Check the open bills and the amounts applied.")
    else -> lang.tr("لم نتأكد من تسجيل الدفعة. راجع الحركة قبل المحاولة من جديد.", "Payment unconfirmed. Check the account before trying again.")
}

private fun paymentConfirmation(
    supplier: Boolean,
    paid: BigDecimal,
    applied: BigDecimal,
    balance: BigDecimal?,
    currency: String
): PaymentCheckMessage {
    fun text(lang: AppLanguage): String {
        fun amount(value: BigDecimal) = StitchBidiUtils.formatHumanMoney2dp(value, currency, lang)
        val action = if (supplier) lang.tr("دفعت للمورّد", "Paid supplier") else lang.tr("قبضت من الزبون", "Collected")
        val allocation = when {
            applied.signum() == 0 -> lang.tr("غير مخصصة لفاتورة", "Unapplied")
            applied < paid -> lang.tr("المخصص ${amount(applied)}، غير المخصص ${amount(paid - applied)}",
                "Applied ${amount(applied)}, unapplied ${amount(paid - applied)}")
            else -> lang.tr("خُصصت بالكامل", "Fully applied")
        }
        val remaining = when {
            balance == null -> lang.tr("الرصيد غير متاح", "Balance unavailable")
            balance.signum() < 0 -> if (supplier) lang.tr("لنا عند المورّد", "Our credit") else lang.tr("للزبون", "Customer credit")
            balance.signum() > 0 -> if (supplier) lang.tr("بقي علينا", "We still owe") else lang.tr("بقي على الزبون", "Customer still owes")
            else -> lang.tr("الرصيد", "Balance")
        }
        return listOf("$action ${amount(paid)}", allocation, if (balance != null) "$remaining ${amount(balance.abs())}" else remaining)
            .joinToString(" · ")
    }
    return PaymentCheckMessage(text(AppLanguage.AR), text(AppLanguage.EN))
}

internal data class PaymentUpdate<T>(
    val selected: T?,
    val results: List<T>?,
    val message: PaymentCheckMessage?
)

internal fun TraderUiState.afterCustomerCollection(
    tx: CustomerTransaction,
    balance: BigDecimal?
): PaymentUpdate<Customer> {
    val current = customers.firstOrNull { it.id == tx.customerId }
    fun refreshed(party: Customer) =
        if (party.id == tx.customerId) (current ?: party).copy(balanceExact = balance) else party
    val message = if (selectedCustomerForDetail == null || selectedCustomerForDetail.id == tx.customerId) {
        paymentConfirmation(false, tx.creditExact, tx.allocatedAmountExact, balance, businessInfo.defaultCurrency)
    } else null
    return PaymentUpdate(selectedCustomerForDetail?.let(::refreshed), customerSearchResults?.map(::refreshed), message)
}

internal fun TraderUiState.afterSupplierPayment(
    payment: SupplierPayment,
    directory: List<Supplier>,
    offPageBalance: SupplierBalance?
): PaymentUpdate<Supplier> {
    val current = directory.firstOrNull { it.id == payment.supplierId }
    fun refreshed(party: Supplier) = if (party.id != payment.supplierId) party
        else current ?: party.withBalance(offPageBalance)
    val sameParty = selectedSupplierForDetail == null || selectedSupplierForDetail.id == payment.supplierId
    val message = if (sameParty && currentSession.canReadVendorBalances()) {
        paymentConfirmation(true, payment.amountExact, payment.allocatedAmountExact,
            if (current == null) offPageBalance?.net else current.netBalanceExact, businessInfo.defaultCurrency)
    } else null
    return PaymentUpdate(selectedSupplierForDetail?.let(::refreshed), supplierSearchResults?.map(::refreshed), message)
}

/** Only the verified party changes. Do not append an archived party or touch the editable form. */
internal fun TraderUiState.withVerifiedPayment(receipt: VerifiedPayment): TraderUiState = when (receipt) {
    is VerifiedPayment.Collection -> {
        fun refresh(row: Customer) = if (row.id == receipt.customerId) {
            row.copy(balanceExact = receipt.balance)
        } else row
        copy(
            selectedCustomerForDetail = selectedCustomerForDetail?.let(::refresh),
            customers = customers.map(::refresh),
            customerSearchResults = customerSearchResults?.map(::refresh)
        )
    }
    is VerifiedPayment.Disbursement -> {
        fun refresh(row: Supplier) = if (row.id == receipt.supplierId) row.withBalance(receipt.balance) else row
        copy(
            selectedSupplierForDetail = selectedSupplierForDetail?.let(::refresh),
            suppliers = suppliers.map(::refresh),
            supplierSearchResults = supplierSearchResults?.map(::refresh)
        )
    }
}

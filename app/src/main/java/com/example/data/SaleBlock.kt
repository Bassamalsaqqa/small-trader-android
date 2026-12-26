package com.example.data

import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import java.math.BigDecimal

/** Local admission for new sales. The server still authorizes each execution. */
internal enum class SaleBlock(val ar: String, val en: String) {
    POST(
        "لا يمكنك ترحيل المبيعات. لا تقبض نقدًا واطلب مساعدة المدير.",
        "You cannot post sales. Do not collect cash. Ask a manager."
    ),
    RECEIPT(
        "لا تقبض نقدًا. اطلب من المدير صلاحية تسجيل الدفعات وتخصيصها.",
        "Do not collect cash. Ask a manager for permission to record and allocate receipts."
    ),
    OFFLINE(
        "لا يمكنك تسجيل البيع دون اتصال. اتصل بالإنترنت وراجع الصلاحيات مع المدير.",
        "Offline sale unavailable. Reconnect and check permissions with a manager."
    ),
    OFFLINE_DISABLED(
        "لا تقبض نقدًا. البيع دون اتصال غير مفعّل. اتصل بالإنترنت للمتابعة.",
        "Do not collect cash. Offline sales are disabled. Reconnect to continue."
    ),
    OFFLINE_LEASE(
        "لا تقبض نقدًا. لا يوجد إذن صالح للبيع دون اتصال. اتصل بالإنترنت وجهّز البيع دون اتصال.",
        "Do not collect cash. Offline access is unavailable. Reconnect and prepare offline sales."
    ),
    OFFLINE_CHECKING(
        "انتظر قبل قبض النقد. نتحقّق من حدود البيع دون اتصال.",
        "Wait before collecting cash. Checking offline sales limits."
    ),
    OFFLINE_BUDGET(
        "لا تقبض نقدًا. تعذّر التحقّق من حدود البيع دون اتصال. اتصل بالإنترنت وتحقّق من المبيعات المحفوظة.",
        "Do not collect cash. Could not check offline sales limits. Reconnect and review saved sales."
    ),
    OFFLINE_COUNT(
        "لا تقبض نقدًا. بلغت الحدّ المسموح لعدد المبيعات دون اتصال. اتصل بالإنترنت للمتابعة.",
        "Do not collect cash. The maximum number of offline sales has been reached. Reconnect to continue."
    ),
    OFFLINE_AMOUNT(
        "لا تقبض نقدًا. مبلغ البيع يتجاوز الحدّ المتبقي دون اتصال. راجع السلة أو اتصل بالإنترنت.",
        "Do not collect cash. The sale amount exceeds the remaining offline limit. Review the basket or reconnect."
    ),
    OFFLINE_TAX(
        "لا تقبض نقدًا. ضريبة أحد الأصناف لا تطابق إذن البيع دون اتصال. راجع الضريبة أو اتصل بالإنترنت.",
        "Do not collect cash. An item's tax does not match the offline sales settings. Review the tax or reconnect."
    ),
    OFFLINE_CUSTOMER(
        "لا تقبض نقدًا. البيع دون اتصال للزبون النقدي فقط. اختيارك محفوظ. اتصل بالإنترنت للمتابعة.",
        "Do not collect cash. Offline sales are walk-in only. Your customer is still selected. Reconnect to continue."
    ),
    LIMIT(
        "تجاوز الإجمالي الحد الأقصى للفاتورة. قلّل الكميات قبل الدفع.",
        "The invoice total is too large. Reduce quantities before payment."
    ),
    TOTAL(
        "الإجمالي غير صالح. راجع الكميات والأسعار قبل الدفع.",
        "Invalid invoice total. Check quantities and prices before payment."
    );

    fun exception(): Exception {
        val message = "$ar | $en"
        return if (this == TOTAL || this == LIMIT) IllegalArgumentException(message) else SecurityException(message)
    }

    companion object {
        fun invalidTotal(amount: BigDecimal, precision: Int): SaleBlock? = when {
            amount > MoneyAmount.MAX_MAGNITUDE -> LIMIT
            !PaymentDecimalConsistency.fitsSaleTotal(amount, precision) -> TOTAL
            else -> null
        }

        fun missingGrant(grants: Set<String>, paid: Boolean, offline: Boolean = false): SaleBlock? = when {
            "sales.invoice.create" !in grants || "sales.invoice.post" !in grants -> POST
            paid && ("money.receipt.create" !in grants || "money.receipt.allocate" !in grants) -> RECEIPT
            // Offline lease admission also authorizes general lookup. Online own-event checks do not.
            offline && (!paid || "sales.invoice.view" !in grants || "money.receipt.view" !in grants) -> OFFLINE
            else -> null
        }
    }
}

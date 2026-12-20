package com.example.viewmodel

import com.example.data.PAYMENT_VERIFICATION_DENIED
import com.example.model.AppLanguage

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

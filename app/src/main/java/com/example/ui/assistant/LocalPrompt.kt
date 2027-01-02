package com.example.ui.assistant

import com.example.data.mobile.assistant.privatePayrollText
import com.example.data.mobile.assistant.MissingFact
import com.example.model.AppLanguage

/** Only a hint for a new form. Never use a typed name as an employee identifier. */
internal class AdvanceHint(val name: String, val amount: String)

internal enum class LocalPrompt { Payroll, Cheque, Expiry }

private val cheque = Regex("""^(?:شيك +(?:آجل|اجل|مؤجل)|post[ -]?dated +(?:cheque|check))(?:\s|[?؟]|$)""", RegexOption.IGNORE_CASE)
private val expiry = Regex("""(?:قديش قرب ينتهي|what expires soon|how much is expiring soon)[?؟]?""", RegexOption.IGNORE_CASE)

internal fun localPrompt(text: String, canCheckExpiry: Boolean): LocalPrompt? = when {
    privatePayrollText(text) -> LocalPrompt.Payroll
    cheque.containsMatchIn(text.trim()) -> LocalPrompt.Cheque
    canCheckExpiry && expiry.matches(text.trim()) -> LocalPrompt.Expiry
    else -> null
}

private val advanceAr = Regex("سلفة +ل([ء-غف-ي]{2,32}) +([٠-٩۰-۹0-9.٫]+)")
private val advanceEn = Regex("advance +([0-9٠-٩۰-۹.٫]+) +to +([a-z]{2,32})", RegexOption.IGNORE_CASE)
private val reservedNames = setOf("today", "tomorrow", "yesterday", "cash", "ils", "usd", "eur", "jod",
    "all", "staff", "employee", "employees", "اليوم", "غدا", "امس", "أمس", "الجميع", "لموظفين", "لدولار")

internal fun advanceHint(raw: String): AdvanceHint? {
    if (raw.length > 128) return null
    val text = raw.trim(' ')
    val arabic = advanceAr.matchEntire(text)
    val result = arabic ?: advanceEn.matchEntire(text) ?: return null
    val name = result.groupValues[if (arabic != null) 1 else 2]
    if (name.lowercase() in reservedNames) return null
    val digits = result.groupValues[if (arabic != null) 2 else 1]
    val whole = digits.takeWhile { it != '.' && it != '٫' }
    if (whole.length > 12 || (whole.length > 1 && whole.first().digitToInt() == 0)) return null
    val amount = normalizeAmount(digits, false) ?: return null
    return if (amount.toBigDecimal().signum() > 0) AdvanceHint(name, amount) else null
}

internal fun MissingFact.hint(lang: AppLanguage, reviewing: Boolean) = with(lang) {
    when (this@hint) {
        MissingFact.ExactCash -> if (reviewing) tr("عدّل المقبوض نقدًا واكتب المبلغ بالأرقام.",
            "Edit Cash received and enter the exact amount in digits.")
        else tr("من مين قبضت؟ اكتب المبلغ بالأرقام واسم الزبون.", "Who paid you? Enter the exact amount in digits and the customer’s name.")
        MissingFact.Approval -> if (reviewing)
            tr("الكلام وحده لا يعتمد البيع. تجاهل التصحيح وارجع للمراجعة، ثم تحقّق من التفاصيل قبل الاعتماد.",
                "Words alone cannot approve a sale. Discard the correction and return to review. Check the details before approving.")
        else tr("الكلام وحده لا يعتمد أي حركة. حضّر الطلب للمراجعة أولًا.",
            "Words alone cannot approve a transaction. Prepare a request for review first.")
        MissingFact.NoCollection, MissingFact.Credit -> if (reviewing)
            tr("المراجعة الحالية تشمل قبضًا نقديًا. لإجراء بيع آجل، ألغِ الطلب أولًا ثم افتح مسودة بيع للزبون.",
                "This review includes cash. For an unpaid sale, cancel this request first, then open a sale draft for the customer.")
        else tr("لم يُسجّل قبض. من هو الزبون وما الأصناف والكميات للبيع الآجل؟",
            "No payment recorded. Which customer, items and quantities are for the unpaid sale?")
        MissingFact.Direction -> tr("هل تقصد بيعًا، أم قبضًا، أم دفعًا، أم رصيدًا افتتاحيًا؟",
            "Do you mean a sale, a receipt, a payment or an opening balance?")
        MissingFact.PriceHistory -> tr("حدّد الزبون والصنف والوحدة بالضبط. سعر الرزمة لا ينطبق على الكرتونة.",
            "Specify the customer, item and exact unit. A ream price does not apply to a carton.")
    }
}

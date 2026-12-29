package com.example.data.mobile.assistant

/** Only a complete statement can ask the server to resolve unnamed accounts. */
internal class ShortCashStatement private constructor(
    val text: String,
    val action: MoneyAction,
    private val amount: String,
    private val arabic: Boolean
) {
    fun resolvedForm(review: Json): MoneyForm {
        val terms = review.obj("terms")
        val source = terms.obj("account").str("label")
        val target = terms.obj("counterparty").str("label")
        val description = terms.str("description")
        require(source.isNotBlank() && target.isNotBlank())
        if (action == MoneyAction.Transfer) {
            require(description == if (arabic) "تحويل داخلي" else "Internal transfer")
        } else {
            require(description == target && target in delivery)
        }
        // All edits after resolution use the ordinary exact-label form.
        return MoneyForm(action, amount, source, target)
    }

    companion object {
        private val delivery = setOf("توصيل", "Delivery", "delivery", "خدمات التوصيل والشحن", "Delivery & Shipping")
        private const val money = "([0-9٠-٩۰-۹.٫]{1,17})(?: (?:ils|شيكل|شواكل|₪))?"
        private const val cash = "(?:the )?(?:cash(?: drawer| box)?|cashbox|drawer|till)"
        private val patterns = listOf(
            Regex("حطّ? $money من (?:الصندوق|الدرج) (?:بالبنك|للبنك|إلى البنك|الى البنك)(?: اليوم)?") to MoneyAction.Transfer,
            Regex("(?:put|move|transfer) $money from $cash (?:in|into|to) (?:the )?bank(?: account)?(?: today)?") to MoneyAction.Transfer,
            Regex("دفعت $money توصيل من (?:الصندوق|الدرج)(?: اليوم)?") to MoneyAction.Expense,
            Regex("(?:i )?paid $money (?:for )?delivery from $cash(?: today)?") to MoneyAction.Expense
        )
        private val decimal = Regex("(?:0|[1-9][0-9]{0,13})(?:[.][0-9]{1,2})?")

        fun parse(input: String): ShortCashStatement? {
            val text = input.trim(' ')
            val lower = text.lowercase()
            for ((pattern, action) in patterns) {
                val match = pattern.matchEntire(lower) ?: continue
                val digits = match.groupValues[1].map {
                    when (it) {
                        '٫', '.' -> '.'
                        else -> it.digitToInt().digitToChar()
                    }
                }.joinToString("")
                if (!decimal.matches(digits) || digits.substringBefore('.').length > CASH_INTEGER_DIGITS) return null
                val amount = digits.toBigDecimal().setScale(2)
                if (amount.signum() <= 0) return null
                return ShortCashStatement(text, action, amount.toPlainString(), text.startsWith("حط"))
            }
            return null
        }
    }
}

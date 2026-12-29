package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.contract.StrictJsonString


/** Both explicit forms and complete short statements require the corresponding server grant. */
internal enum class MoneyAction(val key: String, val direction: String) {
    Receive("customer.receipt", "in"),
    Pay("vendor.payment", "out"),
    Expense("expense.cash", "out"),
    Transfer("account.transfer", "transfer");

    val allocates get() = this == Receive || this == Pay

    companion object {
        fun from(key: String) = entries.single { it.key == key }
    }
}

internal val Json.workflow get() = get("workflow_version") != null
internal fun Json.moneyAction() = MoneyAction.from(str("action"))

/** The digest covers the server's complete typed terms, including explicit JSON null. */
internal fun Json.verifyWork(expected: MoneyAction) {
    require(workflow && moneyAction() == expected)
    val terms = obj("terms")
    val commitment = Json(properties.filterKeys { it == "action" || it == "terms" })
    require(CanonicalJsonSerializer.computeDigest(commitment).value == str("review_digest"))
    require(terms.str("direction") == expected.direction && terms.str("currency") == "ILS")
    instant(terms.str("date") + "T00:00:00Z")
    val amount = terms.dec("amount")
    require(amount.signum() > 0)
    val allocations = terms.rows("allocations")
    if (!expected.allocates) {
        require(allocations.isEmpty() && terms["unallocated"] === StrictJsonNull)
        if (expected == MoneyAction.Transfer) {
            require(terms.obj("account")["id"] != terms.obj("counterparty")["id"])
        }
        return
    }
    if (allocations.isEmpty()) {
        require(terms["unallocated"] == terms["amount"])
    } else {
        val line = allocations.single()
        require(terms["unallocated"] == StrictJsonString("0.00") && line.dec("amount") == amount &&
            amount <= line.dec("outstanding"))
    }
}

internal const val CASH_INTEGER_DIGITS = 12

private val namePattern = Regex("""(?=.*[\p{L}\p{N}])[^"\p{C}<>]{1,120}""")

internal data class MoneyForm(
    val action: MoneyAction,
    val amount: String = "",
    val account: String = "",
    val party: String = "",
    val invoice: String = ""
) {
    fun instruction(arabic: Boolean): String? {
        fun quoted(name: String): String? {
            val clean = name.trim()
            if (!namePattern.matches(clean)) return null
            return "\"" + clean + "\""
        }
        val source = quoted(account) ?: return null
        val target = quoted(party) ?: return null
        if (amount.substringBefore('.').length > CASH_INTEGER_DIGITS || !AssistantSchema.Money(StrictJsonString(amount)) || amount.toBigDecimal().signum() <= 0) return null
        if (!action.allocates && invoice.isNotBlank()) return null
        val allocation = if (invoice.isBlank()) {
            if (arabic) "على الحساب" else "unallocated"
        } else {
            val number = quoted(invoice) ?: return null
            if (arabic) "لفاتورة $number" else "invoice $number"
        }
        if (arabic) return when (action) {
            MoneyAction.Receive -> "قبضت $amount شيكل نقدا من العميل $target في $source اليوم $allocation"
            MoneyAction.Pay -> "دفعت $amount شيكل نقدا للمورد $target من $source اليوم $allocation"
            MoneyAction.Expense -> "سجّل مصروف نقدي $amount شيكل لفئة $target من $source اليوم"
            MoneyAction.Transfer -> "سجّل تحويل داخلي $amount شيكل من $source إلى $target اليوم"
        }
        return when (action) {
            MoneyAction.Receive -> "Receive $amount ILS cash from customer $target into $source today $allocation"
            MoneyAction.Pay -> "Pay $amount ILS cash to supplier $target from $source today $allocation"
            MoneyAction.Expense -> "Record cash expense $amount ILS for $target from $source today"
            MoneyAction.Transfer -> "Record internal transfer $amount ILS from $source to $target today"
        }
    }

    fun verify(review: Json) {
        review.verifyWork(action)
        val terms = review.obj("terms")
        require(terms.str("amount") == amount && terms.obj("account").str("label") == account.trim() &&
            terms.obj("counterparty").str("label") == party.trim())
        if (action.allocates) {
            val rows = terms.rows("allocations")
            if (invoice.isBlank()) require(rows.isEmpty() && terms.str("unallocated") == amount)
            else require(rows.singleOrNull()?.str("label") == invoice.trim())
        }
    }
}

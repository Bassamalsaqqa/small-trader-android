package com.example.ui.screens

import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.toNullableString
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.model.PaymentAllocationInput
import com.example.model.SettlementTarget
import com.example.model.WesternFormatters
import java.math.BigDecimal

internal enum class PaymentParty(val tag: String, val document: String) {
    Customer("customer", "invoice"),
    Supplier("supplier", "purchase");

    fun allows(type: String) = type == document || type == "opening_trade_item"
}

internal val SettlementTarget.link: String get() = "$targetType:$targetId"

internal data class PaymentEntry(
    val amount: String,
    val note: String = "",
    val links: Map<String, String> = emptyMap(),
    val amountEdited: Boolean = false
) {
    fun linked(newLinks: Map<String, String>, minorUnits: Int): PaymentEntry {
        if (amountEdited) return copy(links = newLinks)
        // An untouched total follows the selected bills. Never raise a manually entered payment.
        val values = newLinks.values.map { cashValue(it, minorUnits) }
        val total = if (values.isEmpty() || values.any { it == null }) null
            else values.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)
        return copy(links = newLinks, amount = total?.cashText(minorUnits).orEmpty())
    }
}

internal fun BigDecimal.cashText(minorUnits: Int) = PaymentDecimalConsistency.cashEntryText(this, minorUnits)

internal fun cashValue(text: String, minorUnits: Int): BigDecimal? =
    WesternFormatters.parseMoneyInput(text, minOf(2, minorUnits))
        ?.takeIf { PaymentDecimalConsistency.fitsCashEntry(it, minorUnits) }
        ?.setScale(minorUnits)

// Pending commands predate the two-place cash input. Replay their exact original values.
internal fun BigDecimal.recoveryText(): String = stripTrailingZeros().let {
    it.setScale(maxOf(2, it.scale())).toPlainString()
}

/** Never drop a damaged link and turn a recovery into an unrelated advance. */
internal fun recoverPayment(
    draft: StrictJsonObject?,
    operation: String?,
    party: PaymentParty,
    id: String,
    currency: String,
    minorUnits: Int
): PaymentEntry? {
    if (operation.isNullOrBlank() || id.isBlank() || draft == null) return null
    val fields = draft.properties
    if (fields["${party.tag}_id"].toNullableString() != id) return null
    if ("currency" in fields && fields["currency"].toNullableString() != currency) return null
    fun storedAmount(row: StrictJsonObject, scale: Int = minorUnits): BigDecimal? =
        PaymentDecimalConsistency.parseAndValidateMonetaryAmount(row.properties["amount"].toNullableString(), scale)
            ?.takeIf { it.signum() > 0 }
    val amount = storedAmount(draft) ?: return null
    val note = when {
        "notes" in fields -> fields["notes"].toNullableString() ?: return null
        "note" in fields -> fields["note"].toNullableString() ?: return null
        else -> ""
    }
    val links = linkedMapOf<String, String>()
    var sum = BigDecimal.ZERO
    if ("allocations" in fields) {
        val allocations = fields["allocations"] as? StrictJsonArray ?: return null
        for (item in allocations.elements) {
            val row = item as? StrictJsonObject ?: return null
            val type = row.properties["target_type"].toNullableString() ?: return null
            val target = row.properties["target_id"].toNullableString() ?: return null
            val key = "$type:$target"
            if (!party.allows(type) || target.isBlank() || key in links) return null
            val applied = storedAmount(row, 6) ?: return null
            sum += applied
            if (sum > amount) return null
            links[key] = applied.recoveryText()
        }
    }
    return PaymentEntry(amount.recoveryText(), note, links, amountEdited = true)
}

internal data class LinkedPayment(
    val total: BigDecimal?,
    val requested: List<PaymentAllocationInput>,
    val invalid: Set<String>,
    val unavailable: Boolean
) {
    val allocated: BigDecimal = requested.fold(BigDecimal.ZERO) { sum, line -> sum + line.amountExact }
    val surplus = total?.minus(allocated)
    val ready = total != null && invalid.isEmpty() && !unavailable && allocated <= total
}

internal fun PaymentEntry.review(
    party: PaymentParty,
    targets: Map<String, SettlementTarget>,
    currency: String,
    minorUnits: Int,
    recovering: Boolean
): LinkedPayment {
    fun value(text: String, scale: Int): BigDecimal? = if (recovering) {
        PaymentDecimalConsistency.parseAndValidateMonetaryAmount(text, scale)?.takeIf { it.signum() > 0 }
    } else cashValue(text, minorUnits)
    val invalid = mutableSetOf<String>()
    val requested = mutableListOf<PaymentAllocationInput>()
    var unavailable = false
    for ((link, text) in links) {
        val type = link.substringBefore(':')
        val id = link.substringAfter(':', "")
        val payment = value(text, 6)
        val target = targets[link]
        when {
            !party.allows(type) || id.isBlank() -> unavailable = true
            // Posted bills can disappear from the open list while an acknowledgement is lost.
            !recovering && (target == null || target.currency != currency || target.currencyMinorUnits != minorUnits) ->
                unavailable = true
            payment == null || (!recovering && target != null && payment > target.remainingAmountExact) ->
                invalid += link
            else -> requested += PaymentAllocationInput(type, id, payment)
        }
    }
    return LinkedPayment(value(amount, minorUnits), requested, invalid, unavailable)
}

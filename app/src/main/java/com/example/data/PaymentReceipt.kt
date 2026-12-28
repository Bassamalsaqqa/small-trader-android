package com.example.data

import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.toNullableString
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.model.PaymentAllocationInput
import com.example.model.PaymentAllocationResult
import com.example.model.SupplierBalance
import java.math.BigDecimal

internal const val PAYMENT_VERIFICATION_DENIED = "Payment verification requires read access"

/** A verified payment is distinct from a missing payment, even when the balance is unavailable. */
sealed interface VerifiedPayment {
    class Collection(val customerId: String, val balance: BigDecimal?) : VerifiedPayment
    class Disbursement(val supplierId: String, val balance: SupplierBalance) : VerifiedPayment
}

internal enum class PaymentOrigin { NEW, RECOVERED, LOCAL_REPLAY }

internal data class PaymentReceipt(
    val source: StrictJsonObject,
    val id: String,
    val officialAmount: BigDecimal,
    val isAdvance: Boolean,
    val allocatedAmount: BigDecimal,
    val unallocatedAmount: BigDecimal,
    val allocations: List<PaymentAllocationResult>,
    val origin: PaymentOrigin = PaymentOrigin.NEW
)

private fun StrictJsonObject.text(key: String): String =
    checkNotNull(properties[key].toNullableString()?.takeIf { it.isNotBlank() }) { "Missing receipt field: $key" }

private fun StrictJsonObject.decimal(key: String): BigDecimal = checkNotNull(
    PaymentDecimalConsistency.parseAndValidateMonetaryAmount(properties[key].toNullableString(), 6)
) { "Invalid canonical payment field: $key" }

// Older receipts carried display fields only. Never replace a present, invalid exact field.
private fun StrictJsonObject.value(key: String): BigDecimal? = when {
    "${key}_exact" in properties -> decimal("${key}_exact")
    key in properties -> decimal(key)
    else -> null
}

private fun StrictJsonObject.identifier(supplier: Boolean): String {
    val alias = if (supplier) "voucher_id" else "receipt_id"
    val id = text(if ("id" in properties) "id" else alias)
    for (key in listOf("payment_id", alias)) {
        if (key in properties) check(text(key) == id) { "Conflicting payment IDs" }
    }
    check((if (supplier) "receipt_id" else "voucher_id") !in properties) { "Unexpected payment type" }
    return id
}

private fun StrictJsonObject.lines() = properties["allocations"]?.asArray()?.elements.orEmpty().map { it.asObject() }

/** A paid bill may no longer appear in the open list. Compare with the submitted lines, never that list. */
internal class SubmittedPayment(
    private val supplier: Boolean,
    val partyId: String,
    private val currency: String,
    private val amount: BigDecimal,
    private val bills: List<PaymentAllocationInput>
) {
    companion object {
        fun fromDraft(supplier: Boolean, payload: StrictJsonObject) = SubmittedPayment(
            supplier, payload.text(if (supplier) "supplier_id" else "customer_id"),
            payload.text("currency"), payload.decimal("amount"),
            payload.lines().map { PaymentAllocationInput(it.text("target_type"), it.text("target_id"), it.decimal("amount")) }
        )
    }

    val commandType get() = if (supplier) "supplier.payment" else "customer.payment"

    fun read(snapshot: StrictJsonObject, key: String, company: String): PaymentReceipt = with(snapshot) {
        requireReceiptCompany(company)
        if ("idempotency_key" in properties) check(text("idempotency_key") == key) { "Different payment key" }
        if ("command_type" in properties) check(text("command_type") == commandType.replace('.', '_')) { "Different payment type" }
        val id = identifier(supplier)
        check(properties["success"]?.asBoolean() != false) { "Unsuccessful payment" }
        val partyField = if (supplier) "supplier_id" else "customer_id"
        check(text(partyField) == partyId) { "Server returned payment for a different $partyField" }
        check((if (supplier) "customer_id" else "supplier_id") !in properties) { "Conflicting payment parties" }
        check(text("currency") == currency) { "Different payment currency" }

        val paid = checkNotNull(value("amount")) { "Missing payment amount" }
        val allocated = value("allocated_amount")
        val remainder = value("unallocated_amount")
        val applied = lines().map { row ->
            row.requireReceiptCompany(company)
            val exactKeys = listOf("amount_exact", "allocated_amount_exact").filter { it in row.properties }
            val keys = exactKeys.ifEmpty { listOf("amount", "allocated_amount").filter { it in row.properties } }
            val values = keys.map(row::decimal)
            val appliedAmount = checkNotNull(values.firstOrNull()) { "Missing payment allocation amount" }
            check(values.all { it.compareTo(appliedAmount) == 0 }) { "Conflicting payment allocation amounts" }
            PaymentAllocationResult(row.text("target_type"), row.text("target_id"), appliedAmount)
        }

        check(paid.signum() > 0 && paid.compareTo(amount) == 0) { "Different payment amount" }
        val remaining = bills.associateBy { it.targetType to it.targetId }.toMutableMap()
        check(remaining.size == bills.size && applied.size == bills.size) { "Different payment allocations" }
        var sum = BigDecimal.ZERO
        for (line in applied) {
            val expected = remaining.remove(line.targetType to line.targetId)
            check(expected != null && line.amountExact.compareTo(expected.amountExact) == 0) {
                "Different payment allocation"
            }
            sum += line.amountExact
        }
        check(sum <= paid && (allocated == null || allocated.compareTo(sum) == 0) &&
            (remainder == null || remainder.compareTo(paid - sum) == 0)) { "Inconsistent payment totals" }
        val advance = applied.isEmpty()
        check((properties["is_advance"]?.asBoolean() ?: advance) == advance) { "Inconsistent payment type" }
        PaymentReceipt(snapshot, id, paid, advance, allocated ?: sum, remainder ?: (paid - sum), applied)
    }
}

private fun StrictJsonObject.requireReceiptCompany(company: String) {
    check("company_id" !in properties || text("company_id") == company) { "Receipt company mismatch" }
}

/** A status lookup is authoritative only for the command and entity it names. */
private fun StrictJsonObject.confirmedResult(form: String, key: String, company: String): StrictJsonObject {
    requireReceiptCompany(company)
    check(text("idempotency_key") == key) { "Receipt status idempotency key mismatch" }
    check(text("command_type") == form) { "Receipt command mismatch" }
    val status = text("status").lowercase()
    check(status == "completed" || (form != "expense" && status == "found")) { "Command is not complete" }
    val response = properties["response_snapshot"]?.asObject()
    val result = properties["result"]?.asObject()
    check(response == null || result == null || response == result) { "Conflicting receipt results" }
    return checkNotNull(response ?: result) { "Missing authoritative receipt result" }
}

internal fun StrictJsonObject.expenseResult(key: String, company: String): StrictJsonObject {
    val snapshot = confirmedResult("expense", key, company)
    check(text("entity_type") == "expense") { "Different expense type" }
    check(text("entity_public_id") == snapshot.text("id")) { "Different expense ID" }
    check("outcome" !in properties || text("outcome") == "replay") { "Invalid expense lookup outcome" }
    check(properties["success"]?.asBoolean() != false) { "Unsuccessful expense lookup" }
    return snapshot
}

internal fun StrictJsonObject.paymentResult(form: String, key: String, company: String): StrictJsonObject {
    val supplier = form == "supplier_payment"
    val snapshot = confirmedResult(form, key, company)
    if ("entity_type" in properties) {
        check(text("entity_type") == if (supplier) "vendor_payment" else "customer_payment") { "Different payment type" }
    }
    if ("entity_public_id" in properties) {
        check(text("entity_public_id") == snapshot.identifier(supplier)) { "Different payment ID" }
    }
    return snapshot
}

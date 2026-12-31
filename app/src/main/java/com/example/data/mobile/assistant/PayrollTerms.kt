package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonNull
import java.math.BigDecimal

internal fun RecordAction.payrollGrants() = setOf("ai.assistant.use", "employees.view") + when (this) {
    RecordAction.Advance -> setOf("payroll.advance.manage", "money.cash.view")
    RecordAction.SalaryEntry -> setOf("payroll.salary.view", "payroll.salary.post")
    RecordAction.SalaryPayment -> setOf("payroll.salary.view", "payroll.salary.pay", "money.cash.view")
    else -> error("Not a payroll action")
}

internal val payrollSelectors = setOf("employee_code", "account", "salary_number", "advance_number")

internal fun Json.checkPayrollForm(action: RecordAction, prior: Json? = null) {
    for (key in payrollSelectors) {
        if (prior != null) require(this[key] == prior[key])
        optional(key)?.let { require(it.isNotBlank() && it.trim() == it && !forbiddenIdentityCharacters.containsMatchIn(it)) }
    }
    if (action != RecordAction.SalaryEntry) return
    require(businessDay(str("period_start")) <= businessDay(str("period_end")))
    require((optional("advance_amount") == null) == (optional("advance_number") == null))
    val earned = earnedSalary()
    require(earned.signum() > 0 && earned.precision() <= 14 && earned >= offset())
}

private fun Json.earnedSalary() = dec("base_salary") + dec("bonus") - dec("deduction")
private fun Json.offset() = optional("advance_amount")?.toBigDecimal() ?: BigDecimal.ZERO

private fun Json.payrollIds(): List<String> = listOf(obj("company").str("id"), obj("actor").str("id")) +
    listOf("employee", "account", "advance", "salary").mapNotNull { (obj("terms")[it] as? Json)?.str("id") }

internal fun Json.verifyPayroll(action: RecordAction, input: Json) {
    val terms = obj("terms")
    input.checkPayrollForm(action)
    require(terms["form"] == input && terms.str("currency") == "ILS")
    require(terms.obj("employee")["code"] == input["employee_code"])
    require(terms.obj("employee").validIdentityFields())
    val ids = payrollIds()
    require(ids.size == ids.distinct().size)
    if (action == RecordAction.SalaryEntry) {
        require(terms["account"] === StrictJsonNull && input.str("period_end") <= terms.str("date"))
        require(terms.dec("earned") == input.earnedSalary() && terms.dec("net") == input.earnedSalary() - input.offset())
    } else {
        require(terms.obj("account")["label"] == input["account"])
        require(terms["earned"] === StrictJsonNull && terms["net"] === StrictJsonNull)
    }
    for (key in listOf("salary", "advance")) {
        val number = input.optional(key + "_number")
        if (number == null) require(terms[key] === StrictJsonNull)
        else {
            val source = terms.obj(key)
            val applied = if (key == "advance") input.offset() else input.dec("amount")
            require(source.str("number") == number && source.dec("remaining") == source.dec("outstanding") - applied)
        }
    }
}

internal fun Json.verifyPayrollRevision(action: RecordAction, old: Json) {
    obj("form").checkPayrollForm(action, old.obj("form"))
    require(this["form"] != old["form"])
    for (key in listOf("employee", "date", "account")) require(this[key] == old[key])
    for (key in listOf("advance", "salary")) {
        require((this[key] as? Json)?.properties?.minus("remaining") == (old[key] as? Json)?.properties?.minus("remaining"))
    }
}

private fun Json.payrollIdDigest(id: String) =
    Canonical.computeDigest(mapOf("review_digest" to str("review_digest"), "id" to id)).value

internal fun Json.payrollExclusions() = payrollIds().map { payrollIdDigest(it) }

internal fun Json.payrollProof(): Body = mapOf(
    "action_digest" to Canonical.computeDigest(pick("action", "review_digest")).value,
    "target_digest" to Canonical.computeDigest(mapOf("id" to null, "number" to null)).value
)

internal fun Json.verifyPayrollReceipt(action: RecordAction, excluded: List<String>) {
    val counts = when (action) {
        RecordAction.Advance -> 4..4
        RecordAction.SalaryEntry -> 3..4
        RecordAction.SalaryPayment -> 5..5
        else -> error("Not a payroll receipt")
    }
    require(excluded.size in counts && excluded.distinct().size == excluded.size)
    require(payrollIdDigest(obj("record").str("id")) !in excluded && obj("record").validIdentityFields())
}

internal fun Json.verifyPayrollEvidence(proof: Json, lifecycle: String?, initialConfirmation: Boolean) {
    require(payrollProof() == proof.pick("action_digest", "target_digest"))
    require(instant(str("saved_at")) < instant(proof.str("expires_at")))
    require(lifecycle == "posted" || (!initialConfirmation && lifecycle == "reversed"))
}

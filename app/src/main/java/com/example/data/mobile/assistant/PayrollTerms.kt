package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonNull
import java.math.BigDecimal

internal fun RecordAction.payrollGrants() = setOf("ai.assistant.use", "employees.view") + when (this) {
    RecordAction.ReverseEntry -> setOf("payroll.salary.view", "payroll.salary.reverse")
    RecordAction.ReversePayment -> setOf("payroll.salary.view", "payroll.salary.reverse", "money.cash.view")
    RecordAction.Advance, RecordAction.ReverseAdvance -> setOf("payroll.advance.manage", "money.cash.view")
    RecordAction.SalaryEntry -> setOf("payroll.salary.view", "payroll.salary.post")
    RecordAction.SalaryPayment -> setOf("payroll.salary.view", "payroll.salary.pay", "money.cash.view")
    else -> error("Not a payroll action")
}

internal val payrollSelectors = setOf("employee_code", "account", "salary_number", "advance_number")

internal fun Json.checkPayrollForm(action: RecordAction, prior: Json? = null) {
    if (action.payrollReversal) {
        require(str("number").reportText(120) && str("reason").reportText(200))
        if (prior != null) require(this["number"] == prior["number"] && this["reason"] != prior["reason"])
        return
    }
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
    listOf("employee", "account", "advance", "salary", "source", "allocation").mapNotNull { (obj("terms")[it] as? Json)?.str("id") }

internal fun Json.verifyPayroll(action: RecordAction, input: Json) {
    val terms = obj("terms")
    input.checkPayrollForm(action)
    require(terms["form"] == input && terms.str("currency") == "ILS")
    if (action.payrollReversal) {
        val ids = payrollIds()
        require(ids.size == ids.distinct().size)
        terms.verifyReversal(action, input)
        return
    }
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
    if (action.payrollReversal) {
        require(properties - "form" == old.properties - "form")
        return
    }
    require(this["form"] != old["form"])
    for (key in listOf("employee", "date", "account")) require(this[key] == old[key])
    for (key in listOf("advance", "salary")) {
        require((this[key] as? Json)?.properties?.minus("remaining") == (old[key] as? Json)?.properties?.minus("remaining"))
    }
}

private fun Json.payrollIdDigest(id: String) =
    Canonical.computeDigest(mapOf("review_digest" to str("review_digest"), "id" to id)).value

internal fun Json.payrollExclusions() = payrollIds().map { payrollIdDigest(it) }

internal fun Json.actionDigest() = Canonical.computeDigest(pick("action", "review_digest")).value

internal fun Json.payrollProof(): Body = mapOf(
    "action_digest" to actionDigest(),
    "target_digest" to Canonical.computeDigest(mapOf("id" to null, "number" to
        if (RecordAction.from(str("action")).payrollReversal) ((this["terms"] as? Json)?.obj("source") ?: obj("record")).str("number")
        else null)).value
)

internal fun Json.verifyPayrollReceipt(action: RecordAction, excluded: List<String>) {
    val counts = when (action) {
        RecordAction.ReverseAdvance -> 5..5
        RecordAction.ReverseEntry -> 4..5
        RecordAction.ReversePayment -> 6..6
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
    require(lifecycle == "posted" || (!initialConfirmation && !RecordAction.from(str("action")).payrollReversal && lifecycle == "reversed"))
}

private fun Json.verifyReversal(action: RecordAction, input: Json) {
    val source = obj("source")
    require(source["number"] == input["number"] && businessDay(source.str("date")) <= businessDay(str("date")))
    require(obj("employee").validIdentityFields())
    val allocation = this["allocation"] as? Json
    if (allocation != null) require(allocation.str("number").reportText(120) && allocation.dec("amount").signum() > 0)
    if (action == RecordAction.ReverseEntry) {
        require(this["account"] === StrictJsonNull)
        val period = obj("period")
        require(businessDay(period.str("start")) <= businessDay(period.str("end")) && period.str("end") <= source.str("date"))
        require(dec("amount") + (allocation?.dec("amount") ?: BigDecimal.ZERO) == period.dec("earned"))
    } else {
        require(obj("account").validIdentityFields() && this["period"] === StrictJsonNull && dec("amount").signum() > 0)
        if (action == RecordAction.ReversePayment) require(allocation?.dec("amount") == dec("amount"))
        else require(this["allocation"] === StrictJsonNull)
    }
}

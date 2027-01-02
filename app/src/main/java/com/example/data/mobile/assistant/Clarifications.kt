package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonNull

internal object Clarifications {
    val handoff = fields("protocol_version" to equal(1), "request_key" to AssistantSchema.RequestId,
        "operation_ref" to AssistantSchema.RequestId, "review_ref" to AssistantSchema.RequestId,
        "revision" to integer(1..Int.MAX_VALUE), "review_digest" to AssistantSchema.Digest)
    private val entry = fields("id" to AssistantSchema.PublicId, "label" to AssistantSchema.Label,
        "code" to one({ it === StrictJsonNull }, text("""^(?=.*\S)[^\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]+(?![\s\S])""", 64)),
        "token" to text("[0-9]{10}[a-f0-9]{64}", 74))
    val choices = fields("protocol_version" to equal(1), "card_version" to equal(1),
        "kind" to equal("balance_choices"), "company" to AssistantSchema.NamedRecord, "actor" to AssistantSchema.NamedRecord,
        "role" to one(equal("customer"), equal("vendor")), "choices" to array(entry, 2..5, false),
        "expires_at" to AssistantSchema.Instant)
}

internal data class BalanceAccess(val customer: Long?, val vendor: Long?) {
    fun permits(role: String?, current: BalanceAccess): Boolean = when (role) {
        "customer" -> customer != null && customer == current.customer
        "vendor" -> vendor != null && vendor == current.vendor
        else -> customer != null && vendor != null && this == current
    }
}

// Identity, not display text, binds the tap. No choice token enters a Compose or saved-state value.
internal class BalanceOption(val label: String, val code: String?)
internal class BalanceList(val role: String, val options: List<BalanceOption>, val deadline: Long)

internal class BalanceSelection(val question: String, reply: Reply, elapsed: Long, grants: Set<String>, val history: Boolean = false) {
    private val rows = reply.card.rows("choices")
    val visible: BalanceList
    init {
        val role = reply.card.str("role")
        val required = if (role == "customer") listOf("customers.view", "reports.sales.view")
            else listOf("vendors.view", "vendors.statement.view", "reports.purchases.view", "purchasing.cost.view")
        require("ai.assistant.use" in grants && grants.containsAll(required))
        val lifetime = instant(reply.card.str("expires_at")) - reply.observed
        require(lifetime in 1..300_000)
        require(rows.distinctBy { it.str("id") }.size == rows.size && rows.distinctBy { it.str("token") }.size == rows.size)
        val options = rows.map { BalanceOption(it.str("label"), it.optional("code")) }
        require(options.distinctBy { it.label.trim().lowercase() to it.code.orEmpty().trim().lowercase() }.size == rows.size)
        visible = BalanceList(role, options, elapsed + lifetime)
    }

    fun select(api: AssistantClient, option: BalanceOption, now: Long): Reply {
        check(now < visible.deadline)
        val row = rows[visible.options.indexOf(option).also { require(it >= 0) }]
        val reply = api.profile(Profile.Ask, mapOf("text" to question), balanceChoices = true, selection = row.str("token"), history = history)
        require(reply.card.obj("record") == recordJson(row.pick("id", "label")))
        return reply
    }
}

internal fun Json.canBecomeDraft(manualPrice: Boolean): Boolean {
    val terms = obj("terms")
    return terms.str("discount") == "0.00" && terms.str("tax") == "0.00" &&
        terms.rows("lines").all { line ->
            line.str("discount") == "0.00" && line.str("tax") == "0.00" && line.str("tax_rate") == "0" &&
                !line.require("tax_inclusive").asBoolean() && (manualPrice || line.obj("basis").str("kind") == "catalogue")
        }
}

internal fun Json.verifyHandoff(source: Json) {
    require(str("kind") == "record_review" && str("action") == "sale.draft")
    require(str("operation_ref") != source.str("operation_ref") && str("review_ref") != source.str("review_ref") &&
        str("action_ref") != source.str("action_ref"))
    val old = source.obj("terms")
    val next = obj("terms")
    val form = next.obj("form")
    require(form["due_date"] === StrictJsonNull && form["customer"] == old.obj("customer")["label"] &&
        form["warehouse"] == old.obj("warehouse")["label"])
    require(old["business_date"] == next["issue_date"] && old["customer"] == next["customer"] &&
        old["warehouse"] == next["warehouse"] && old["currency"] == next["currency"] &&
        old["total"] == next["total"] && old["total"] == next["subtotal"] && next.str("tax_amount") == "0.00")
    val before = old.rows("lines")
    val after = next.rows("lines")
    val inputs = form.rows("lines")
    require(before.size == after.size && after.size == inputs.size)
    before.forEachIndexed { i, line ->
        val item = after[i]
        require(line["product"] == item["product"] && line["unit"] == item["unit"] &&
            line["quantity"] == item["quantity"] && line["unit_price"] == item["unit_price"] &&
            line["line_total"] == item["total"] && item["tax"] === StrictJsonNull && item.str("tax_amount") == "0.00")
        require(inputs[i]["product"] == line.obj("product")["label"] && inputs[i]["quantity"] == line["quantity"])
        require(item.str("basis") == if (line.obj("basis").str("kind") == "catalogue") "catalogue" else "manual")
    }
}

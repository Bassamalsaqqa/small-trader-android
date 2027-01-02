package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.session.SessionValidation
import java.math.BigDecimal
import java.math.RoundingMode.HALF_UP

internal typealias Json = StrictJsonObject
internal typealias Body = Map<String, Any>
internal typealias Rule = (StrictJsonElement) -> Boolean

internal fun equal(expected: Any): Rule = { value ->
    when (value) {
        is StrictJsonBoolean -> value.value == expected
        is StrictJsonString -> value.value == expected
        is StrictJsonNumber -> value.asInt() == expected
        else -> false
    }
}

internal fun every(vararg rules: Rule): Rule = { value -> rules.all { it(value) } }
internal fun negate(rule: Rule): Rule = { !rule(it) }
internal fun implies(condition: Rule, rule: Rule): Rule = { !condition(it) || rule(it) }
internal fun property(key: String, rule: Rule, required: Boolean): Rule = { value ->
    value is Json && (value[key]?.let(rule) ?: !required)
}

internal fun one(vararg rules: Rule): Rule = { value -> rules.count { it(value) } == 1 }
internal val boolean: Rule = { it is StrictJsonBoolean }
internal fun integer(range: IntRange): Rule = { it is StrictJsonNumber && it.asInt() in range }
internal fun text(pattern: String, limit: Int): Rule {
    val regex = Regex(pattern)
    return { it is StrictJsonString && it.value.length <= 65536 &&
        it.value.codePointCount(0, it.value.length) <= limit && regex.matches(it.value) }
}
internal fun stringChoices(vararg choices: List<String>): Rule = { value ->
    value is StrictJsonArray && value.elements.all { it is StrictJsonString } &&
        value.elements.map { it.asString() } in choices
}
internal fun array(item: Rule, size: IntRange, unique: Boolean): Rule = {
    it is StrictJsonArray && it.size in size && it.elements.all(item) &&
        (!unique || it.elements.distinct().size == it.size)
}
internal fun fields(vararg definitions: Pair<String, Rule>, optional: Set<String> = emptySet(), minimum: Int = 0): Rule {
    val rules = definitions.toMap()
    val required = rules.keys - optional
    return { obj -> obj is Json && obj.properties.size >= minimum && obj.properties.keys.containsAll(required) &&
        obj.properties.all { (name, value) -> rules[name]?.invoke(value) == true } }
}

internal fun withRequiredName(rule: Rule): Rule = {
    it is Json && rule(it) && (it.optional("name_ar") != null || it.optional("name_en") != null)
}

internal fun Json.str(key: String) = require(key).asString()
internal fun Json.obj(key: String) = require(key).asObject()
internal fun Json.rows(key: String) = require(key).asArray().elements.map { it.asObject() }
internal fun Json.strings(key: String) = require(key).asArray().elements.map { it.asString() }
internal fun Json.dec(key: String) = str(key).toBigDecimal()
internal fun Json.pick(vararg keys: String): Body = keys.associateWith { require(it).plain() }
internal fun StrictJsonElement.plain(): Any = when (this) {
    is Json -> properties.mapValues { it.value.plain() }
    is StrictJsonArray -> elements.map { it.plain() }
    is StrictJsonString -> value
    is StrictJsonBoolean -> value
    is StrictJsonNumber -> asLong()
    StrictJsonNull -> error("Unexpected null")
}
internal fun instant(value: String): Long {
    require(AssistantSchema.Instant(StrictJsonString(value)))
    return SessionValidation.parseRfc3339ToEpochMs(value)
}

internal fun Json.verifySale() {
    val terms = obj("terms")
    require(CanonicalJsonSerializer.computeDigest(terms.plain()).value == str("review_digest"))
    val date = terms.str("business_date")
    instant(date + "T00:00:00Z")
    val lines = terms.rows("lines")
    require(lines.distinctBy { it.str("line_ref") }.size == lines.size)
    val offers = mutableSetOf<String>()
    var total = BigDecimal.ZERO
    var tax = BigDecimal.ZERO
    for (line in lines) {
        val basis = line.obj("basis")
        val offer = line["offer"]?.asObject()
        if (offer != null) require(offers.add(offer.str("choice_ref")))
        for (prior in listOfNotNull(offer, basis)) {
            val source = prior["source"]?.asObject() ?: continue
            instant(source.str("source_date") + "T00:00:00Z")
            require(source.str("source_date") <= date &&
                source.str("customer_id") == terms.obj("customer").str("id") &&
                source.str("product_id") == line.obj("product").str("id") &&
                source.str("unit_id") == line.obj("unit").str("id") &&
                source.str("unit_label") == line.obj("unit").str("label") &&
                source.dec("conversion").compareTo(line.dec("conversion")) == 0 &&
                source.str("currency") == terms.str("currency"))
            if (prior === basis) require(source.str("unit_price") == line.str("unit_price"))
        }
        val base = (line.dec("quantity") * line.dec("conversion")).setScale(6, java.math.RoundingMode.UNNECESSARY)
        require(base.signum() > 0 && base.precision() <= 20)
        val net = (line.dec("quantity") * line.dec("unit_price")).setScale(2, HALF_UP)
        val rate = line.dec("tax_rate").movePointLeft(2)
        val inclusive = line.require("tax_inclusive").asBoolean()
        val amount = if (inclusive) net - net.divide(BigDecimal.ONE + rate, 2, HALF_UP)
            else (net * rate).setScale(2, HALF_UP)
        val gross = if (inclusive) net else net + amount
        require(line.dec("tax") == amount && line.dec("line_total") == gross)
        total += gross
        tax += amount
    }
    val paid = terms.dec("cash_received")
    require(total == terms.dec("total") && tax == terms.dec("tax") &&
        paid.signum() > 0 && paid < total && total - paid == terms.dec("due"))
}

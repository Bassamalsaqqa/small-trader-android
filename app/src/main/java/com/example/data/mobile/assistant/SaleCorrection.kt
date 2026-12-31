package com.example.data.mobile.assistant

// Match only complete corrections to a single line of the visible review.
// The server must issue new terms before the merchant can authorize them.
private val priceEn = Regex("Use the last ([A-Za-z]+) price for (.+)", RegexOption.IGNORE_CASE)
private val priceAr = Regex("خلّ?ي ال([ء-غف-ي]+) بآخر سعر بعناه (ل.+)")
private val quantityEdit = Regex("""(?:قصدي|I meant) ([\p{L}0-9]+) ([\p{L}]+) (?:مش|not) ([\p{L}0-9]+)""", RegexOption.IGNORE_CASE)
private val cashEdit = Regex("""(?:قبضت|cash received) ((?:0|[1-9][0-9]{0,13})(?:\.[0-9]{1,2})?)(?: ILS| شيكل)?""", RegexOption.IGNORE_CASE)
private val unitNames = listOf(
    setOf("ream", "reams", "رزمة", "رزم"), setOf("box", "boxes", "علبة", "علب"),
    setOf("carton", "cartons", "كرتونة", "كراتين"), setOf("piece", "pieces", "قطعة", "قطع", "حبة", "حبات"),
    setOf("kg", "kilogram", "kilograms", "كيلو", "كيلوغرام"), setOf("litre", "liter", "litres", "liters", "لتر", "لترات"),
    setOf("صندوق", "صناديق"), setOf("كيس", "أكياس"), setOf("بكيت", "بكيتات")
)
private val numbers = listOf("واحد واحدة وحدة", "تنين اتنين اثنين ثنتين", "ثلاث ثلاثة تلات تلاتة",
    "أربع اربع أربعة اربعة", "خمس خمسة", "ست ستة", "سبع سبعة", "ثمان ثمانية تمان تمانية", "تسع تسعة", "عشر عشرة")
    .flatMapIndexed { index, words -> words.split(' ').map { it to (index + 1).toString() } }.toMap() + mapOf(
        "عشرين" to "20", "ثلاثين" to "30", "أربعين" to "40", "خمسين" to "50", "ستين" to "60",
        "سبعين" to "70", "ثمانين" to "80", "تسعين" to "90", "مية" to "100", "مئة" to "100", "ميتين" to "200"
    )
private val positiveInteger = Regex("[1-9][0-9]{0,13}")

internal fun saleCorrection(card: Json, raw: String): Body? {
    if (raw.length !in 1..128 || raw.any { it.isISOControl() || it.category == CharCategory.FORMAT }) return null
    val text = raw.trim(' ')
    val terms = card.obj("terms")
    fun line(unit: String): Json? {
        val names = unitNames.firstOrNull { unit.lowercase() in it } ?: setOf(unit.lowercase())
        return terms.rows("lines").singleOrNull { it.obj("unit").str("label").lowercase() in names }
    }
    val arabic = priceAr.matchEntire(text)
    (arabic ?: priceEn.matchEntire(text))?.let { match ->
        val customer = terms.obj("customer").str("label")
        val expected = if (arabic == null) customer else "ل" + if (customer.startsWith("ال")) customer.drop(1) else customer
        if (match.groupValues[2] != expected) return null
        val offer = line(match.groupValues[1])?.get("offer")?.asObject() ?: return null
        return offer.pick("choice_ref") + ("kind" to "choose")
    }
    val digits = text.map {
        when (it) {
            in '٠'..'٩', in '۰'..'۹' -> it.digitToInt().digitToChar()
            '٫' -> '.'
            else -> it
        }
    }.joinToString("")
    cashEdit.matchEntire(digits)?.let {
        if (terms.str("currency") != "ILS") return null
        val cash = it.groupValues[1].toBigDecimal().setScale(2)
        if (cash.signum() <= 0 || cash >= terms.dec("total") || cash == terms.dec("cash_received")) return null
        return mapOf("kind" to "set_cash_received", "cash_received" to cash.toPlainString())
    }
    val match = quantityEdit.matchEntire(digits) ?: return null
    fun amount(i: Int) = match.groupValues[i].let { numbers[it] ?: it.takeIf(positiveInteger::matches) }
    val next = amount(1) ?: return null
    val old = amount(3) ?: return null
    val item = line(match.groupValues[2]) ?: return null
    if (old == next || item.dec("quantity").compareTo(old.toBigDecimal()) != 0) return null
    return item.pick("line_ref") + mapOf("kind" to "set_quantity", "quantity" to next)
}

// These fragments can only ask for missing facts. They never construct a payment or a sale.
internal enum class MissingFact { ExactCash, Approval, NoCollection, Credit, Direction, PriceHistory }

private val spacing = Regex("""[\s،,]+""")
private val marks = Regex("""[\u064B-\u065F\u0670]""")
private val incompleteDirection = Regex("""(?:سجل ل\p{L}+ (?:مية|مئة|[٠-٩0-9]+)|(?:record|put) (?:a hundred|one hundred|[0-9]+) for \p{L}+)""")
private val historyWithoutCustomer = Regex("""(?:بكم آخر مرة بعنا \p{L}+ ب(?:ال)?\p{L}+|(?:how much did we (?:last )?sell|what was the last price (?:for|of)) \p{L}+ (?:by the|per|a) \p{L}+(?: last time)?)""")

internal fun missingFact(input: String): MissingFact? {
    if (input.length !in 1..256) return null
    val text = input.trim().trimEnd('?', '؟', '.', '!').lowercase().replace(marks, "").replace(spacing, " ").trim()
    return when (text) {
        "قبضت مية إلا خمسة", "قبضت مية الا خمسة", "i received a hundred minus five", "received one hundred minus five",
        "i collected a hundred less five" -> MissingFact.ExactCash
        "موافق اعتمدها", "اعتمدها", "approve it", "yes approve it", "i agree approve it" -> MissingFact.Approval
        "بعتله مش قبضت منه", "بعت له مش قبضت منه", "i sold to him i didn't collect from him",
        "i sold to him not collected from him", "i sold to him i did not collect from him" -> MissingFact.NoCollection
        "بعته عالدفتر وما قبضت إشي", "بعته عالدفتر وما قبضت اشي", "اعملها نقدي لا خليها عالحساب",
        "make it cash no put it on account", "make it cash no put it on credit", "i sold on credit and received nothing",
        "sold on credit nothing received" -> MissingFact.Credit
        else -> when {
            incompleteDirection.matches(text) -> MissingFact.Direction
            historyWithoutCustomer.matches(text) -> MissingFact.PriceHistory
            else -> null
        }
    }
}

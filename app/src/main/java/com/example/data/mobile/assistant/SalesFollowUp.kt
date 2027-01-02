package com.example.data.mobile.assistant

/** A visible typed report grants one local question shortcut, never a command or approval. */
internal class SalesTurn private constructor(
    val source: Json, val currency: String?, private val base: String?, private val tick: Long, private val wall: Long
) {
    fun matchesCurrency(answer: Json): Boolean {
        val filter = currency ?: return true
        val rows = answer.rows("rows")
        val filters = rows.filter { it.str("label") in filterLabels }
        if (filters.isNotEmpty() && (filters.size != 1 || filters.single().str("value") != filter ||
                filters.single().optional("currency") != null)) return false
        return rows.all { row ->
            val code = row.optional("currency")
            code == null || code == filter ||
                (filters.size == 1 && code == base && row.str("label") in baseLabels)
        }
    }

    fun resolve(text: String, now: Long, wallNow: Long): String {
        if (now - tick !in 0L until 1_200_000L || wallNow - wall !in 0L until 1_200_000L) unavailable()
        return when {
            english.matches(text) -> "Sales last month" + (currency?.let { " in $it" } ?: "") + " after returns"
            arabic.matches(text) -> "كم بعنا الشهر الماضي" + (currency?.let { " $it" } ?: "") + " بعد المرتجعات؟"
            else -> unavailable()
        }
    }

    companion object {
        private val filterLabels = setOf("Transaction currency filter", "تصفية عملة المعاملة")
        // Account's sales summary includes shop-currency totals alongside the invoice currency.
        private val baseLabels = setOf("Sales after returns, including tax", "المبيعات بعد المرتجعات، شاملة الضريبة",
            "Tax-inclusive sales", "المبيعات شاملة الضريبة", "Returns", "المرتجعات", "Discounts", "الخصومات",
            "Tax-exclusive revenue", "الإيراد دون الضريبة", "Tax", "الضريبة")
        private val first = Regex("(?:sales this month(?: in ([a-z]{3}))?|كم بعنا هالشهر(?: ([a-z]{3}))?)[?؟]?", RegexOption.IGNORE_CASE)
        private val english = Regex("same as last month but after returns[?؟]?", RegexOption.IGNORE_CASE)
        private val arabic = Regex("نفس الشي الشهر الماضي بعد المرتجعات[?؟]?")
        fun unavailable(): Nothing = throw AssistantFailure("FOLLOW_UP_UNAVAILABLE")
        fun requireIndependent(text: String) {
            if (english.matches(text.trim()) || arabic.matches(text.trim())) unavailable()
        }

        fun from(text: String, card: Json, now: Long, wall: Long, base: String? = null): SalesTurn? {
            if (card.str("kind") != "insight" || card.str("metric") != "sales.summary") return null
            val match = first.matchEntire(text) ?: return null
            val currency = (match.groups[1] ?: match.groups[2])?.value?.uppercase()
            if (currency != null && currency !in setOf("ILS", "USD", "EUR", "JOD")) return null
            return SalesTurn(card, currency, base, now, wall).takeIf { it.matchesCurrency(card) }
        }
    }
}

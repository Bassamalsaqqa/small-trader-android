package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonString
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

internal const val HISTORY = "X-Assistant-Customer-History"
internal const val HISTORY_DURATION = 20 * 60_000L
internal val historyPermissions = setOf("ai.assistant.use", "customers.view", "reports.sales.view",
    "reports.money.view", "money.receipt.view")

// Let Laravel parse the name. Never use the text to identify a customer.
internal fun historyQuestion(text: String): Boolean {
    val question = text.trim().replace(Regex("\\s+"), " ").trimEnd('؟', '?', '.', '!')
    return question.substringBefore(' ') in setOf("قديش", "أديش", "اديش", "كم") &&
        Regex("[آا]خر مر[ةه]").containsMatchIn(question) && Regex("دفع ?(?:لي|لنا)$").containsMatchIn(question)
}

internal class CustomerHistory(val payment: String, val code: String?, val customer: Json,
    val currency: String, val revision: Long, val deadline: Long) {
    fun current(time: Long, access: Long?) = time < deadline && access == revision
}

internal fun customerCode(encoded: String?): String? {
    if (encoded == null || encoded.length !in 1..768 || !encoded.matches(Regex("(?:[a-zA-Z0-9._~-]|%[a-fA-F0-9]{2})+"))) return null
    val decoded = java.net.URLDecoder.decode(encoded, "UTF-8")
    return decoded.takeIf { '\uFFFD' !in it && StatementSchema.PartyCode(StrictJsonString(it)) }
}

internal fun previousStatement(today: String, code: String, currency: String): StatementQuery {
    val calendar = GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
        gregorianChange = java.util.Date(Long.MIN_VALUE)
        timeInMillis = businessDay(today)
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.DAY_OF_MONTH, -1)
    }
    fun day() = String.format(Locale.ROOT, "%04d-%02d-%02d", calendar.get(Calendar.YEAR),
        calendar.get(Calendar.MONTH) + 1, calendar.get(Calendar.DAY_OF_MONTH))
    val end = day()
    calendar.set(Calendar.DAY_OF_MONTH, 1)
    return StatementQuery("customers.statement", code, currency, day(), end)
}

internal enum class HistoryAction { STATEMENT, CORRECT, READ_ONLY }

internal fun historyAction(input: String): HistoryAction? {
    val text = input.trim().replace(Regex("\\s+"), " ").trimEnd('؟', '?', '.', '!').lowercase(Locale.ROOT)
    return when {
        text in setOf("طيب ابعتله كشف الشهر الماضي", "كشف الشهر الماضي", "last month's statement") -> HistoryAction.STATEMENT
        text in setOf("خلص بس ورجيني الكشف بدون ما تبعته", "بس ورجيني الكشف", "just show the statement") -> HistoryAction.READ_ONLY
        text.startsWith("لا استنى، قصدي ") || text.startsWith("قصدي ") || text.startsWith("i meant ") -> HistoryAction.CORRECT
        else -> null
    }
}

package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonNull

internal fun Json.verifyDirectory(action: RecordAction, input: Json) {
    require(input == obj("form") && input.str("code") == str("code"))
    val after = obj("after")
    if (action.newDirectory) {
        require(this["before"] === StrictJsonNull && input.properties - "code" == after.properties)
    } else {
        val original = obj("before").properties - "id"
        val changes = input.obj("changes").properties
        require(changes.isNotEmpty() && changes.all { (key, value) -> original[key] != value })
        require(original + changes == after.properties)
    }
}

internal fun Json.verifyQuote(action: RecordAction, input: Json) {
    require(input == obj("form") && str("effect") == "status_only_no_contact" && str("currency") == "ILS")
    val expected = when (action) {
        RecordAction.MarkSent -> "draft" to "sent"
        RecordAction.Reopen -> "sent" to "draft"
        RecordAction.Accept -> "sent" to "accepted"
        RecordAction.Reject -> "sent" to "rejected"
        else -> error("Unexpected quotation action")
    }
    require(str("before_status") == expected.first && str("after_status") == expected.second)
}

internal fun Json.verifyQuoteDate(action: RecordAction, today: String) {
    val source = obj("source")
    val issued = source.str("issue_date")
    val expires = source.optional("expiry_date")
    instant(issued + "T00:00:00Z")
    expires?.let { instant(it + "T00:00:00Z") }
    if (action == RecordAction.Accept || action == RecordAction.MarkSent) {
        if (issued > today || (expires != null && expires < today)) throw AssistantFailure("STALE_REVIEW")
    }
}

package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonString

internal fun validTranscript(card: Json, input: String): Boolean {
    val text = input.trim()
    fun spoken(value: String) = value.filterNot { it.isWhitespace() || it.category == CharCategory.FORMAT }
    if (missingFact(text) != null || ForgetShortcut.matches(text) || privatePayrollText(text) || spoken(text).isEmpty()) return false
    if (card.require("uncertain").asBoolean() && spoken(text) == spoken(card.str("text"))) return false
    return transcriptText(StrictJsonString(text))
}

internal fun Json.allows(profile: Profile) = profile.path in strings("actions")
internal fun Json.permitsMedia(purpose: String) = allows(Profile.MediaReview) &&
    purpose in strings("media") && rows("consent").singleOrNull { it.str("purpose") == purpose }
        ?.require("allowed")?.asBoolean() == true && (purpose != "audio" || allows(Profile.MediaAccept))

internal fun Json.validateCataloguePrice(currency: String) {
    val rows = rows("rows")
    require(rows.size == 3 && rows.all { it.str("value").isNotBlank() })
    require(rows.take(2).all { it["currency"] === com.example.data.mobile.contract.StrictJsonNull })
    val price = rows.last()
    val value = price.str("value")
    if (price["currency"] === com.example.data.mobile.contract.StrictJsonNull) {
        require(value == "No sale price set" || value == "سعر البيع غير محدد")
    } else {
        require(price.str("currency") == currency && value.matches(Regex("(0|[1-9][0-9]*)[.][0-9]{2}")))
    }
}

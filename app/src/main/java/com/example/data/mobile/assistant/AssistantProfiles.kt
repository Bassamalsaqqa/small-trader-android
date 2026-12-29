package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonString

internal fun validTranscript(card: Json, input: String): Boolean {
    val text = input.trim()
    fun spoken(value: String) = value.filterNot { it.isWhitespace() || it.category == CharCategory.FORMAT }
    if (spoken(text).isEmpty()) return false
    if (card.require("uncertain").asBoolean() && spoken(text) == spoken(card.str("text"))) return false
    return transcriptText(StrictJsonString(text))
}

internal fun Json.allows(profile: Profile) = profile.path in strings("actions")
internal fun Json.permitsMedia(purpose: String) = allows(Profile.MediaReview) &&
    purpose in strings("media") && rows("consent").singleOrNull { it.str("purpose") == purpose }
        ?.require("allowed")?.asBoolean() == true && (purpose != "audio" || allows(Profile.MediaAccept))

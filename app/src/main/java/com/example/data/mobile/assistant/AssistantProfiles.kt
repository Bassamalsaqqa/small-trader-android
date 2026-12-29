package com.example.data.mobile.assistant

internal fun Json.allows(profile: Profile) = profile.path in strings("actions")
internal fun Json.permitsMedia(purpose: String) = allows(Profile.MediaReview) &&
    purpose in strings("media") && rows("consent").singleOrNull { it.str("purpose") == purpose }
        ?.require("allowed")?.asBoolean() == true && (purpose != "audio" || allows(Profile.MediaAccept))

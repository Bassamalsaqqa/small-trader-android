package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonNull

internal val forbiddenIdentityCharacters = Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]")

internal fun Json.validIdentityFields(): Boolean = properties.all { (key, field) ->
    if (field === StrictJsonNull) key in setOf("phone", "job_title", "hire_date")
    else {
        val value = field.asString()
        value.isNotBlank() && value == value.trim() && !forbiddenIdentityCharacters.containsMatchIn(value) &&
            (key != "hire_date" || (value >= "1000-01-01" && runCatching { businessDay(value) }.isSuccess))
    }
}

internal fun Json.verifyEmployee(action: RecordAction, input: Json) {
    require(obj("form") == input && this["code"] == input["code"] && obj("after").validIdentityFields())
    val expected = if (action == RecordAction.EmployeeCreate) {
        require(this["before"] === StrictJsonNull)
        input.properties - "code"
    } else {
        val before = obj("before")
        val changes = input.obj("changes")
        require(before.validIdentityFields() && changes.properties.all { (key, value) -> before[key] != value })
        (before.properties - "id") + changes.properties
    }
    require(obj("after").properties == expected)
}

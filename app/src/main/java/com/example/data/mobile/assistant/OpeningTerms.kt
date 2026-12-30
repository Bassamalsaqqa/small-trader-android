package com.example.data.mobile.assistant

import java.text.Normalizer

internal fun RecordAction.canOpenBalance(grants: Set<String>): Boolean {
    if ("ai.assistant.use" !in grants || "settings.accounting.manage" !in grants) return false
    return when (this) {
        RecordAction.CustomerOpening -> "customers.manage" in grants && "customers.view" in grants
        RecordAction.VendorOpening -> "vendors.manage" in grants && "vendors.view" in grants && "purchasing.cost.view" in grants
        else -> false
    }
}

// The schema rejects unsafe separators. Also reject invisible selectors and non-NFC aliases.
private val hiddenOpeningText = Regex("""[\p{C}\u180B-\u180F\uFE00-\uFE0F\x{E0100}-\x{E01EF}]""")

private fun String.cleanOpeningText() = isNotBlank() && this == trim() &&
    Normalizer.isNormalized(this, Normalizer.Form.NFC) && !hiddenOpeningText.containsMatchIn(this)

internal fun Json.validOpeningForm(): Boolean = runCatching {
    instant(str("opening_date") + "T00:00:00Z")
    optional("due_date")?.let { instant(it + "T00:00:00Z") }
    listOfNotNull(str("party_code"), optional("original_reference")).all {
        it.cleanOpeningText()
    }
}.getOrDefault(false)

internal fun Json.verifyOpening(action: RecordAction, input: Json) {
    require(obj("form") == input && input.validOpeningForm())
    val customer = action == RecordAction.CustomerOpening
    require(str("currency") == "ILS")
    require(str("side") == if (customer) "customer" else "vendor")
    require(str("direction") == if (customer) "receivable" else "payable")
    require(obj("party")["code"] == input["party_code"])
    val label = obj("party").str("label")
    require(label.cleanOpeningText())
}

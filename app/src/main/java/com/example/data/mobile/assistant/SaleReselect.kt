package com.example.data.mobile.assistant

internal const val SALE_RESELECT = "X-Assistant-Sale-Reselect"
internal val reselectDiscovery = setOf("records/capabilities", "drafts/capabilities")
internal val reselectActions = mapOf(
    "records/revise" to "sale.draft",
    "drafts/prepare" to "sale.edit",
    "drafts/revise" to "sale.edit"
)

// Validate the extension separately so the ordinary closed request schemas stay strict.
internal fun Json.withoutReselection(path: String): Json {
    val mask = this["reselect_lines"] ?: return this
    require(reselectActions[path] == str("action"))
    val form = obj("form")
    val count = (if (path.startsWith("drafts/")) form.obj("proposed") else form).rows("lines").size
    val indices = mask.asArray().elements.map { it.asInt() }
    require(indices.isNotEmpty() && indices.all { it in 0..11 && it < count } &&
        indices.zipWithNext().all { (left, right) -> left < right })
    return Json(properties - "reselect_lines")
}

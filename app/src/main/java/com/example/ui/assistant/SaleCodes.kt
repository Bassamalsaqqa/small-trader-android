package com.example.ui.assistant

import androidx.compose.runtime.*
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.assistant.*
import com.example.data.mobile.contract.StrictJsonArray

/** Display hints only. Never substitute a code in a sealed form or a choice request. */
internal data class SaleCodes(
    val products: Map<String, String> = emptyMap(),
    val customers: Map<String, String> = emptyMap()
)
internal val LocalSaleCodes = compositionLocalOf { SaleCodes() }

private val generated = Regex("[0-7][0-9A-HJKMNP-TV-Z]{25}")
private fun safeCode(value: String?) = value?.takeIf {
    it.isNotBlank() && !generated.containsMatchIn(it) && it.none { ch -> ch.isISOControl() || ch.category == CharCategory.FORMAT }
}

internal data class SaleCaption(val text: String, val selectable: Boolean)

internal fun saleCaptions(labels: List<String>, field: String, codes: SaleCodes): List<SaleCaption> {
    if (field != "product" && field != "customer") return labels.map { SaleCaption(it, true) }
    // Account appends a public ID, then optionally a product SKU. Human labels can
    // contain the separator too. Never infer identity from an embedded segment.
    fun visible(value: String) = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC)
        .filterNot { it.category == CharCategory.FORMAT || it.isWhitespace() }.lowercase()
    data class Option(val name: String, val code: String?, val valid: Boolean) {
        val text = code?.let { name + " · " + isolate(it) } ?: name
    }
    val options = labels.map { label ->
        val parts = label.split(" · ")
        val markers = parts.indices.filter { generated.matches(parts[it]) }
        val i = markers.singleOrNull()
        when {
            markers.isEmpty() -> Option(label, null, true)
            i == null || i == 0 || (i != parts.lastIndex && (field != "product" || i != parts.lastIndex - 1)) ->
                Option(parts.filterNot { generated.matches(it) }.joinToString(" · "), null, false)
            else -> {
                val name = parts.take(i).joinToString(" · ")
                val code = if (field == "customer") codes.customers[parts[i]] else parts.getOrNull(i + 1)
                Option(name, safeCode(code), name.isNotBlank())
            }
        }
    }
    // A literal name can look just like a different name with its code appended.
    val captionCounts = options.groupingBy { visible(it.text) }.eachCount()
    return options.map { option ->
        val group = options.filter { visible(it.name) == visible(option.name) }
        val distinct = group.size == 1 || group.all { it.valid && it.code != null } &&
            group.distinctBy { it.code?.trim()?.lowercase() }.size == group.size
        SaleCaption(option.text, option.valid && distinct && captionCounts[visible(option.text)] == 1)
    }
}

internal fun Workspace.saleProductIds(): List<String> {
    val cash = card?.takeIf { it.optional("kind") == "review" }?.get("terms") as? Json
    val terms = records.card?.get("terms") as? Json
    val invoices = when (records.action) {
        RecordAction.Sale -> listOf(terms)
        RecordAction.EditSale -> listOf(records.origin?.before, terms?.get("before") as? Json, terms?.get("after") as? Json)
        RecordAction.CreditSale -> listOf(terms?.get("invoice") as? Json)
        else -> emptyList()
    }
    return (invoices + cash).filterNotNull().flatMap { invoice ->
        (invoice["lines"] as? StrictJsonArray)?.elements.orEmpty().mapNotNull { line ->
            ((line as? Json)?.get("product") as? Json)?.optional("id")
        }
    }.distinct()
}

internal fun uniqueCodes(rows: List<Pair<String, String?>>): Map<String, String> {
    val byId = rows.groupBy { it.first }
    val counts = rows.groupingBy { it.second?.trim()?.lowercase() }.eachCount()
    return byId.mapNotNull { (id, matches) ->
        val code = safeCode(matches.singleOrNull()?.second) ?: return@mapNotNull null
        if (counts[code.trim().lowercase()] == 1) id to code else null
    }.toMap()
}

@Composable
internal fun rememberSaleCodes(
    state: Workspace, repository: ProductionTraderRepository?, company: String, warehouse: String,
    customersAllowed: Boolean, authorized: () -> Boolean
): SaleCodes {
    if (repository == null || repository.companyId.value != company || !authorized() ||
        state.paused || state.stale || state.records.stale) return SaleCodes()
    val ids = remember(state.card, state.records) { state.saleProductIds() }
    val customers = if (customersAllowed && (ids.isNotEmpty() || state.card?.optional("field") == "customer")) {
        val rows by repository.customersFlow.collectAsState()
        remember(rows) { uniqueCodes(rows.map { it.id to it.code }) }
    } else emptyMap()
    return key(repository, state.card, state.records.card, state.records.origin) {
        val products = rememberProductCodes(company, warehouse, ids, authorized) {
            val batch = repository.lookupProductsByIds(ids, warehouse).getOrNull()
            if (batch == null || batch.companyId.value != company || batch.warehouseId.value != warehouse ||
                batch.requestedIds.map { it.value } != ids) emptyList()
            else ids.mapNotNull { id ->
                batch.productsById[id]?.takeIf { it.id.value == id }?.let { id to it.sku }
            }
        }
        SaleCodes(products, customers)
    }
}

// Reset synchronously on scope change, including while a previous lookup is completing.
@Composable
internal fun rememberProductCodes(
    company: String, warehouse: String, ids: List<String>, authorized: () -> Boolean,
    lookup: suspend () -> List<Pair<String, String?>>
): Map<String, String> {
    if (!authorized() || ids.isEmpty()) return emptyMap()
    return key(company, warehouse, ids) {
        var products by remember { mutableStateOf(emptyMap<String, String>()) }
        LaunchedEffect(Unit) {
            val rows = lookup()
            if (authorized()) products = uniqueCodes(rows.filter { it.first in ids })
        }
        products
    }
}

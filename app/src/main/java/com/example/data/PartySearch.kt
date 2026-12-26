package com.example.data

import com.example.model.Customer
import com.example.model.Supplier

/** Offline names, codes and phone numbers. A live result has already been matched by the server. */
internal class PartySearch(raw: String) {
    private val term = ProductSearch.normalize(raw)
    private val international = term.startsWith('+')
    private val digits = term.removePrefix("+")
        .takeIf { text -> text.all { it in '0'..'9' || it in " ().-" } }
        ?.filter { it in '0'..'9' }
        ?.takeIf { it.length >= 3 }

    fun matches(phone: String?, code: String?, names: List<String?>): Boolean {
        if (term.isEmpty()) return true
        if (ProductSearch.normalize(code.orEmpty()).contains(term)) return true
        if (names.any { it != null && ProductSearch.normalize(it).contains(term) }) return true
        val number = ProductSearch.normalize(phone.orEmpty())
        if (digits == null) return number.contains(term)
        val stored = number.filterNot { it in "+ ().-" }
        return if (international) stored.startsWith(digits) else stored.contains(digits)
    }

    fun matches(customer: Customer) = with(customer) {
        matches(phone, code, listOf(nameAr, nameEn, addressAr, addressEn))
    }

    fun matches(supplier: Supplier) = with(supplier) {
        matches(phone, code, listOf(nameAr, nameEn, companyAr, companyEn))
    }
}

class PartyPage<T>(
    val rows: List<T>,
    val hasMore: Boolean = false,
    val cursor: String? = null,
    internal val directoryRevision: Long? = null
)

package com.example.viewmodel

import com.example.data.CatalogCreation
import com.example.data.mobile.contract.ServerUlid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class CatalogForm {
    class Failure(val pendingKey: String?, val rejected: Boolean)

    var entry = CatalogEntry()
    private val _failure = MutableStateFlow<Failure?>(null)
    val failure = _failure.asStateFlow()

    // Keep the result on this form so a replacement dialog also sees a late reply.
    fun failed(input: CatalogCreation, rejected: Boolean) {
        if (rejected) entry = CatalogEntry(input)
        _failure.value = Failure(input.pendingKey, rejected)
    }
}

/** Lives only for this open form. Sent requests have their own encrypted recovery record. */
internal data class CatalogEntry(
    val ar: String = "",
    val en: String = "",
    val barcode: String = "",
    val unitId: ServerUlid? = null,
    val price: String = "",
    val cost: String = ""
) {
    constructor(saved: CatalogCreation) : this(saved.nameAr, saved.nameEn, saved.barcode, saved.unitId,
        saved.price.toPlainString(), saved.cost?.toPlainString().orEmpty())

    override fun toString() = "CatalogEntry(redacted)"
}

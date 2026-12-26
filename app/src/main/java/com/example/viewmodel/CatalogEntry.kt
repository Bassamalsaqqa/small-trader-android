package com.example.viewmodel

import com.example.data.CatalogCreation
import com.example.data.mobile.contract.ServerUlid

internal enum class CatalogSaveResult { SAVED, REJECTED, UNCONFIRMED }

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

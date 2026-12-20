package com.example.viewmodel

import com.example.data.mobile.contract.ServerUlid

/** Lives only for this open form. Sent requests have their own encrypted recovery record. */
internal data class CatalogEntry(
    val ar: String = "",
    val en: String = "",
    val barcode: String = "",
    val unitId: ServerUlid? = null,
    val price: String = "",
    val cost: String = ""
) {
    override fun toString() = "CatalogEntry(redacted)"
}

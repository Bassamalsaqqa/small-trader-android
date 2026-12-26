package com.example.data

import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonString
import java.math.BigDecimal
import java.math.RoundingMode

/** Only fields the live product command accepts. Opening stock is a separate business event. */
internal data class CatalogCreation(
    val nameAr: String,
    val nameEn: String,
    val barcode: String,
    val unitId: ServerUlid,
    val price: BigDecimal,
    val cost: BigDecimal?,
    // Local identity only. A stale retry must never become a new product submission.
    val pendingKey: String? = null
) {
    override fun toString() = "CatalogCreation(redacted)"

    fun bytes(): ByteArray {
        require(nameAr.isNotBlank() || nameEn.isNotBlank())
        require(nameAr.length <= 255 && nameEn.length <= 255 && barcode.length <= 128)
        fun money(value: BigDecimal): StrictJsonString {
            require(value.signum() >= 0 && value.precision() - value.scale() <= 14)
            return StrictJsonString(value.setScale(2, RoundingMode.UNNECESSARY).toPlainString())
        }
        val fields = mapOf(
            "name_ar" to StrictJsonString(nameAr.trim()),
            "name_en" to StrictJsonString(nameEn.trim()),
            "barcode" to StrictJsonString(barcode.trim()),
            "price_ils" to money(price),
            "base_unit_id" to StrictJsonString(unitId.value)
        ) + (cost?.let { mapOf("cost_ils" to money(it)) } ?: emptyMap())
        return CanonicalJsonSerializer.serializeToUtf8Bytes(StrictJsonObject(fields))
    }

    fun validateReceipt(response: StrictJsonObject): StrictJsonObject {
        val fields = response.properties
        ServerUlid.parse(fields.getValue("id").asString())
        check(fields.getValue("sku").asString().isNotBlank())
        check(fields.getValue("price_ils").asString().toBigDecimal().compareTo(price) == 0)
        check(fields.getValue("stock_count").asString().toBigDecimal().signum() == 0)
        return response
    }

    companion object {
        const val TYPE = "product_create"

        fun read(bytes: ByteArray, canViewCost: Boolean): CatalogCreation {
            val fields = StrictJsonParser.parseObject(bytes.decodeToString()).properties
            if (!canViewCost && "cost_ils" in fields) throw SecurityException("Product cost permission required")
            fun string(key: String) = fields.getValue(key).asString()
            val result = CatalogCreation(
                string("name_ar"), string("name_en"), string("barcode"),
                ServerUlid.parse(string("base_unit_id")), string("price_ils").toBigDecimal(),
                fields["cost_ils"]?.asString()?.toBigDecimal()
            )
            check(result.bytes().contentEquals(bytes))
            return result
        }
    }
}

internal data class CreatedCatalogProduct(val id: ServerUlid, val inCatalog: Boolean)

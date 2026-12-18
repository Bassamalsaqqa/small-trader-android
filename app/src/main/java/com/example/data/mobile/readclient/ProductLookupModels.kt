package com.example.data.mobile.readclient

import com.example.data.mobile.contract.CanonicalSerializationException
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.readclient.ValidationUtils.checkAllowedKeys
import com.example.data.mobile.readclient.ValidationUtils.requireArray
import com.example.data.mobile.readclient.ValidationUtils.requireObject
import com.example.data.mobile.readclient.ValidationUtils.requireString
import com.example.data.mobile.readclient.ValidationUtils.requireUlid
import com.example.data.mobile.readclient.ValidationUtils.validateDateTime
import java.net.URLEncoder
import java.util.Collections

/**
 * Strict bounded query for opt-in exact-ID warehouse-scoped product lookup:
 * `GET /api/mobile/v1/companies/{companyId}/products?ids=<ulid1,...>&warehouse_id=<ulid>`
 *
 * Enforces 1..30 distinct canonical Crockford ULIDs, required warehouse ULID,
 * and raw/decoded query bounds aligned with backend ProductController.
 */
class ProductLookupQuery(
    ids: List<ServerUlid>,
    val warehouseId: ServerUlid
) {
    val ids: List<ServerUlid> = Collections.unmodifiableList(ids.toList())

    init {
        require(this.ids.size in 1..MAX_LOOKUP_IDS) {
            "Exact-ID lookup requires 1..$MAX_LOOKUP_IDS product IDs, got ${this.ids.size}"
        }
        require(this.ids.distinct().size == this.ids.size) {
            "Duplicate product IDs are not allowed in exact-ID lookup"
        }
        val joined = this.ids.joinToString(",") { it.value }
        require(joined.length in ULID_LENGTH..MAX_DECODED_IDS_BYTES) {
            "Decoded ids parameter length must be $ULID_LENGTH..$MAX_DECODED_IDS_BYTES bytes, got ${joined.length}"
        }
        val encodedIdsLen = URLEncoder.encode(joined, "UTF-8").length
        require(encodedIdsLen in ULID_LENGTH..MAX_RAW_IDS_BYTES) {
            "Encoded ids parameter length must be $ULID_LENGTH..$MAX_RAW_IDS_BYTES bytes, got $encodedIdsLen"
        }
        val encodedWarehouseLen = URLEncoder.encode(warehouseId.value, "UTF-8").length
        require(encodedWarehouseLen in ULID_LENGTH..MAX_RAW_WAREHOUSE_BYTES) {
            "Encoded warehouse_id parameter length must be $ULID_LENGTH..$MAX_RAW_WAREHOUSE_BYTES bytes, got $encodedWarehouseLen"
        }
    }

    fun toQueryParams(): Map<String, String> {
        val map = LinkedHashMap<String, String>(2)
        map["ids"] = ids.joinToString(",") { it.value }
        map["warehouse_id"] = warehouseId.value
        return Collections.unmodifiableMap(map)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProductLookupQuery) return false
        return ids == other.ids && warehouseId == other.warehouseId
    }

    override fun hashCode(): Int {
        var result = ids.hashCode()
        result = 31 * result + warehouseId.hashCode()
        return result
    }

    override fun toString(): String =
        "ProductLookupQuery(idsCount=${ids.size}, warehouseId=$warehouseId)"

    companion object {
        const val MAX_LOOKUP_IDS = 30
        const val ULID_LENGTH = 26
        const val MAX_DECODED_IDS_BYTES = 809 // 30 * 26 + 29 commas
        const val MAX_RAW_IDS_BYTES = 867 // 30 * 26 + 29 * 3 (%2C)
        const val MAX_RAW_WAREHOUSE_BYTES = 78 // 26 * 3
        const val MAX_RAW_LOOKUP_QUERY_BYTES = 2048
    }
}

/**
 * Authoritative `lookup_context` block emitted by exact-ID warehouse-scoped product lookup.
 */
class ProductLookupContext(
    val mode: String,
    val schemaVersion: String,
    val warehouseId: ServerUlid,
    requestedIds: List<ServerUlid>
) {
    val requestedIds: List<ServerUlid> = Collections.unmodifiableList(requestedIds.toList())

    init {
        require(mode == MODE_EXACT_IDS) {
            "lookup_context.mode must be '$MODE_EXACT_IDS', got '$mode'"
        }
        require(schemaVersion == SCHEMA_VERSION_1) {
            "lookup_context.schema_version must be '$SCHEMA_VERSION_1', got '$schemaVersion'"
        }
        require(this.requestedIds.size in 1..ProductLookupQuery.MAX_LOOKUP_IDS) {
            "lookup_context.requested_ids must contain 1..${ProductLookupQuery.MAX_LOOKUP_IDS} items, got ${this.requestedIds.size}"
        }
        require(this.requestedIds.distinct().size == this.requestedIds.size) {
            "lookup_context.requested_ids must not contain duplicates"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProductLookupContext) return false
        return mode == other.mode &&
            schemaVersion == other.schemaVersion &&
            warehouseId == other.warehouseId &&
            requestedIds == other.requestedIds
    }

    override fun hashCode(): Int {
        var result = mode.hashCode()
        result = 31 * result + schemaVersion.hashCode()
        result = 31 * result + warehouseId.hashCode()
        result = 31 * result + requestedIds.hashCode()
        return result
    }

    override fun toString(): String =
        "ProductLookupContext(mode='$mode', schemaVersion='$schemaVersion', warehouseId=$warehouseId, requestedCount=${requestedIds.size})"

    companion object {
        const val MODE_EXACT_IDS = "exact_ids"
        const val SCHEMA_VERSION_1 = "1"
        private val ALLOWED_KEYS = setOf("mode", "schema_version", "warehouse_id", "requested_ids")

        fun fromStrictJson(obj: StrictJsonObject): ProductLookupContext {
            checkAllowedKeys(obj, ALLOWED_KEYS, "ProductLookupContext")

            val mode = requireString(obj, "mode", minLength = 1, maxLength = 32)
            if (mode != MODE_EXACT_IDS) {
                throw CanonicalSerializationException("lookup_context.mode must be '$MODE_EXACT_IDS', got '$mode'")
            }

            val schemaVersion = requireString(obj, "schema_version", minLength = 1, maxLength = 16)
            if (schemaVersion != SCHEMA_VERSION_1) {
                throw CanonicalSerializationException("lookup_context.schema_version must be '$SCHEMA_VERSION_1', got '$schemaVersion'")
            }

            val warehouseId = requireUlid(obj, "warehouse_id")

            val reqArray = requireArray(obj, "requested_ids")
            if (reqArray.size !in 1..ProductLookupQuery.MAX_LOOKUP_IDS) {
                throw CanonicalSerializationException(
                    "lookup_context.requested_ids must contain 1..${ProductLookupQuery.MAX_LOOKUP_IDS} items, got ${reqArray.size}"
                )
            }

            val parsedIds = ArrayList<ServerUlid>(reqArray.size)
            val seen = HashSet<ServerUlid>(reqArray.size)
            for (i in 0 until reqArray.size) {
                val raw = (reqArray[i] as? StrictJsonString)?.value
                    ?: throw CanonicalSerializationException("lookup_context.requested_ids[$i] must be a ULID string")
                if (!ServerUlid.isValid(raw)) {
                    throw CanonicalSerializationException("lookup_context.requested_ids[$i] must be a valid Crockford ULID, got '$raw'")
                }
                val ulid = ServerUlid.parse(raw)
                if (!seen.add(ulid)) {
                    throw CanonicalSerializationException("lookup_context.requested_ids contains duplicate ID '$raw'")
                }
                parsedIds.add(ulid)
            }

            return ProductLookupContext(
                mode = mode,
                schemaVersion = schemaVersion,
                warehouseId = warehouseId,
                requestedIds = parsedIds
            )
        }
    }
}

/**
 * Dedicated strict 4-key response DTO for opt-in exact-ID warehouse-scoped product lookup.
 *
 * Reuses [ProductCatalogItem.fromStrictJson] for item validation and fails closed on:
 * - Legacy 6-key catalog envelopes (old servers ignoring lookup params)
 * - Hybrid envelopes mixing `lookup_context` with `catalog_snapshot_version`/`next_cursor`/`has_more`
 * - Duplicate returned product IDs or unrequested product IDs outside `lookup_context.requested_ids`
 */
class ProductLookupResponse(
    val companyId: ServerUlid,
    val generatedAt: String,
    val lookupContext: ProductLookupContext,
    products: List<ProductCatalogItem>
) {
    val products: List<ProductCatalogItem> = Collections.unmodifiableList(products.toList())

    init {
        validateDateTime(generatedAt, "generated_at")
        require(this.products.size <= ProductLookupQuery.MAX_LOOKUP_IDS) {
            "Lookup products count ${this.products.size} exceeds max ${ProductLookupQuery.MAX_LOOKUP_IDS}"
        }
        val requestedSet = lookupContext.requestedIds.toSet()
        val seenIds = HashSet<ServerUlid>(this.products.size)
        for (item in this.products) {
            require(seenIds.add(item.id)) {
                "Duplicate product ID '${item.id}' in lookup response"
            }
            require(item.id in requestedSet) {
                "Unexpected unrequested product ID '${item.id}' in lookup response"
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProductLookupResponse) return false
        return companyId == other.companyId &&
            generatedAt == other.generatedAt &&
            lookupContext == other.lookupContext &&
            products == other.products
    }

    override fun hashCode(): Int {
        var result = companyId.hashCode()
        result = 31 * result + generatedAt.hashCode()
        result = 31 * result + lookupContext.hashCode()
        result = 31 * result + products.hashCode()
        return result
    }

    override fun toString(): String =
        "ProductLookupResponse(companyId=$companyId, generatedAt='$generatedAt', lookupContext=$lookupContext, productsCount=${products.size})"

    companion object {
        private val ALLOWED_KEYS = setOf("company_id", "generated_at", "lookup_context", "products")

        fun fromStrictJson(obj: StrictJsonObject): ProductLookupResponse {
            checkAllowedKeys(obj, ALLOWED_KEYS, "ProductLookupResponse")

            val companyId = requireUlid(obj, "company_id")
            val generatedAt = requireString(obj, "generated_at", minLength = 20, maxLength = 35)
            val lookupContext = ProductLookupContext.fromStrictJson(requireObject(obj, "lookup_context"))

            val productsArray = requireArray(obj, "products")
            if (productsArray.size > ProductLookupQuery.MAX_LOOKUP_IDS) {
                throw CanonicalSerializationException(
                    "Lookup products array length ${productsArray.size} exceeds maximum ${ProductLookupQuery.MAX_LOOKUP_IDS}"
                )
            }

            val requestedSet = lookupContext.requestedIds.toSet()
            val seenIds = HashSet<ServerUlid>(productsArray.size)
            val products = ArrayList<ProductCatalogItem>(productsArray.size)
            for (i in 0 until productsArray.size) {
                val pObj = productsArray[i] as? StrictJsonObject
                    ?: throw CanonicalSerializationException("products[$i] must be a JSON object")
                val item = ProductCatalogItem.fromStrictJson(pObj)
                if (!seenIds.add(item.id)) {
                    throw CanonicalSerializationException("Duplicate product ID '${item.id}' in lookup response")
                }
                if (item.id !in requestedSet) {
                    throw CanonicalSerializationException("Returned product ID '${item.id}' was not requested in lookup_context.requested_ids")
                }
                products.add(item)
            }

            return ProductLookupResponse(
                companyId = companyId,
                generatedAt = generatedAt,
                lookupContext = lookupContext,
                products = products
            )
        }

        fun parseVerified(
            obj: StrictJsonObject,
            expectedCompanyId: ServerUlid,
            expectedQuery: ProductLookupQuery
        ): ProductLookupResponse {
            val response = fromStrictJson(obj)
            if (response.companyId != expectedCompanyId) {
                throw CanonicalSerializationException("Tenant mismatch: response company_id does not match requested companyId")
            }
            if (response.lookupContext.warehouseId != expectedQuery.warehouseId) {
                throw CanonicalSerializationException("Warehouse mismatch: response lookup_context.warehouse_id does not match requested warehouseId")
            }
            if (response.lookupContext.requestedIds != expectedQuery.ids) {
                throw CanonicalSerializationException("Lookup mismatch: response lookup_context.requested_ids does not match requested ids")
            }
            return response
        }
    }
}

/**
 * Repository-level aggregated result of one or more bounded exact-ID warehouse-scoped lookups.
 * Preserves full [ProductCatalogItem] packaging units, conversion factors, taxes, and advisory stock
 * without flattening through the current-default-unit catalog mapper.
 */
class ProductLookupBatchResult(
    val companyId: ServerUlid,
    val warehouseId: ServerUlid,
    requestedIds: List<ServerUlid>,
    productsById: Map<String, ProductCatalogItem>
) {
    val requestedIds: List<ServerUlid> = Collections.unmodifiableList(requestedIds.toList())
    val productsById: Map<String, ProductCatalogItem> = Collections.unmodifiableMap(LinkedHashMap(productsById))

    init {
        require(this.requestedIds.isNotEmpty()) {
            "ProductLookupBatchResult requires at least one requested product ID"
        }
        require(this.requestedIds.distinct().size == this.requestedIds.size) {
            "ProductLookupBatchResult requestedIds must be distinct"
        }
        val requestedStrings = this.requestedIds.mapTo(HashSet()) { it.value }
        for ((key, item) in this.productsById) {
            require(key == item.id.value) {
                "ProductLookupBatchResult key '$key' does not match item id '${item.id.value}'"
            }
            require(key in requestedStrings) {
                "ProductLookupBatchResult contains unrequested product '$key'"
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProductLookupBatchResult) return false
        return companyId == other.companyId &&
            warehouseId == other.warehouseId &&
            requestedIds == other.requestedIds &&
            productsById == other.productsById
    }

    override fun hashCode(): Int {
        var result = companyId.hashCode()
        result = 31 * result + warehouseId.hashCode()
        result = 31 * result + requestedIds.hashCode()
        result = 31 * result + productsById.hashCode()
        return result
    }

    override fun toString(): String =
        "ProductLookupBatchResult(companyId=$companyId, warehouseId=$warehouseId, requestedCount=${requestedIds.size}, resolvedCount=${productsById.size})"
}

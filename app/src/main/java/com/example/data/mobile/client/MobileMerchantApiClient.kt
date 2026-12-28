package com.example.data.mobile.client

import com.example.model.ProductEditSnapshot
import com.example.model.CatalogDraft
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.PayloadDigest
import com.example.data.mobile.contract.NonnegativeDecimalQuantity
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonBoolean
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonElement
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.contract.v2.OfflineSaleLease
import com.example.data.mobile.readclient.BootstrapResponse
import com.example.data.mobile.readclient.EndpointSecurity
import com.example.data.mobile.readclient.CustomerDirectoryItem
import com.example.data.mobile.readclient.CustomerDirectoryResponse
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ProductCatalogItem
import com.example.data.mobile.readclient.ProductCatalogResponse
import com.example.data.mobile.readclient.ProductLookupQuery
import com.example.data.mobile.readclient.ProductLookupResponse
import com.example.data.mobile.readclient.ReadClientErrorResponse
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.readclient.http.HttpTransportException
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import com.example.model.PaymentAllocationInput
import com.example.model.WesternFormatters

private val MOBILE_COMPANY_PATH_REGEX = Regex("^/api/mobile/v[12]/companies/([0-7][0-9A-HJKMNP-TV-Z]{25})(?:/|\$)")

internal fun extractCompanyIdFromPath(path: String): String? =
    MOBILE_COMPANY_PATH_REGEX.find(path)?.groupValues?.getOrNull(1)

private val SAFE_AUTHORITATIVE_ERROR_CODE_REGEX = Regex("^[A-Z0-9_]{1,64}\$")

/**
 * Typed client for native Mobile V1 and V2 merchant domain endpoints.
 * All requests enforce strict endpoint security allowlisting, token authorization,
 * exact decimal serialization without floating point conversion, and safe error parsing.
 */
class MobileMerchantApiClient(
    private val transport: ReadClientTransport,
    val baseOrigin: String,
    private val tokenProvider: () -> String
) {

    private fun authHeaders(idempotencyKey: String? = null): Map<String, String> {
        val headers = mutableMapOf(
            "Accept" to "application/json",
            "Authorization" to "Bearer ${tokenProvider()}"
        )
        if (idempotencyKey != null) {
            headers["Idempotency-Key"] = idempotencyKey
        }
        return headers
    }

    // Echoes are optional on status GETs. Every supplied alias must agree with the request.
    private fun TransportResponse.hasReceiptConflict(key: String, company: String?): Boolean =
        headers.any { (name, value) ->
            when (name.lowercase()) {
                "idempotency-key", "x-idempotency-key" -> value != key
                "company-id", "x-company-id" -> company != null && value != company
                else -> false
            }
        }

    private fun execute(
        method: HttpMethod,
        path: String,
        body: String? = null,
        idempotencyKey: String? = null,
        queryParams: Map<String, String> = emptyMap(),
        onCreated: (() -> Unit)? = null
    ): Result<StrictJsonObject> {
        val request = TransportRequest(
            method = method,
            path = path,
            baseOrigin = baseOrigin,
            queryParams = queryParams,
            headers = if (method == HttpMethod.GET && path.endsWith("/reports/shift-summary")) {
                authHeaders() + ("X-Shift-Review" to "v1")
            } else authHeaders(idempotencyKey),
            body = body
        )
        return try {
            val response = transport.execute(request)
            val shiftCount = path.endsWith("/reports/shift-close")
            val conflictingReceipt = idempotencyKey != null &&
                (shiftCount || path.endsWith("/payments") || path.endsWith("/expenses") || path.endsWith("/customers")) &&
                response.hasReceiptConflict(idempotencyKey, extractCompanyIdFromPath(path))
            if (response.statusCode in 200..299) {
                if (shiftCount && (response.statusCode != 200 || !isJsonMediaType(headerIgnoreCase(response.headers, "Content-Type")))) {
                    return Result.failure(IllegalStateException("Unexpected cash count response"))
                }
                if (conflictingReceipt) {
                    return Result.failure(IllegalStateException("Receipt acknowledgement mismatch"))
                }
                val parsed = if (response.body.isBlank()) {
                    Result.success(StrictJsonObject(emptyMap()))
                } else {
                    val root = StrictJsonParser.parse(response.body)
                    if (root is StrictJsonObject) {
                        Result.success(root)
                    } else {
                        Result.success(StrictJsonObject(mapOf("data" to root)))
                    }
                }
                if (response.statusCode == 201) onCreated?.invoke()
                parsed
            } else {
                val requestCompanyId = extractCompanyIdFromPath(path)
                val rejection = if (conflictingReceipt) null else parseAuthoritativeRejection(
                    response = response,
                    requestCompanyId = requestCompanyId,
                    requestIdempotencyKey = idempotencyKey
                )
                val errorMsg = rejection?.message ?: parseErrorMessage(response.body, response.statusCode)
                Result.failure(
                    HttpTransportException(
                        category = HttpTransportException.CATEGORY_SERVER_ERROR,
                        message = errorMsg,
                        httpStatusCode = response.statusCode,
                        authoritativeErrorCode = rejection?.code,
                        companyId = rejection?.companyId ?: requestCompanyId,
                        idempotencyKey = rejection?.idempotencyKey ?: idempotencyKey
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private data class ParsedAuthoritativeRejection(
        val code: String,
        val message: String,
        val companyId: String?,
        val idempotencyKey: String?
    )

    private fun headerIgnoreCase(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun isJsonMediaType(contentTypeHeader: String?): Boolean {
        if (contentTypeHeader == null) return true
        if (contentTypeHeader.isBlank()) return false
        val mediaType = contentTypeHeader.substringBefore(';').trim().lowercase()
        return mediaType == "application/json" ||
            mediaType == "application/problem+json" ||
            (mediaType.startsWith("application/") && mediaType.endsWith("+json"))
    }

    private fun parseAuthoritativeRejection(
        response: TransportResponse,
        requestCompanyId: String?,
        requestIdempotencyKey: String?
    ): ParsedAuthoritativeRejection? {
        if (!isJsonMediaType(headerIgnoreCase(response.headers, "Content-Type"))) {
            return null
        }
        val headerCompanyId = headerIgnoreCase(response.headers, "X-Company-Id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: headerIgnoreCase(response.headers, "Company-Id")?.trim()?.takeIf { it.isNotEmpty() }
        if (headerCompanyId != null && requestCompanyId != null && headerCompanyId != requestCompanyId) {
            return null
        }
        val headerKey = headerIgnoreCase(response.headers, "Idempotency-Key")?.trim()?.takeIf { it.isNotEmpty() }
            ?: headerIgnoreCase(response.headers, "X-Idempotency-Key")?.trim()?.takeIf { it.isNotEmpty() }
        if (headerKey != null && requestIdempotencyKey != null && headerKey != requestIdempotencyKey) {
            return null
        }
        if (response.body.isBlank()) {
            return null
        }
        return try {
            val rootObj = StrictJsonParser.parseObject(response.body)
            val errResp = ReadClientErrorResponse.fromStrictJson(rootObj)
            if (!SAFE_AUTHORITATIVE_ERROR_CODE_REGEX.matches(errResp.code)) {
                return null
            }
            val detailsObj = errResp.details as? StrictJsonObject
            val detailsCompanyId = (detailsObj?.properties?.get("company_id") as? StrictJsonString)?.value
            if (detailsCompanyId != null && requestCompanyId != null && detailsCompanyId != requestCompanyId) {
                return null
            }
            val detailsKey = (detailsObj?.properties?.get("idempotency_key") as? StrictJsonString)?.value
            if (detailsKey != null && requestIdempotencyKey != null && detailsKey != requestIdempotencyKey) {
                return null
            }
            ParsedAuthoritativeRejection(
                code = errResp.code,
                message = errResp.message,
                companyId = detailsCompanyId ?: headerCompanyId ?: requestCompanyId,
                idempotencyKey = detailsKey ?: headerKey ?: requestIdempotencyKey
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun parseErrorMessage(body: String, statusCode: Int): String {
        return try {
            val obj = StrictJsonParser.parseObject(body)
            val errProp = obj.properties["error"]
            val msgFromErr = when (errProp) {
                is StrictJsonObject -> (errProp.properties["message"] as? StrictJsonString)?.value
                    ?: (errProp.properties["code"] as? StrictJsonString)?.value
                is StrictJsonString -> errProp.value
                else -> null
            }
            (obj.properties["message"] as? StrictJsonString)?.value
                ?: msgFromErr
                ?: "HTTP $statusCode"
        } catch (_: Exception) {
            "HTTP $statusCode"
        }
    }

    // -------------------------------------------------------------------------
    // Offline Sale Lease (Revision 3)
    // -------------------------------------------------------------------------

    fun acquireOfflineSaleLease(
        companyId: ServerUlid,
        catalogSnapshotVersion: String
    ): Result<OfflineSaleLease> {
        require(catalogSnapshotVersion.isNotBlank() && catalogSnapshotVersion.length <= 64) {
            "catalogSnapshotVersion must be 1..64 chars"
        }
        val path = "/api/mobile/v2/companies/${companyId.value}/offline-sale-lease"
        val body = StrictJsonObject(
            mapOf("catalog_snapshot_version" to StrictJsonString(catalogSnapshotVersion))
        )
        val bodyString = CanonicalJsonSerializer.serialize(body)
        val result = execute(
            method = HttpMethod.POST,
            path = path,
            body = bodyString
        )
        return result.mapCatching { root ->
            OfflineSaleLease.fromStrictJson(root)
        }
    }

    // -------------------------------------------------------------------------
    // Products
    // -------------------------------------------------------------------------

    fun getProducts(companyId: ServerUlid, limit: Int = 30, cursor: String? = null, search: String? = null, snapshotVersion: String? = null, verifiedBytes: ((ByteArray) -> Unit)? = null): Result<ProductCatalogResponse> {
        val path = "/api/mobile/v1/companies/${companyId.value}/products"
        val params = mutableMapOf("limit" to limit.coerceIn(1, 100).toString())
        if (snapshotVersion != null) params["catalog_snapshot_version"] = snapshotVersion
        if (cursor != null) params["cursor"] = cursor
        if (search != null && search.isNotBlank()) params["search"] = search.trim()
        val request = TransportRequest(
            method = HttpMethod.GET,
            path = path,
            baseOrigin = baseOrigin,
            queryParams = params,
            headers = authHeaders()
        )
        return try {
            val response = transport.execute(request)
            if (response.statusCode in 200..299) {
                val obj = StrictJsonParser.parseObject(response.body)
                val page = ProductCatalogResponse.fromStrictJson(obj)
                require(snapshotVersion == null || page.catalogSnapshotVersion == snapshotVersion)
                verifiedBytes?.invoke(response.body.toByteArray(Charsets.UTF_8))
                Result.success(page)
            } else {
                Result.failure(HttpTransportException(HttpTransportException.CATEGORY_SERVER_ERROR, parseErrorMessage(response.body, response.statusCode)))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Opt-in exact-ID warehouse-scoped product lookup (`1..30` distinct ULIDs).
     * Fails closed on legacy 6-key envelopes, hybrid envelopes, non-200 status codes,
     * or mismatched company/warehouse/requested_ids context.
     */
    fun lookupProducts(
        companyId: ServerUlid,
        query: ProductLookupQuery
    ): Result<ProductLookupResponse> {
        return try {
            val path = "/api/mobile/v1/companies/${companyId.value}/products"
            val request = TransportRequest(
                method = HttpMethod.GET,
                path = path,
                baseOrigin = baseOrigin,
                queryParams = query.toQueryParams(),
                headers = authHeaders()
            )
            val response = transport.execute(request)
            if (response.statusCode == 200) {
                val obj = StrictJsonParser.parseObject(response.body)
                Result.success(ProductLookupResponse.parseVerified(obj, companyId, query))
            } else {
                val rejection = parseAuthoritativeRejection(
                    response = response,
                    requestCompanyId = companyId.value,
                    requestIdempotencyKey = null
                )
                val errorMsg = rejection?.message ?: parseErrorMessage(response.body, response.statusCode)
                Result.failure(
                    HttpTransportException(
                        category = HttpTransportException.CATEGORY_SERVER_ERROR,
                        message = errorMsg,
                        httpStatusCode = response.statusCode,
                        authoritativeErrorCode = rejection?.code,
                        companyId = rejection?.companyId ?: companyId.value
                    )
                )
            }
        } catch (e: Exception) {
            if (e is java.util.concurrent.CancellationException) throw e
            Result.failure(e)
        }
    }

    internal class ProductCreationRejected : RuntimeException("Product creation was rejected.")

    internal fun createProduct(companyId: ServerUlid, body: String, key: String, recovering: Boolean = false): Result<StrictJsonObject> {
        val path = EndpointSecurity.productsPath(companyId)
        if (!recovering) return execute(HttpMethod.POST, path, body = body, idempotencyKey = key)

        // Ordinary validation errors (including replies from older servers) cannot resolve a lost reply.
        val response = try {
            transport.execute(TransportRequest(HttpMethod.POST, path, baseOrigin,
                headers = authHeaders(key) + ("X-Product-Create-Recovery" to "v1"), body = body))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            return Result.failure(IllegalStateException("Product creation unconfirmed", e))
        }
        if (response.statusCode == 200 || response.statusCode == 201) {
            return runCatching {
                check(!response.hasReceiptConflict(key, companyId.value)) { "Receipt acknowledgement mismatch" }
                StrictJsonParser.parseObject(response.body)
            }
        }
        val verified = response.statusCode == 422 &&
            response.headers.entries.singleOrNull { it.key.equals("Idempotency-Key", true) }?.value == key &&
            !response.hasReceiptConflict(key, companyId.value) &&
            isJsonMediaType(headerIgnoreCase(response.headers, "Content-Type")) &&
            runCatching {
                val root = StrictJsonParser.parseObject(response.body)
                val error = ReadClientErrorResponse.fromStrictJson(root)
                error.code == "PRODUCT_CREATE_REJECTED" && error.message == "Product creation was rejected." &&
                    "conflict_evidence" !in root.require("error").asObject().properties &&
                    error.details == StrictJsonObject(mapOf(
                        "version" to StrictJsonString("v1"),
                        "command_type" to StrictJsonString("product_create"),
                        "status" to StrictJsonString("rejected"),
                        "company_id" to StrictJsonString(companyId.value),
                        "idempotency_key" to StrictJsonString(key),
                        "request_sha256" to StrictJsonString(PayloadDigest.fromUtf8String(body).hexString)
                    ))
            }.getOrDefault(false)
        return Result.failure(if (verified) ProductCreationRejected() else IllegalStateException("Product creation unconfirmed"))
    }

    fun changeSalePrice(
        companyId: ServerUlid,
        productId: ServerUlid,
        unitId: ServerUlid,
        previous: BigDecimal?,
        price: BigDecimal,
        key: String = UUID.randomUUID().toString()
    ): Result<StrictJsonObject> {
        return putProduct(companyId, productId, pricePayload(unitId, previous, price), key)
    }

    internal fun putProduct(companyId: ServerUlid, productId: ServerUlid, body: String, key: String): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/products/${productId.value}"
        return execute(HttpMethod.PUT, path, body = body, idempotencyKey = key)
    }

    internal fun pricePayload(unitId: ServerUlid, previous: BigDecimal?, price: BigDecimal): String {
        val prior = previous?.let { "\"${it.toPlainString()}\"" } ?: "null"
        return """{"sale_price_change":{"unit_id":"${unitId.value}","previous":$prior,"price":"${price.toPlainString()}"}}"""
    }

    internal fun catalogPayload(original: ProductEditSnapshot, draft: CatalogDraft): String {
        val changeCode = draft.barcode != original.barcode.orEmpty()
        val changeAr = draft.nameAr != original.nameAr.orEmpty()
        val changeEn = draft.nameEn != original.nameEn.orEmpty()
        val cost = draft.cost?.takeUnless { original.cost?.compareTo(it) == 0 }
        fun invalid(text: String) = text.isBlank() || text != text.trim() || text.any { it.isISOControl() }
        if (!ServerUlid.isValid(original.baseUnitId) ||
            (!changeAr && !changeEn && !changeCode && cost == null) ||
            (changeAr && (!original.canEditNames || invalid(draft.nameAr))) ||
            (changeEn && (!original.canEditNames || invalid(draft.nameEn))) ||
            (changeCode && (!original.canEditBarcode || invalid(draft.barcode) || draft.barcode.length > 128)) ||
            (cost != null && (!original.canEditCost || cost.signum() < 0 || cost.stripTrailingZeros().scale() > 2))) {
            throw IllegalArgumentException("راجع التعديلات | Check changes")
        }
        fun quoted(value: String?) = value?.let { "\"" + escapeJson(it) + "\"" } ?: "null"
        val payload = buildString {
            append("{\"catalog_edit\":{\"unit_id\":").append(quoted(original.baseUnitId))
            fun change(field: String, previous: String?, value: String) {
                append(",\"$field\":{\"previous\":").append(quoted(previous))
                append(",\"value\":").append(quoted(value)).append("}")
            }
            if (changeAr) change("name_ar", original.nameAr, draft.nameAr)
            if (changeEn) change("name_en", original.nameEn, draft.nameEn)
            if (changeCode) change("barcode", original.barcode, draft.barcode)
            if (cost != null) change("cost", original.cost?.toPlainString(), cost.setScale(2, RoundingMode.UNNECESSARY).toPlainString())
            append("}}")
        }
        return payload
    }

    fun getProduct(companyId: ServerUlid, productId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/products/${productId.value}"
        return execute(HttpMethod.GET, path)
    }

    fun getProductMovements(companyId: ServerUlid, productId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/products/${productId.value}/movements"
        return execute(HttpMethod.GET, path)
    }

    fun adjustStock(
        companyId: ServerUlid,
        productId: ServerUlid,
        warehouseId: ServerUlid,
        delta: BigDecimal,
        reason: String,
        idempotencyKey: String? = null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/inventory/adjustments"
        val payload = buildString {
            append("{")
            append("\"product_id\":\"").append(productId.value).append("\",")
            append("\"warehouse_id\":\"").append(warehouseId.value).append("\",")
            append("\"delta\":\"").append(delta.stripTrailingZeros().toPlainString()).append("\",")
            append("\"reason\":\"").append(escapeJson(reason)).append("\"")
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key)
    }

    // -------------------------------------------------------------------------
    // Customers
    // -------------------------------------------------------------------------

    fun getCustomers(companyId: ServerUlid, limit: Int = 30, cursor: String? = null, search: String? = null): Result<CustomerDirectoryResponse> {
        val path = "/api/mobile/v1/companies/${companyId.value}/customers"
        val params = mutableMapOf("limit" to limit.coerceIn(1, 100).toString())
        if (cursor != null) params["cursor"] = cursor
        if (search != null && search.isNotBlank()) params["search"] = search.trim()
        return execute(HttpMethod.GET, path, queryParams = params)
            .mapCatching { CustomerDirectoryResponse.fromStrictJson(it) }
    }

    fun getCustomer(companyId: ServerUlid, customerId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/customers/${customerId.value}"
        return execute(HttpMethod.GET, path)
    }

    fun createCustomer(
        companyId: ServerUlid,
        nameAr: String,
        phone: String?,
        creditLimit: BigDecimal?,
        address: String? = null,
        idempotencyKey: String? = null,
        includeCreditLimit: Boolean = creditLimit != null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/customers"
        val payload = buildString {
            append("{")
            append("\"name_ar\":\"").append(escapeJson(nameAr)).append("\"")
            if (!phone.isNullOrBlank()) {
                append(",\"phone\":\"").append(escapeJson(phone)).append("\"")
            }
            if (!address.isNullOrBlank()) {
                append(",\"address_ar\":\"").append(escapeJson(address)).append("\"")
            }
            if (creditLimit != null) {
                append(",\"credit_limit\":\"").append(creditLimit.toPlainString()).append("\"")
            } else if (includeCreditLimit) append(",\"credit_limit\":null")
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key)
    }

    fun updateCustomer(
        companyId: ServerUlid,
        customerId: ServerUlid,
        name: String,
        phone: String? = null,
        address: String? = null,
        creditLimit: BigDecimal? = null,
        updatePhone: Boolean = false,
        updateAddress: Boolean = false,
        updateCreditLimit: Boolean = false,
        idempotencyKey: String? = null
    ): Result<StrictJsonObject> {
        val payload = buildString {
            append("{")
            append("\"name_ar\":\"").append(escapeJson(name)).append("\"")
            if (updatePhone) {
                if (phone.isNullOrBlank()) {
                    append(",\"phone\":\"\"")
                } else {
                    append(",\"phone\":\"").append(escapeJson(phone)).append("\"")
                }
            }
            if (updateAddress) {
                if (address.isNullOrBlank()) {
                    append(",\"address_ar\":null,\"address_en\":null,\"address\":null")
                } else {
                    append(",\"address_ar\":\"").append(escapeJson(address)).append("\"")
                    append(",\"address\":\"").append(escapeJson(address)).append("\"")
                }
            }
            if (updateCreditLimit) {
                if (creditLimit != null) {
                    append(",\"credit_limit\":\"").append(creditLimit.toPlainString()).append("\"")
                } else {
                    append(",\"credit_limit\":null")
                }
            }
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.PUT, "/api/mobile/v1/companies/${companyId.value}/customers/${customerId.value}", body = payload, idempotencyKey = key)
    }

    fun updateSupplier(companyId: ServerUlid, supplierId: ServerUlid, name: String, phone: String?): Result<StrictJsonObject> {
        val payload = buildString {
            append("{")
            append("\"name_ar\":\"").append(escapeJson(name)).append("\"")
            run {
                append(",\"phone\":\"").append(escapeJson(phone.orEmpty())).append("\"")
            }
            append("}")
        }
        return execute(HttpMethod.PUT, "/api/mobile/v1/companies/${companyId.value}/suppliers/${supplierId.value}", body = payload, idempotencyKey = UUID.randomUUID().toString())
    }

    fun getCustomerSettlementTargets(
        companyId: ServerUlid,
        customerId: ServerUlid,
        currency: String? = null,
        limit: Int? = null,
        cursor: String? = null
    ): Result<StrictJsonObject> {
        val qParams = mutableMapOf<String, String>()
        if (!currency.isNullOrBlank()) {
            val trimmedCurr = currency.trim().uppercase()
            com.example.data.mobile.readclient.EndpointSecurity.validateCurrency(trimmedCurr)
            qParams["currency"] = trimmedCurr
        }
        if (limit != null) {
            com.example.data.mobile.readclient.EndpointSecurity.validateLimit(limit, maxLimit = 250)
            qParams["limit"] = limit.toString()
        }
        if (!cursor.isNullOrBlank()) {
            com.example.data.mobile.readclient.EndpointSecurity.validateCursor(cursor, maxLimit = 512)
            qParams["cursor"] = cursor
        }
        val path = "/api/mobile/v1/companies/${companyId.value}/customers/${customerId.value}/settlement-targets"
        return execute(HttpMethod.GET, path, queryParams = qParams)
    }

    fun getCustomerOutstanding(
        companyId: ServerUlid,
        customerId: ServerUlid,
        currency: String? = null,
        limit: Int? = null,
        cursor: String? = null
    ): Result<StrictJsonObject> {
        val qParams = mutableMapOf<String, String>()
        if (!currency.isNullOrBlank()) {
            val trimmedCurr = currency.trim().uppercase()
            com.example.data.mobile.readclient.EndpointSecurity.validateCurrency(trimmedCurr)
            qParams["currency"] = trimmedCurr
        }
        if (limit != null) {
            com.example.data.mobile.readclient.EndpointSecurity.validateLimit(limit, maxLimit = 250)
            qParams["limit"] = limit.toString()
        }
        if (!cursor.isNullOrBlank()) {
            com.example.data.mobile.readclient.EndpointSecurity.validateCursor(cursor, maxLimit = 512)
            qParams["cursor"] = cursor
        }
        val path = "/api/mobile/v1/companies/${companyId.value}/customers/${customerId.value}/outstanding"
        return execute(HttpMethod.GET, path, queryParams = qParams)
    }

    fun recordCustomerPayment(
        companyId: ServerUlid,
        customerId: ServerUlid,
        amount: BigDecimal,
        cashAccountId: ServerUlid?,
        note: String,
        idempotencyKey: String? = null,
        paymentDate: String? = null,
        allocations: List<PaymentAllocationInput> = emptyList(),
        currency: String? = null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/customers/${customerId.value}/payments"
        val payload = buildString {
            append("{")
            append("\"amount\":\"").append(amount.setScale(6, RoundingMode.HALF_UP).toPlainString()).append("\",")
            if (!currency.isNullOrBlank()) {
                append("\"currency\":\"").append(escapeJson(currency)).append("\",")
            }
            val pDate = paymentDate ?: WesternFormatters.currentDate()
            append("\"payment_date\":\"").append(escapeJson(pDate)).append("\",")
            if (cashAccountId != null) {
                append("\"money_account_id\":\"").append(cashAccountId.value).append("\",")
            }
            append("\"notes\":\"").append(escapeJson(note)).append("\",")
            append("\"note\":\"").append(escapeJson(note)).append("\",")
            append("\"allocations\":[")
            allocations.forEachIndexed { idx, alloc ->
                if (idx > 0) append(",")
                append("{")
                append("\"target_type\":\"").append(escapeJson(alloc.targetType)).append("\",")
                append("\"target_id\":\"").append(escapeJson(alloc.targetId)).append("\",")
                append("\"amount\":\"").append(alloc.amountExact.setScale(6, RoundingMode.HALF_UP).toPlainString()).append("\"")
                append("}")
            }
            append("]")
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key)
    }

    // -------------------------------------------------------------------------
    // Suppliers
    // -------------------------------------------------------------------------

    fun getSuppliers(companyId: ServerUlid, search: String? = null, limit: Int = 30): Result<StrictJsonObject> {
        val qParams = mutableMapOf<String, String>()
        if (!search.isNullOrBlank()) {
            val trimmed = search.trim()
            com.example.data.mobile.readclient.EndpointSecurity.validateSearchQuery(trimmed)
            qParams["search"] = trimmed
        }
        if (limit != 30) {
            com.example.data.mobile.readclient.EndpointSecurity.validateLimit(limit)
            qParams["limit"] = limit.toString()
        }
        val path = "/api/mobile/v1/companies/${companyId.value}/suppliers"
        return execute(HttpMethod.GET, path, queryParams = qParams)
    }

    fun getSupplier(companyId: ServerUlid, supplierId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/suppliers/${supplierId.value}"
        return execute(HttpMethod.GET, path)
    }

    fun createSupplier(
        companyId: ServerUlid,
        nameAr: String,
        company: String?,
        phone: String?,
        idempotencyKey: String? = null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/suppliers"
        val payload = buildString {
            append("{")
            append("\"name_ar\":\"").append(escapeJson(nameAr)).append("\"")
            if (!company.isNullOrBlank()) {
                append(",\"company_name\":\"").append(escapeJson(company)).append("\"")
            }
            if (!phone.isNullOrBlank()) {
                append(",\"phone\":\"").append(escapeJson(phone)).append("\"")
            }
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key)
    }

    fun getSupplierSettlementTargets(
        companyId: ServerUlid,
        supplierId: ServerUlid,
        currency: String? = null,
        limit: Int? = null,
        cursor: String? = null
    ): Result<StrictJsonObject> {
        val qParams = mutableMapOf<String, String>()
        if (!currency.isNullOrBlank()) {
            val trimmedCurr = currency.trim().uppercase()
            com.example.data.mobile.readclient.EndpointSecurity.validateCurrency(trimmedCurr)
            qParams["currency"] = trimmedCurr
        }
        if (limit != null) {
            com.example.data.mobile.readclient.EndpointSecurity.validateLimit(limit, maxLimit = 250)
            qParams["limit"] = limit.toString()
        }
        if (!cursor.isNullOrBlank()) {
            com.example.data.mobile.readclient.EndpointSecurity.validateCursor(cursor, maxLimit = 512)
            qParams["cursor"] = cursor
        }
        val path = "/api/mobile/v1/companies/${companyId.value}/suppliers/${supplierId.value}/settlement-targets"
        return execute(HttpMethod.GET, path, queryParams = qParams)
    }

    fun getSupplierOutstanding(
        companyId: ServerUlid,
        supplierId: ServerUlid,
        currency: String? = null,
        limit: Int? = null,
        cursor: String? = null
    ): Result<StrictJsonObject> {
        val qParams = mutableMapOf<String, String>()
        if (!currency.isNullOrBlank()) {
            val trimmedCurr = currency.trim().uppercase()
            com.example.data.mobile.readclient.EndpointSecurity.validateCurrency(trimmedCurr)
            qParams["currency"] = trimmedCurr
        }
        if (limit != null) {
            com.example.data.mobile.readclient.EndpointSecurity.validateLimit(limit, maxLimit = 250)
            qParams["limit"] = limit.toString()
        }
        if (!cursor.isNullOrBlank()) {
            com.example.data.mobile.readclient.EndpointSecurity.validateCursor(cursor, maxLimit = 512)
            qParams["cursor"] = cursor
        }
        val path = "/api/mobile/v1/companies/${companyId.value}/suppliers/${supplierId.value}/outstanding"
        return execute(HttpMethod.GET, path, queryParams = qParams)
    }

    fun recordSupplierPayment(
        companyId: ServerUlid,
        supplierId: ServerUlid,
        amount: BigDecimal,
        cashAccountId: ServerUlid?,
        note: String,
        idempotencyKey: String? = null,
        paymentDate: String? = null,
        allocations: List<PaymentAllocationInput> = emptyList(),
        currency: String? = null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/suppliers/${supplierId.value}/payments"
        val payload = buildString {
            append("{")
            append("\"amount\":\"").append(amount.setScale(6, RoundingMode.HALF_UP).toPlainString()).append("\",")
            if (!currency.isNullOrBlank()) {
                append("\"currency\":\"").append(escapeJson(currency)).append("\",")
            }
            val pDate = paymentDate ?: WesternFormatters.currentDate()
            append("\"payment_date\":\"").append(escapeJson(pDate)).append("\",")
            if (cashAccountId != null) {
                append("\"money_account_id\":\"").append(cashAccountId.value).append("\",")
            }
            append("\"notes\":\"").append(escapeJson(note)).append("\",")
            append("\"note\":\"").append(escapeJson(note)).append("\",")
            append("\"allocations\":[")
            allocations.forEachIndexed { idx, alloc ->
                if (idx > 0) append(",")
                append("{")
                append("\"target_type\":\"").append(escapeJson(alloc.targetType)).append("\",")
                append("\"target_id\":\"").append(escapeJson(alloc.targetId)).append("\",")
                append("\"amount\":\"").append(alloc.amountExact.setScale(6, RoundingMode.HALF_UP).toPlainString()).append("\"")
                append("}")
            }
            append("]")
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key)
    }

    // -------------------------------------------------------------------------
    // Purchases & GRN
    // -------------------------------------------------------------------------

    fun getPurchases(companyId: ServerUlid, beforeId: ServerUlid? = null): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/purchases"
        val query = beforeId?.let { mapOf("before_id" to it.value) } ?: emptyMap()
        return execute(HttpMethod.GET, path, queryParams = query)
    }

    fun getPurchase(companyId: ServerUlid, purchaseId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/purchases/${purchaseId.value}"
        return execute(HttpMethod.GET, path)
    }

    fun createPurchase(
        companyId: ServerUlid,
        supplierId: ServerUlid,
        linesJson: String,
        paidNow: BigDecimal = BigDecimal.ZERO,
        billNumber: String? = null,
        accountId: ServerUlid? = null,
        idempotencyKey: String? = null
    ): Result<StrictJsonObject> {
        val payload = purchasePayload(supplierId, StrictJsonParser.parse(linesJson).asArray(), paidNow, accountId, billNumber)
        return postPurchasePayload(companyId, payload, idempotencyKey ?: UUID.randomUUID().toString())
    }

    internal fun purchasePayload(
        supplierId: ServerUlid,
        lines: StrictJsonArray,
        paidNow: BigDecimal,
        accountId: ServerUlid?,
        billNumber: String? = null
    ): String = CanonicalJsonSerializer.serialize(StrictJsonObject(buildMap {
        put("supplier_id", StrictJsonString(supplierId.value))
        put("paid_now", StrictJsonString(paidNow.setScale(6, RoundingMode.HALF_UP).toPlainString()))
        if (!billNumber.isNullOrBlank()) put("bill_number", StrictJsonString(billNumber))
        if (accountId != null) put("account_id", StrictJsonString(accountId.value))
        put("lines", lines)
    }))

    internal fun recoverPurchase(companyId: ServerUlid, body: String) =
        execute(HttpMethod.POST, "/api/mobile/v1/companies/${companyId.value}/purchases/recovery", body = body)

    internal fun postPurchasePayload(
        companyId: ServerUlid,
        payload: String,
        idempotencyKey: String
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/purchases"
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = idempotencyKey)
    }

    fun receiveGoods(
        companyId: ServerUlid,
        purchaseId: ServerUlid,
        linesJson: String,
        destinationWarehouseId: ServerUlid? = null,
        receiptDate: String? = null,
        notes: String? = null,
        idempotencyKey: String? = null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/purchases/${purchaseId.value}/grn"
        val payload = buildString {
            append("{")
            append("\"lines\":").append(linesJson)
            if (destinationWarehouseId != null) {
                append(",\"destination_warehouse_id\":\"").append(destinationWarehouseId.value).append("\"")
            }
            if (!receiptDate.isNullOrBlank()) {
                append(",\"receipt_date\":\"").append(escapeJson(receiptDate)).append("\"")
            }
            if (!notes.isNullOrBlank()) {
                append(",\"notes\":\"").append(escapeJson(notes)).append("\"")
            }
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key)
    }

    // -------------------------------------------------------------------------
    // Expenses
    // -------------------------------------------------------------------------

    fun getExpenses(companyId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/expenses"
        return execute(HttpMethod.GET, path)
    }

    fun getExpenseCategories(companyId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/expenses/categories"
        return execute(HttpMethod.GET, path)
    }

    fun createExpense(
        companyId: ServerUlid,
        amount: BigDecimal,
        categoryId: ServerUlid,
        description: String,
        idempotencyKey: String? = null,
        onCreated: (() -> Unit)? = null
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/expenses"
        val payload = buildString {
            append("{")
            append("\"amount\":\"").append(amount.setScale(6, RoundingMode.HALF_UP).toPlainString()).append("\",")
            append("\"expense_category_id\":\"").append(categoryId.value).append("\",")
            append("\"category_id\":\"").append(categoryId.value).append("\",")
            append("\"description\":\"").append(escapeJson(description)).append("\"")
            append("}")
        }
        val key = idempotencyKey ?: UUID.randomUUID().toString()
        return execute(HttpMethod.POST, path, body = payload, idempotencyKey = key, onCreated = onCreated)
    }

    // -------------------------------------------------------------------------
    // Command Receipts Status
    // -------------------------------------------------------------------------

    sealed class ReceiptStatusResult {
        data class Found(val snapshot: StrictJsonObject) : ReceiptStatusResult()
        object NotFound : ReceiptStatusResult()
        data class Error(val exception: Throwable) : ReceiptStatusResult()
    }

    fun getReceiptStatus(
        companyId: ServerUlid,
        idempotencyKey: String
    ): ReceiptStatusResult {
        com.example.data.mobile.readclient.EndpointSecurity.validateIdempotencyKey(idempotencyKey)
        val path = "/api/mobile/v1/companies/${companyId.value}/receipts/status"
        val request = TransportRequest(
            method = HttpMethod.GET,
            path = path,
            baseOrigin = baseOrigin,
            queryParams = mapOf("idempotency_key" to idempotencyKey),
            headers = authHeaders()
        )
        return try {
            val response = transport.execute(request)
            when (response.statusCode) {
                200 -> {
                    check(!response.hasReceiptConflict(idempotencyKey, companyId.value)) { "Receipt status header mismatch" }
                    val obj = StrictJsonParser.parseObject(response.body)
                    ReceiptStatusResult.Found(obj)
                }
                404 -> {
                    val rejection = parseAuthoritativeRejection(response, companyId.value, idempotencyKey)
                    if (rejection?.code == "NOT_FOUND" && !response.hasReceiptConflict(idempotencyKey, companyId.value)) {
                        ReceiptStatusResult.NotFound
                    } else {
                        ReceiptStatusResult.Error(
                            HttpTransportException(
                                category = HttpTransportException.CATEGORY_SERVER_ERROR,
                                message = "Unstructured HTTP 404 from receipt status endpoint",
                                httpStatusCode = 404,
                                authoritativeErrorCode = null,
                                companyId = companyId.value,
                                idempotencyKey = idempotencyKey
                            )
                        )
                    }
                }
                else -> {
                    val denial = if (response.statusCode == 403 && !response.hasReceiptConflict(idempotencyKey, companyId.value)) {
                        parseAuthoritativeRejection(response, companyId.value, idempotencyKey)
                    } else null
                    val errorMsg = parseErrorMessage(response.body, response.statusCode)
                    ReceiptStatusResult.Error(
                        HttpTransportException(
                            category = HttpTransportException.CATEGORY_SERVER_ERROR,
                            message = errorMsg,
                            httpStatusCode = response.statusCode,
                            authoritativeErrorCode = denial?.code,
                            companyId = denial?.companyId,
                            idempotencyKey = denial?.idempotencyKey
                        )
                    )
                }
            }
        } catch (e: Exception) {
            ReceiptStatusResult.Error(e)
        }
    }

    // -------------------------------------------------------------------------
    // Reports & Settings
    // -------------------------------------------------------------------------

    fun getShiftSummary(companyId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/reports/shift-summary"
        return execute(HttpMethod.GET, path)
    }

    internal fun closeShift(
        companyId: ServerUlid,
        idempotencyKey: String,
        request: StrictJsonObject
    ): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/reports/shift-close"
        val body = CanonicalJsonSerializer.serialize(request)
        require(body.toByteArray(Charsets.UTF_8).size <= 65_536)
        return execute(HttpMethod.POST, path, body = body, idempotencyKey = idempotencyKey)
    }

    // Read through the guarded merchant transport without changing the workspace or renewing a session.
    internal fun readQuotationBootstrap(companyId: ServerUlid): BootstrapResponse {
        val response = transport.execute(TransportRequest(
            method = HttpMethod.GET, path = EndpointSecurity.bootstrapPath(companyId),
            baseOrigin = baseOrigin, headers = authHeaders()
        ))
        check(response.statusCode == 200)
        return BootstrapResponse.fromStrictJson(StrictJsonParser.parseObject(response.body))
            .also { check(it.companyId == companyId) }
    }

    fun getBusinessSettings(companyId: ServerUlid): Result<StrictJsonObject> {
        val path = "/api/mobile/v1/companies/${companyId.value}/settings/business"
        return execute(HttpMethod.GET, path)
    }

    private fun escapeJson(input: String): String {
        return input.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\b", "\\b")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }
}

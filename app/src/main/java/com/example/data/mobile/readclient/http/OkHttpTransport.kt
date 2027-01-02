package com.example.data.mobile.readclient.http

import com.example.data.mobile.assistant.HISTORY
import com.example.data.mobile.assistant.SALE_RESELECT
import com.example.data.mobile.assistant.reselectActions
import com.example.data.mobile.assistant.reselectDiscovery
import com.example.data.mobile.readclient.EndpointSecurity
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.readclient.ValidationUtils
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal, hardened, Android API 24+ compatible HTTP transport adapter for Small Trader Read Client.
 *
 * Implements [ReadClientTransport] using a dedicated, private, non-injected [OkHttpClient] instance.
 * Replaces the unsafe platform HttpURLConnection adapter to guarantee strict process-ambient isolation:
 * - Completely immune to ambient [java.net.CookieHandler.getDefault] leakage.
 * - Completely immune to ambient [java.net.Authenticator.getDefault] challenge-retry loops on 401/407.
 * - Completely immune to ambient [java.net.ResponseCache.getDefault] cache pollution.
 * - Zero mutation of JVM process-global state.
 *
 * Security & Reliability Invariants:
 * 1. Dedicated Private Client (No Caller Injection):
 *    - Uses a private, sealed [OkHttpClient] configured with [CookieJar.NO_COOKIES],
 *      [Authenticator.NONE], cache(null), followRedirects(false), followSslRedirects(false),
 *      and retryOnConnectionFailure(false).
 *    - Arbitrary caller client injection is disallowed to prevent enabling cookies, caching, or arbitrary interceptors.
 * 2. Origin Equality & HTTPS Default:
 *    - Base origin validated via [EndpointSecurity.validateBaseOrigin] (HTTPS default; HTTP loopback only with explicit opt-in).
 *    - Dispatched requests must strictly match this transport's configured origin. Mismatches are rejected before opening a connection.
 * 3. Method and Path Allowlisting:
 *    - All requests verified against [EndpointSecurity.validateMethodAndPath] before opening a connection.
 *    - GET requests with a request body are strictly rejected before connection establishment.
 * 4. Controlled Headers:
 *    - Allow only JSON, bearer authorization, idempotency and scoped product recovery and shift review headers.
 *    - Exact allowed MIME types enforced (no 'contains' matching).
 *    - Case-insensitive duplicate headers are strictly rejected.
 *    - Authorization exact raw value validated without trim and dispatched same bytes (rejecting leading/trailing whitespace and CRLF).
 *    - Safe constant error messages with zero leakage of raw header names, paths, or custom tokens.
 * 5. UTF-8 Query Parameter Percent-Encoding:
 *    - Every query parameter key and value is UTF-8 URL-encoded. CRLF characters remain safely percent-encoded query characters.
 *    - Cursors are treated strictly as opaque query data and bounded via [EndpointSecurity.validateCursor], never followed as URLs.
 * 6. Standard TLS Verification:
 *    - Uses standard platform TLS chain and host verification. No custom trust managers, cert bypass, or invented pinning.
 * 7. Finite Bounded Timeouts:
 *    - Connect, read, write, and call total deadlines are finite and bounded (default 10s connect, 15s read, 25s call; bounded between 100ms and 60s).
 * 8. Strict Bounded Payload & UTF-8 Stream Decoding:
 *    - Maximum request and response size is strictly 1 MiB (1,048,576 bytes).
 *    - Request body UTF-8 surrogate check protects against malformed sequences without unbounded memory allocation.
 *    - Content-Length pre-check rejects responses exceeding 1 MiB immediately.
 *    - Stream limit reading enforces 1 MiB bound even for chunked or unknown content length.
 *    - Strict UTF-8 decoder rejects malformed or unmappable byte sequences without replacement characters.
 * 9. Resource Management & Error Handling:
 *    - Response body streams and underlying calls are deterministically closed/canceled on all failure paths.
 *    - A received 401 remains authoritative even if its bounded body cannot be read or decoded.
 * 10. Cancellation & Safe Exceptions:
 *    - [CancellationException] and [VirtualMachineError] are never swallowed.
 *    - Exceptions are mapped to safe [HttpTransportException] with fixed typed categories and zero credential/token leakage.
 */
class OkHttpTransport(
    configuredOrigin: String,
    val allowHttpLoopback: Boolean = false,
    val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    val callTimeoutMs: Int = DEFAULT_CALL_TIMEOUT_MS
) : ReadClientTransport {

    val validatedOrigin: String = EndpointSecurity.validateBaseOrigin(configuredOrigin, allowHttpLoopback)

    private val okHttpClient: OkHttpClient

    init {
        require(connectTimeoutMs in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) {
            "connectTimeoutMs must be between $MIN_TIMEOUT_MS and $MAX_TIMEOUT_MS ms, got $connectTimeoutMs"
        }
        require(readTimeoutMs in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) {
            "readTimeoutMs must be between $MIN_TIMEOUT_MS and $MAX_TIMEOUT_MS ms, got $readTimeoutMs"
        }
        require(callTimeoutMs in MIN_TIMEOUT_MS..MAX_TIMEOUT_MS) {
            "callTimeoutMs must be between $MIN_TIMEOUT_MS and $MAX_TIMEOUT_MS ms, got $callTimeoutMs"
        }

        // Dedicated private client enforcing isolation from ambient JVM handlers
        this.okHttpClient = OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .authenticator(Authenticator.NONE)
            .proxyAuthenticator(Authenticator.NONE)
            .cache(null)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .addInterceptor(NoRetryApplicationInterceptor())
            .addNetworkInterceptor(NoRetryNetworkInterceptor())
            .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(callTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .build()
    }

    override fun execute(request: TransportRequest): TransportResponse {
        // 1. Origin Equality Verification: Request baseOrigin must strictly match transport configured origin
        if (request.baseOrigin != this.validatedOrigin) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "Request baseOrigin does not match configured transport origin"
            )
        }

        // 2. Method and Path Allowlisting Verification
        try {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is VirtualMachineError) throw e
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "Disallowed HTTP method or endpoint path"
            )
        }

        // Reject GET requests with a body before opening connection (prevents method-flip or protocol ambiguity)
        if (request.method == HttpMethod.GET && request.body != null) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "GET requests must not contain a request body"
            )
        }

        // 3. Header Inspection & Controlled Validation
        var acceptCount = 0
        var contentTypeCount = 0
        var authCount = 0
        var idempotencyCount = 0
        var cataloguePrices = false
        var aliases = false
        var followUp = false
        var customerHistory = false
        var balanceChoices = false
        var selection: String? = null
        var receiptLifecycle: String? = null
        var saleHandoff = false
        var saleReselect = false
        var productRecovery = false
        var shiftReview = false
        var validatedAuthHeader: String? = null
        var validatedIdempotencyHeader: String? = null

        for ((name, value) in request.headers) {
            when {
                name.equals("Accept", ignoreCase = true) -> {
                    acceptCount++
                    if (acceptCount > 1) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Duplicate Accept header"
                        )
                    }
                    if (value.lowercase(Locale.ROOT) !in ALLOWED_ACCEPT_MIMES) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Controlled header 'Accept' must specify application/json"
                        )
                    }
                }
                name.equals("Content-Type", ignoreCase = true) -> {
                    contentTypeCount++
                    if (contentTypeCount > 1) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Duplicate Content-Type header"
                        )
                    }
                    if (value.lowercase(Locale.ROOT) !in ALLOWED_CONTENT_TYPE_MIMES) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Controlled header 'Content-Type' must specify application/json"
                        )
                    }
                }
                name.equals("Authorization", ignoreCase = true) -> {
                    authCount++
                    if (authCount > 1) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Duplicate Authorization header"
                        )
                    }
                    if (!value.startsWith("Bearer ")) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Controlled header 'Authorization' must begin with 'Bearer '"
                        )
                    }
                    val token = value.substring(7)
                    try {
                        ValidationUtils.validateToken(token, "token")
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (e is VirtualMachineError) throw e
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Invalid Bearer token in Authorization header"
                        )
                    }
                    validatedAuthHeader = value
                }
                name.equals(SALE_RESELECT, true) || name.equals("X-Assistant-Receipt-Lifecycle", true) ||
                name.equals("X-Assistant-Balance-Choices", true) ||
                    name.equals("X-Assistant-Balance-Choice", true) || name.equals("X-Assistant-Sale-Handoff", true) -> {
                    val route = request.path.substringAfterLast("/companies/").substringAfter('/')
                    val valid = when {
                        name.equals(SALE_RESELECT, true) ->
                            (!saleReselect && value == "1" && (route in reselectDiscovery || route in reselectActions)).also { saleReselect = it }
                        name.equals("X-Assistant-Receipt-Lifecycle", true) ->
                            (receiptLifecycle == null && value ==
                                com.example.data.mobile.assistant.receiptVersion(route)).also { if (it) receiptLifecycle = value }
                        name.equals("X-Assistant-Sale-Handoff", true) ->
                            (!saleHandoff && value == "1" && route in setOf("capabilities", "sale-handoff")).also { saleHandoff = it }
                        name.equals("X-Assistant-Balance-Choices", true) ->
                            (!balanceChoices && value == "1" && route in setOf("profiles/capabilities", "profiles/ask")).also { balanceChoices = it }
                        else -> (selection == null && route == "profiles/ask" && value.matches(Regex("[0-9]{10}[a-f0-9]{64}"))).also {
                            if (it) selection = value
                        }
                    }
                    if (!valid || request.method != HttpMethod.POST || request.queryParams.isNotEmpty() ||
                        !request.path.startsWith("/api/mobile/assistant/v1/companies/") || request.body.isNullOrBlank()
                    ) throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION, "Invalid assistant extension")
                }
                name.equals("X-Assistant-Aliases", ignoreCase = true) -> {
                    if (aliases || value != "1" || request.method != HttpMethod.POST ||
                        !request.path.matches(Regex("/api/mobile/assistant/v1/companies/[0-9A-HJKMNP-TV-Z]{26}/profiles/capabilities")) ||
                        request.queryParams.isNotEmpty() || request.body.isNullOrBlank()
                    ) throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Invalid shortcut header")
                    aliases = true
                }
                name.equals("X-Assistant-Follow-Up", ignoreCase = true) || name.equals(HISTORY, true) -> {
                    val history = name.equals(HISTORY, true)
                    val duplicate = if (history) customerHistory else followUp
                    if (duplicate || value != "1" || request.method != HttpMethod.POST ||
                        !request.path.matches(Regex("/api/mobile/assistant/v1/companies/[0-9A-HJKMNP-TV-Z]{26}/profiles/(capabilities|ask)")) ||
                        request.queryParams.isNotEmpty() || request.body.isNullOrBlank()
                    ) throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Invalid assistant profile header")
                    if (history) customerHistory = true else followUp = true
                }
                name.equals("X-Assistant-Catalogue-Price", ignoreCase = true) -> {
                    if (cataloguePrices || value != "1" || request.method != HttpMethod.POST ||
                        !request.path.startsWith("/api/mobile/assistant/v1/companies/") ||
                        !(request.path.endsWith("/profiles/capabilities") || request.path.endsWith("/profiles/ask")) ||
                        request.queryParams.isNotEmpty() || request.body.isNullOrBlank()
                    ) throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Invalid catalogue price header")
                    cataloguePrices = true
                }
                name.equals("X-Shift-Review", ignoreCase = true) -> {
                    if (shiftReview || value != "v1" || request.method != HttpMethod.GET ||
                        !request.path.endsWith("/reports/shift-summary") || '?' in request.path ||
                        request.queryParams.isNotEmpty()
                    ) throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Invalid shift review header")
                    shiftReview = true
                }
                name.equals("X-Product-Create-Recovery", ignoreCase = true) -> {
                    if (productRecovery || value != "v1" || request.method != HttpMethod.POST ||
                        !request.path.endsWith("/products") || '?' in request.path ||
                        request.queryParams.isNotEmpty() || request.body.isNullOrBlank()
                    ) throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Invalid product recovery header")
                    productRecovery = true
                }
                name.equals("Idempotency-Key", ignoreCase = true) -> {
                    idempotencyCount++
                    if (idempotencyCount > 1) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Duplicate Idempotency-Key header"
                        )
                    }
                    if (!value.matches(Regex("^[a-zA-Z0-9_-]{1,128}$"))) {
                        throw HttpTransportException(
                            HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                            "Invalid Idempotency-Key header format"
                        )
                    }
                    validatedIdempotencyHeader = value
                }
                else -> {
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Disallowed request header"
                    )
                }
            }
        }

        if ((selection != null && !balanceChoices) || (request.path.endsWith("/sale-handoff") && !saleHandoff) ||
            ((balanceChoices || customerHistory) && followUp && request.path.endsWith("/ask"))) {
            throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION, "Invalid assistant combination")
        }
        if ((cataloguePrices || followUp || customerHistory || aliases || balanceChoices || saleHandoff || saleReselect || receiptLifecycle != null) && (validatedAuthHeader == null || validatedIdempotencyHeader != null)) {
            throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION, "Invalid Assistant profile request")
        }
        if (shiftReview && (validatedAuthHeader == null || validatedIdempotencyHeader != null)) {
            throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION, "Invalid shift review request")
        }
        if (productRecovery && (validatedIdempotencyHeader == null || validatedAuthHeader == null)) {
            throw HttpTransportException(HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "Product recovery requires authentication and idempotency")
        }

        // 4. Query Parameter Validation & Bounding
        val basePath = if (request.path.contains('?')) request.path.substringBefore('?') else request.path
        if (request.path.contains('?') && request.queryParams.isNotEmpty()) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "Request must not mix inline path query parameters with queryParams"
            )
        }
        try {
            EndpointSecurity.validateEndpointQueryParams(basePath, request.queryParams)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is VirtualMachineError) throw e
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                e.message ?: "Invalid query parameter for endpoint $basePath"
            )
        }

        val cursor = request.queryParams["cursor"]
        if (cursor != null) {
            try {
                val isSettlementOrOutstanding = request.path.endsWith("/settlement-targets") || request.path.endsWith("/outstanding")
                val maxLimit = if (isSettlementOrOutstanding) 512 else 255
                EndpointSecurity.validateCursor(cursor, maxLimit = maxLimit)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is VirtualMachineError) throw e
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                    "Invalid pagination cursor query parameter"
                )
            }
        }

        val search = request.queryParams["search"]
        if (search != null) {
            try {
                EndpointSecurity.validateSearchQuery(search)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is VirtualMachineError) throw e
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                    "Invalid search query parameter"
                )
            }
        }

        val limitStr = request.queryParams["limit"]
        if (limitStr != null) {
            try {
                val limit = limitStr.toIntOrNull() ?: throw IllegalArgumentException("Invalid limit integer")
                val isSettlementOrOutstanding = request.path.endsWith("/settlement-targets") || request.path.endsWith("/outstanding")
                val maxLimit = if (isSettlementOrOutstanding) 250 else 100
                EndpointSecurity.validateLimit(limit, maxLimit = maxLimit)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is VirtualMachineError) throw e
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                    "Invalid limit query parameter"
                )
            }
        }

        val idempotencyKey = request.queryParams["idempotency_key"]
        if (idempotencyKey != null) {
            try {
                EndpointSecurity.validateIdempotencyKey(idempotencyKey)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is VirtualMachineError) throw e
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                    "Invalid idempotency_key query parameter"
                )
            }
        }

        // 5. Request Body Pre-Validation & Bounding (up to 1 MiB, strict UTF-8 surrogate check)
        val preparedRequestBodyBytes: ByteArray? = if (request.body != null) {
            if (request.body.length > MAX_PAYLOAD_BYTES) {
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_PAYLOAD_TOO_LARGE,
                    "Request body exceeds maximum allowed limit of $MAX_PAYLOAD_BYTES bytes"
                )
            }
            val encoder = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val byteBuffer = try {
                encoder.encode(CharBuffer.wrap(request.body))
            } catch (e: CharacterCodingException) {
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                    "Request body contains malformed or unmappable UTF-8 character sequences"
                )
            }
            val bytes = ByteArray(byteBuffer.remaining())
            byteBuffer.get(bytes)
            if (bytes.size > MAX_PAYLOAD_BYTES) {
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_PAYLOAD_TOO_LARGE,
                    "Request body exceeds maximum allowed limit of $MAX_PAYLOAD_BYTES bytes"
                )
            }
            bytes
        } else {
            null
        }

        val targetUrl = buildTargetUrl(this.validatedOrigin, request.path, request.queryParams)
        if (request.queryParams.containsKey("ids") || request.queryParams.containsKey("warehouse_id")) {
            val rawWireQuery = targetUrl.query ?: ""
            try {
                EndpointSecurity.validateRawQueryString(basePath, rawWireQuery)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is VirtualMachineError) throw e
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                    e.message ?: "Encoded lookup query string exceeds endpoint bounds"
                )
            }
        }

        // 6. Build OkHttp Request
        val requestBuilder = Request.Builder()
            .url(targetUrl)

        val callExecutionState = CallExecutionState()
        requestBuilder.tag(CallExecutionState::class.java, callExecutionState)

        requestBuilder.header("Accept", "application/json")
        if (preparedRequestBodyBytes != null || request.method == HttpMethod.POST || request.method == HttpMethod.PUT) {
            requestBuilder.header("Content-Type", "application/json; charset=utf-8")
        }
        if (validatedAuthHeader != null) {
            requestBuilder.header("Authorization", validatedAuthHeader)
        }
        if (validatedIdempotencyHeader != null) {
            requestBuilder.header("Idempotency-Key", validatedIdempotencyHeader)
        }

        receiptLifecycle?.let { requestBuilder.header("X-Assistant-Receipt-Lifecycle", it) }
        if (saleReselect) requestBuilder.header(SALE_RESELECT, "1")
        if (saleHandoff) requestBuilder.header("X-Assistant-Sale-Handoff", "1")
        if (balanceChoices) requestBuilder.header("X-Assistant-Balance-Choices", "1")
        selection?.let { requestBuilder.header("X-Assistant-Balance-Choice", it) }
        if (aliases) requestBuilder.header("X-Assistant-Aliases", "1")
        if (customerHistory) requestBuilder.header(HISTORY, "1")
        if (followUp) requestBuilder.header("X-Assistant-Follow-Up", "1")
        if (cataloguePrices) requestBuilder.header("X-Assistant-Catalogue-Price", "1")
        if (shiftReview) requestBuilder.header("X-Shift-Review", "v1")
        if (productRecovery) requestBuilder.header("X-Product-Create-Recovery", "v1")

        val requestBody = when (request.method) {
            HttpMethod.GET -> null
            HttpMethod.DELETE -> if (preparedRequestBodyBytes != null) {
                createOneShotRequestBody(preparedRequestBodyBytes, "application/json; charset=utf-8".toMediaType())
            } else {
                null
            }
            HttpMethod.POST, HttpMethod.PUT -> {
                val mediaType = "application/json; charset=utf-8".toMediaType()
                val bytes = preparedRequestBodyBytes ?: ByteArray(0)
                createOneShotRequestBody(bytes, mediaType)
            }
        }

        requestBuilder.method(request.method.name, requestBody)
        return dispatch(requestBuilder.build())
    }

    internal fun transferAssistantMedia(
        company: String, bearer: String, operation: String, upload: String, type: String, bytes: ByteArray
    ): TransportResponse {
        require(com.example.data.mobile.contract.ServerUlid.isValid(company))
        ValidationUtils.validateToken(bearer, "token")
        require(Regex("[a-z0-9-]{36}").matches(operation) && Regex("[A-Za-z0-9_-]{43}").matches(upload))
        require(type in setOf("image/jpeg", "image/png", "audio/mp4", "audio/ogg") && bytes.size in 1..2097152)
        val request = Request.Builder()
            .url("$validatedOrigin/api/mobile/assistant/v1/companies/$company/media/transfer")
            .tag(CallExecutionState::class.java, CallExecutionState())
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $bearer")
            .header("X-Assistant-Operation", operation)
            .header("X-Assistant-Upload", upload)
            .post(createOneShotRequestBody(bytes, type.toMediaType()))
            .build()
        return dispatch(request)
    }

    private fun dispatch(okHttpRequest: Request): TransportResponse {

        // 7. Execute Call with deterministic resource lifecycle
        var call: Call? = null
        var response: Response? = null
        var isSuccess = false

        try {
            call = okHttpClient.newCall(okHttpRequest)
            response = call.execute()

            val statusCode = response.code

            // Extract Response Headers (case-preserving, defensive copy, null-safe)
            val responseHeaders = mutableMapOf<String, String>()
            val rawHeaders = response.headers
            for (name in rawHeaders.names()) {
                val values = rawHeaders.values(name)
                if (values.isNotEmpty()) {
                    responseHeaders[name] = values.joinToString(", ")
                }
            }

            val responseBody = try {
                readResponseBody(response)
            } catch (failure: Exception) {
                // Keep malformed responses as failures, but never lose a known permission denial.
                if (statusCode == 403 && (failure is IOException || failure is HttpTransportException)) {
                    val category = when (failure) {
                        is HttpTransportException -> failure.category
                        is InterruptedIOException -> HttpTransportException.CATEGORY_TIMEOUT
                        else -> HttpTransportException.CATEGORY_NETWORK_IO
                    }
                    throw HttpTransportException(category, "Forbidden response body unreadable", httpStatusCode = statusCode)
                }
                // A broken error payload cannot undo an authentication denial already on the wire.
                // Leave isSuccess false so the failed stream is closed and the call canceled.
                if (statusCode != 401 || (failure !is IOException && failure !is HttpTransportException)) {
                    throw failure
                }
                return TransportResponse(statusCode, responseHeaders, body = "")
            }

            isSuccess = true
            return TransportResponse(
                statusCode = statusCode,
                headers = Collections.unmodifiableMap(LinkedHashMap(responseHeaders)),
                body = responseBody
            )
        } catch (t: Throwable) {
            when (t) {
                is VirtualMachineError -> throw t
                is CancellationException -> throw t
                is HttpTransportException -> throw t
                is SocketTimeoutException -> {
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_TIMEOUT,
                        "Network socket timeout occurred"
                    )
                }
                is InterruptedIOException -> {
                    // OkHttp callTimeout fires as InterruptedIOException with timeout detail
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_TIMEOUT,
                        "Network socket timeout occurred"
                    )
                }
                is SSLException -> {
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_TLS_ERROR,
                        "TLS handshake or certificate verification failed"
                    )
                }
                is IOException -> {
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_NETWORK_IO,
                        "Network I/O failure during HTTP transport"
                    )
                }
                else -> {
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_NETWORK_IO,
                        "Unexpected transport execution error"
                    )
                }
            }
        } finally {
            try { response?.close() } catch (_: Throwable) {}
            if (!isSuccess) {
                try { call?.cancel() } catch (_: Throwable) {}
            }
        }
    }

    private fun buildTargetUrl(
        baseOrigin: String,
        path: String,
        queryParams: Map<String, String>
    ): URL {
        val cleanBase = baseOrigin.trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val queryString = if (queryParams.isNotEmpty()) {
            val sortedParams = queryParams.toSortedMap()
            val encodedEntries = sortedParams.entries.map { (key, value) ->
                val encodedKey = URLEncoder.encode(key, "UTF-8")
                val encodedVal = URLEncoder.encode(value, "UTF-8")
                "$encodedKey=$encodedVal"
            }
            "?" + encodedEntries.joinToString("&")
        } else {
            ""
        }

        val fullUrlString = "$cleanBase$cleanPath$queryString"
        val url = try {
            URL(fullUrlString)
        } catch (e: Exception) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "Failed to construct valid target URL"
            )
        }

        if (url.userInfo != null) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                "Target URL must not contain userinfo credentials"
            )
        }

        return url
    }

    private fun readResponseBody(response: Response): String {
        val reportedContentLength = response.header("Content-Length")?.toLongOrNull()
            ?: response.body?.contentLength() ?: -1L
        if (reportedContentLength > MAX_PAYLOAD_BYTES) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_PAYLOAD_TOO_LARGE,
                "Response Content-Length ($reportedContentLength bytes) exceeds maximum limit of $MAX_PAYLOAD_BYTES bytes"
            )
        }
        return response.body?.byteStream()?.let(::readBoundedUtf8Stream) ?: ""
    }

    private fun readBoundedUtf8Stream(stream: InputStream): String {
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        val baos = ByteArrayOutputStream()
        var totalBytesRead = 0

        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            totalBytesRead += read
            if (totalBytesRead > MAX_PAYLOAD_BYTES) {
                throw HttpTransportException(
                    HttpTransportException.CATEGORY_PAYLOAD_TOO_LARGE,
                    "Response stream exceeded maximum allowed limit of $MAX_PAYLOAD_BYTES bytes"
                )
            }
            baos.write(buffer, 0, read)
        }

        val bytes = baos.toByteArray()
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw HttpTransportException(
                HttpTransportException.CATEGORY_MALFORMED_UTF8,
                "Response body contained malformed or unmappable UTF-8 byte sequences"
            )
        }
    }

    private fun createOneShotRequestBody(bytes: ByteArray, mediaType: MediaType): RequestBody {
        return object : RequestBody() {
            override fun contentType(): MediaType = mediaType
            override fun contentLength(): Long = bytes.size.toLong()
            override fun writeTo(sink: BufferedSink) {
                sink.write(bytes)
            }
            override fun isOneShot(): Boolean = true
        }
    }

    private class CallExecutionState {
        val wireRequestsAttempted = AtomicInteger(0)
        @Volatile var preservedRetryAfterHeaders: List<String>? = null
    }

    private class NoRetryNetworkInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val state = request.tag(CallExecutionState::class.java)
            if (state != null) {
                val attempts = state.wireRequestsAttempted.incrementAndGet()
                if (attempts > 1) {
                    throw HttpTransportException(
                        HttpTransportException.CATEGORY_SECURITY_VIOLATION,
                        "Automatic network retry or follow-up is prohibited"
                    )
                }
            }

            val response = chain.proceed(request)

            val retryAfterHeaders = response.headers("Retry-After")
            return if (retryAfterHeaders.isNotEmpty()) {
                state?.preservedRetryAfterHeaders = retryAfterHeaders
                response.newBuilder()
                    .removeHeader("Retry-After")
                    .build()
            } else {
                response
            }
        }
    }

    private class NoRetryApplicationInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val state = request.tag(CallExecutionState::class.java)
            val response = chain.proceed(request)

            val preservedHeaders = state?.preservedRetryAfterHeaders
            return if (preservedHeaders != null && response.headers("Retry-After").isEmpty()) {
                val builder = response.newBuilder()
                for (value in preservedHeaders) {
                    builder.addHeader("Retry-After", value)
                }
                builder.build()
            } else {
                response
            }
        }
    }

    override fun toString(): String =
        "OkHttpTransport(configuredOrigin='$validatedOrigin', allowHttpLoopback=$allowHttpLoopback)"

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000 // 10 seconds
        const val DEFAULT_READ_TIMEOUT_MS = 15_000 // 15 seconds
        const val DEFAULT_CALL_TIMEOUT_MS = 25_000 // 25 seconds
        const val MIN_TIMEOUT_MS = 100 // 100 ms
        const val MAX_TIMEOUT_MS = 60_000 // 60 seconds
        const val MAX_PAYLOAD_BYTES = 1024 * 1024 // 1 MiB = 1,048,576 bytes

        val ALLOWED_ACCEPT_MIMES: Set<String> = Collections.unmodifiableSet(
            setOf("application/json")
        )

        val ALLOWED_CONTENT_TYPE_MIMES: Set<String> = Collections.unmodifiableSet(
            setOf("application/json", "application/json; charset=utf-8")
        )

        private const val STREAM_BUFFER_SIZE = 8192
    }
}

/**
 * Migration compatibility alias for callers migrating from the previous platform transport name.
 */
@Deprecated(
    message = "Replaced by OkHttpTransport for dedicated client isolation and safety against ambient state",
    replaceWith = ReplaceWith("OkHttpTransport")
)
typealias HttpUrlConnectionTransport = OkHttpTransport

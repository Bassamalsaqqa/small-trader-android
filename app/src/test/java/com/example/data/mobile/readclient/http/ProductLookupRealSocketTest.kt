package com.example.data.mobile.readclient.http

import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ProductLookupQuery
import com.example.data.mobile.readclient.ReadClientResult
import com.example.data.mobile.readclient.SmallTraderReadClient
import com.example.data.mobile.readclient.TransportRequest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class ProductLookupRealSocketTest {

    private var server: MockWebServer? = null
    private var baseOrigin: String = ""
    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val warehouseId = ServerUlid.parse("01JCV8X9M9A2B3C4D5E6F7G8H9")
    private val validToken = "1|sanctum_valid_token_test_1234567890_abcdef"

    @Before
    fun setUp() {
        val s = MockWebServer()
        s.start()
        baseOrigin = "http://127.0.0.1:${s.port}"
        server = s
    }

    @After
    fun tearDown() {
        server?.shutdown()
        server = null
    }

    private fun locateFixturesDir(): File {
        val base = System.getProperty("user.dir") ?: "."
        val root = generateSequence(File(base)) { it.parentFile }
            .firstOrNull { File(it, "docs/integration/mobile-v1/fixtures").exists() }
            ?: error("Could not locate docs/integration/mobile-v1/fixtures from $base")
        return File(root, "docs/integration/mobile-v1/fixtures")
    }

    private fun validUlidList(count: Int): List<ServerUlid> {
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        return (0 until count).map { idx ->
            val c1 = alphabet[idx / alphabet.length]
            val c2 = alphabet[idx % alphabet.length]
            ServerUlid.parse("01JCV8X9M6A1B2C3D4E5F6${c1}${c2}00")
        }
    }

    @Test
    fun testRealSocket30IdLookupWireEncodingAndStrictParsing() {
        val thirtyIds = validUlidList(30)
        val responseBody = """
            {
              "company_id": "${companyId.value}",
              "generated_at": "2026-12-01T10:00:00Z",
              "lookup_context": {
                "mode": "exact_ids",
                "schema_version": "1",
                "warehouse_id": "${warehouseId.value}",
                "requested_ids": [${thirtyIds.joinToString(",") { "\"${it.value}\"" }}]
              },
              "products": []
            }
        """.trimIndent()

        server!!.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(responseBody)
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val client = SmallTraderReadClient(transport, baseOrigin, allowHttpLoopback = true)
        val query = ProductLookupQuery(ids = thirtyIds, warehouseId = warehouseId)

        val result = client.lookupProducts(validToken, companyId, query)
        assertTrue("Expected Success, got $result", result is ReadClientResult.Success)
        val parsed = (result as ReadClientResult.Success).value
        assertEquals(30, parsed.lookupContext.requestedIds.size)
        assertTrue(parsed.products.isEmpty())

        val recorded = server!!.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET", recorded.method)
        assertEquals("Bearer $validToken", recorded.getHeader("Authorization"))
        assertNull("No Cookie header may be transmitted", recorded.getHeader("Cookie"))
        val expectedRawIds = thirtyIds.joinToString("%2C") { it.value }
        assertEquals(
            "/api/mobile/v1/companies/${companyId.value}/products?ids=$expectedRawIds&warehouse_id=${warehouseId.value}",
            recorded.path
        )
    }

    @Test
    fun testRealSocketMobileMerchantApiClientGoldenLookupAndOldServerFailClosed() {
        val goldenLookup = File(locateFixturesDir(), "golden-product-lookup.json").readText(Charsets.UTF_8)
        val goldenLegacy = File(locateFixturesDir(), "golden-product-catalog.json").readText(Charsets.UTF_8)

        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(goldenLookup))
        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(goldenLegacy))
        server!!.enqueue(
            MockResponse()
                .setResponseCode(422)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":"VALIDATION_FAILED","message":"The specified warehouse is invalid, inactive, or in-transit."}}""")
        )

        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }
        val query = ProductLookupQuery(
            ids = listOf(
                ServerUlid.parse("01JCV8X9M6A1B2C3D4E5F6G7H8"),
                ServerUlid.parse("01JCV8X9M7J2K3M4N5P6Q7R8S9"),
                ServerUlid.parse("01JCV8X9M8ZZZZZZZZZZZZZZZZ")
            ),
            warehouseId = warehouseId
        )

        // 1. Golden lookup over real socket preserves non-default packaging units & single-warehouse stock
        val ok = apiClient.lookupProducts(companyId, query)
        assertTrue("Expected success: ${ok.exceptionOrNull()}", ok.isSuccess)
        val parsed = ok.getOrThrow()
        assertEquals(2, parsed.products.size)
        assertEquals("42.000000", parsed.products[0].availableQuantity.toPlainString())
        assertEquals(2, parsed.products[0].units.size)
        assertEquals("BOX", parsed.products[0].units[1].code)

        // 2. Old server ignores ids/warehouse_id and returns legacy 6-key response -> must fail closed
        val oldServerRes = apiClient.lookupProducts(companyId, query)
        assertTrue("Old server legacy envelope must fail closed", oldServerRes.isFailure)

        // 3. 422 VALIDATION_FAILED over real socket preserves status & authoritative error code
        val err422 = apiClient.lookupProducts(companyId, query)
        assertTrue(err422.isFailure)
        val ex = err422.exceptionOrNull() as HttpTransportException
        assertEquals(422, ex.httpStatusCode)
        assertEquals("VALIDATION_FAILED", ex.authoritativeErrorCode)
    }

    @Test
    fun testRealSocketInvalidLookupRequestsBlockedBeforeWire() {
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val path = "/api/mobile/v1/companies/${companyId.value}/products"
        val id1 = "01JCV8X9M6A1B2C3D4E5F6G7H8"

        val invalidParams = listOf(
            mapOf("ids" to id1),
            mapOf("warehouse_id" to warehouseId.value),
            mapOf("ids" to id1, "warehouse_id" to warehouseId.value, "limit" to "10"),
            mapOf("ids" to id1, "warehouse_id" to warehouseId.value, "search" to "oil"),
            mapOf("ids" to validUlidList(31).joinToString(",") { it.value }, "warehouse_id" to warehouseId.value)
        )
        for (params in invalidParams) {
            val ex = assertThrows(HttpTransportException::class.java) {
                transport.execute(
                    TransportRequest(
                        method = HttpMethod.GET,
                        path = path,
                        baseOrigin = baseOrigin,
                        queryParams = params,
                        headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer $validToken")
                    )
                )
            }
            assertEquals(HttpTransportException.CATEGORY_SECURITY_VIOLATION, ex.category)
        }

        // Mixed path ? + queryParams blocked before wire
        val mixedEx = assertThrows(HttpTransportException::class.java) {
            transport.execute(
                TransportRequest(
                    method = HttpMethod.GET,
                    path = "$path?ids=$id1",
                    baseOrigin = baseOrigin,
                    queryParams = mapOf("warehouse_id" to warehouseId.value),
                    headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer $validToken")
                )
            )
        }
        assertEquals(HttpTransportException.CATEGORY_SECURITY_VIOLATION, mixedEx.category)
        assertEquals("No wire request may be opened for invalid lookup parameters", 0, server!!.requestCount)
    }
}

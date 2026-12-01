package com.example.data.mobile.readclient

import com.example.data.mobile.contract.CanonicalSerializationException
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonBoolean
import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProductLookupContractAndTransportTest {

    private val baseOrigin = "https://api.smalltrader.example"
    private val validToken = "sanctum_1092837465_mobile_token_982347109238471092384710"
    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val warehouseId = ServerUlid.parse("01JCV8X9M9A2B3C4D5E6F7G8H9")
    private val id1 = ServerUlid.parse("01JCV8X9M6A1B2C3D4E5F6G7H8")
    private val id2 = ServerUlid.parse("01JCV8X9M7J2K3M4N5P6Q7R8S9")
    private val id3 = ServerUlid.parse("01JCV8X9M8ZZZZZZZZZZZZZZZZ")

    private class MockTransport : ReadClientTransport {
        var lastRequest: TransportRequest? = null
        var responseToReturn: TransportResponse = TransportResponse(statusCode = 200, body = "{}")

        override fun execute(request: TransportRequest): TransportResponse {
            lastRequest = request
            return responseToReturn
        }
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
    fun testTokenScopeFailureReturnsFailureWithoutTransportIo() {
        val transport = MockTransport()
        val client = com.example.data.mobile.client.MobileMerchantApiClient(transport, baseOrigin) {
            throw SecurityException("Session revoked")
        }
        val result = client.lookupProducts(companyId, ProductLookupQuery(listOf(id1), warehouseId))
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(null, transport.lastRequest)
    }

    @Test
    fun testLookupQueryBoundsAndValidation() {
        val q1 = ProductLookupQuery(ids = listOf(id1), warehouseId = warehouseId)
        assertEquals(mapOf("ids" to id1.value, "warehouse_id" to warehouseId.value), q1.toQueryParams())

        val thirty = validUlidList(30)
        val q30 = ProductLookupQuery(ids = thirty, warehouseId = warehouseId)
        assertEquals(809, q30.toQueryParams()["ids"]!!.length)

        assertThrows(IllegalArgumentException::class.java) {
            ProductLookupQuery(ids = emptyList(), warehouseId = warehouseId)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProductLookupQuery(ids = listOf(id1, id1), warehouseId = warehouseId)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProductLookupQuery(ids = validUlidList(31), warehouseId = warehouseId)
        }
    }

    @Test
    fun testLookupResponseAcceptsEmptyProductsAndRejectsHybridAndMalformedEnvelopes() {
        val goldenText = File(locateFixturesDir(), "golden-product-lookup.json").readText(Charsets.UTF_8)
        val goldenObj = StrictJsonParser.parseObject(goldenText)

        // Empty products[] is valid in lookup mode
        val emptyProps = LinkedHashMap(goldenObj.properties)
        emptyProps["products"] = StrictJsonArray(emptyList())
        val emptyParsed = ProductLookupResponse.fromStrictJson(StrictJsonObject(emptyProps))
        assertTrue(emptyParsed.products.isEmpty())

        // Legacy 6-key envelope fails closed
        val legacyText = File(locateFixturesDir(), "golden-product-catalog.json").readText(Charsets.UTF_8)
        val legacyObj = StrictJsonParser.parseObject(legacyText)
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(legacyObj)
        }

        // Hybrid legacy + lookup_context rejected by both legacy and lookup parsers
        val hybridLegacyProps = LinkedHashMap(legacyObj.properties)
        hybridLegacyProps["lookup_context"] = goldenObj.require("lookup_context")
        val hybridLegacyObj = StrictJsonObject(hybridLegacyProps)
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(hybridLegacyObj)
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductCatalogResponse.fromStrictJson(hybridLegacyObj)
        }

        // Hybrid lookup + catalog_snapshot_version / next_cursor / has_more rejected
        for ((key, value) in listOf(
            "catalog_snapshot_version" to StrictJsonString("snap-1"),
            "next_cursor" to StrictJsonNull,
            "has_more" to StrictJsonBoolean(false)
        )) {
            val props = LinkedHashMap(goldenObj.properties)
            props[key] = value
            assertThrows(CanonicalSerializationException::class.java) {
                ProductLookupResponse.fromStrictJson(StrictJsonObject(props))
            }
        }

        // Invalid lookup_context discriminators & bounds rejected
        val ctxObj = goldenObj.require("lookup_context").asObject()
        val mutateCtx: (MutableMap<String, com.example.data.mobile.contract.StrictJsonElement>.() -> Unit) -> StrictJsonObject = { mutator ->
            val ctxProps = LinkedHashMap(ctxObj.properties)
            mutator(ctxProps)
            val rootProps = LinkedHashMap(goldenObj.properties)
            rootProps["lookup_context"] = StrictJsonObject(ctxProps)
            StrictJsonObject(rootProps)
        }

        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx { put("mode", StrictJsonString("ids")) })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx { put("schema_version", StrictJsonNumber("1", isInt = true)) })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx { put("schema_version", StrictJsonString("2")) })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx { put("warehouse_id", StrictJsonNull) })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx { put("requested_ids", StrictJsonArray(emptyList())) })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx {
                put("requested_ids", StrictJsonArray(listOf(StrictJsonString(id1.value), StrictJsonString(id1.value))))
            })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx {
                put("requested_ids", StrictJsonArray(validUlidList(31).map { StrictJsonString(it.value) }))
            })
        }
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(mutateCtx { put("unexpected", StrictJsonString("x")) })
        }

        // Unexpected root property rejected
        val extraRoot = LinkedHashMap(goldenObj.properties)
        extraRoot["unexpected"] = StrictJsonBoolean(true)
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(StrictJsonObject(extraRoot))
        }

        // Unrequested product ID in products[] rejected (valid Crockford ULID not in requested_ids)
        val productsArr = goldenObj.require("products").asArray()
        val firstProd = LinkedHashMap(productsArr[0].asObject().properties)
        firstProd["id"] = StrictJsonString("01JCV8X9M9ABCDEFGHJKMNPQRS")
        val unrequestedProps = LinkedHashMap(goldenObj.properties)
        unrequestedProps["products"] = StrictJsonArray(listOf(StrictJsonObject(firstProd)))
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(StrictJsonObject(unrequestedProps))
        }

        // Duplicate product ID in products[] rejected
        val dupProdProps = LinkedHashMap(goldenObj.properties)
        dupProdProps["products"] = StrictJsonArray(listOf(productsArr[0], productsArr[0]))
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(StrictJsonObject(dupProdProps))
        }

        // Item validation reuse: unpaired tax_rate/tax_rate_id rejected
        val badTaxProd = LinkedHashMap(productsArr[0].asObject().properties)
        badTaxProd["tax_rate"] = StrictJsonString("16.000000")
        val badTaxRoot = LinkedHashMap(goldenObj.properties)
        badTaxRoot["products"] = StrictJsonArray(listOf(StrictJsonObject(badTaxProd)))
        assertThrows(CanonicalSerializationException::class.java) {
            ProductLookupResponse.fromStrictJson(StrictJsonObject(badTaxRoot))
        }
    }

    @Test
    fun testReadClientLookupProductsStrictVerificationAndErrorOutcomes() {
        val goldenText = File(locateFixturesDir(), "golden-product-lookup.json").readText(Charsets.UTF_8)
        val goldenObj = StrictJsonParser.parseObject(goldenText)
        val transport = MockTransport()
        val client = SmallTraderReadClient(transport, baseOrigin)
        val query = ProductLookupQuery(ids = listOf(id1, id2, id3), warehouseId = warehouseId)

        // 1. Happy path
        transport.responseToReturn = TransportResponse(statusCode = 200, body = goldenText)
        val ok = client.lookupProducts(validToken, companyId, query)
        assertTrue("Expected Success, got $ok", ok is ReadClientResult.Success)
        val response = (ok as ReadClientResult.Success).value
        assertEquals(2, response.products.size)
        assertEquals(warehouseId, response.lookupContext.warehouseId)
        assertEquals("Bearer $validToken", transport.lastRequest?.headers?.get("Authorization"))

        // 2. Old server ignores lookup params and returns legacy 6-key catalog -> ParseFailure
        val legacyText = File(locateFixturesDir(), "golden-product-catalog.json").readText(Charsets.UTF_8)
        transport.responseToReturn = TransportResponse(statusCode = 200, body = legacyText)
        val legacyRes = client.lookupProducts(validToken, companyId, query)
        assertTrue("Old server legacy envelope must fail closed as ParseFailure", legacyRes is ReadClientResult.ParseFailure)

        // 3. Tenant company mismatch -> ParseFailure
        val wrongCompany = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
        transport.responseToReturn = TransportResponse(statusCode = 200, body = goldenText)
        val wrongCompRes = client.lookupProducts(validToken, wrongCompany, query)
        assertTrue(wrongCompRes is ReadClientResult.ParseFailure)

        // 4. Warehouse mismatch -> ParseFailure
        val otherWarehouse = ServerUlid.parse("01JCV8X9M9A2B3C4D5E6F7G8HA")
        val wrongWhRes = client.lookupProducts(
            validToken,
            companyId,
            ProductLookupQuery(ids = listOf(id1, id2, id3), warehouseId = otherWarehouse)
        )
        assertTrue(wrongWhRes is ReadClientResult.ParseFailure)

        // 5. requested_ids mismatch (subset or reordered) -> ParseFailure
        val subsetRes = client.lookupProducts(
            validToken,
            companyId,
            ProductLookupQuery(ids = listOf(id1, id2), warehouseId = warehouseId)
        )
        assertTrue(subsetRes is ReadClientResult.ParseFailure)

        val reorderedRes = client.lookupProducts(
            validToken,
            companyId,
            ProductLookupQuery(ids = listOf(id2, id1, id3), warehouseId = warehouseId)
        )
        assertTrue(reorderedRes is ReadClientResult.ParseFailure)

        // 6. Unexpected 201 status rejected as HttpError
        transport.responseToReturn = TransportResponse(statusCode = 201, body = goldenText)
        val status201 = client.lookupProducts(validToken, companyId, query)
        assertTrue(status201 is ReadClientResult.HttpError)
        assertEquals(201, (status201 as ReadClientResult.HttpError).statusCode)

        // 7. 422 VALIDATION_FAILED surfaced via HttpError
        transport.responseToReturn = TransportResponse(
            statusCode = 422,
            body = """{"error":{"code":"VALIDATION_FAILED","message":"The specified warehouse is invalid, inactive, or in-transit."}}"""
        )
        val err422 = client.lookupProducts(validToken, companyId, query)
        assertTrue(err422 is ReadClientResult.HttpError)
        assertEquals(422, (err422 as ReadClientResult.HttpError).statusCode)
        assertEquals("VALIDATION_FAILED", err422.error?.code)

        // 8. 403 Forbidden surfaced cleanly
        transport.responseToReturn = TransportResponse(
            statusCode = 403,
            body = """{"error":{"code":"FORBIDDEN","message":"Missing warehouse read permission"}}"""
        )
        val err403 = client.lookupProducts(validToken, companyId, query)
        assertTrue(err403 is ReadClientResult.Forbidden403)
    }

    @Test
    fun testEndpointSecurityLookupQueryBoundsAndMutualExclusivity() {
        val productsPath = EndpointSecurity.productsPath(companyId)
        val thirty = validUlidList(30).joinToString(",") { it.value }
        val thirtyEncoded = thirty.replace(",", "%2C")
        assertEquals(867, thirtyEncoded.length)

        // Valid 30-ID raw and map queries pass
        EndpointSecurity.validateEndpointQueryParams(
            productsPath,
            mapOf("ids" to thirty, "warehouse_id" to warehouseId.value)
        )
        EndpointSecurity.validateRawQueryString(
            productsPath,
            "ids=$thirtyEncoded&warehouse_id=${warehouseId.value}"
        )

        // Legacy /products requests remain unaffected (even search=ids)
        EndpointSecurity.validateRawQueryString(
            productsPath,
            "limit=20&search=ids&cursor=opaque_1&catalog_snapshot_version=snap-1"
        )

        // Invalid map queries fail closed
        val invalidMaps = listOf(
            mapOf("ids" to id1.value),
            mapOf("warehouse_id" to warehouseId.value),
            mapOf("ids" to id1.value, "warehouse_id" to warehouseId.value, "limit" to "10"),
            mapOf("ids" to id1.value, "warehouse_id" to warehouseId.value, "search" to "oil"),
            mapOf("ids" to id1.value, "warehouse_id" to warehouseId.value, "cursor" to "c1"),
            mapOf("ids" to id1.value, "warehouse_id" to warehouseId.value, "catalog_snapshot_version" to "v1"),
            mapOf("ids" to id1.value, "warehouse_id" to warehouseId.value, "extra" to "1"),
            mapOf("ids[]" to id1.value, "warehouse_id" to warehouseId.value),
            mapOf("ids" to "${id1.value},${id1.value}", "warehouse_id" to warehouseId.value),
            mapOf("ids" to validUlidList(31).joinToString(",") { it.value }, "warehouse_id" to warehouseId.value),
            mapOf("ids" to id1.value.lowercase(), "warehouse_id" to warehouseId.value),
            mapOf("ids" to id1.value, "warehouse_id" to "invalid-ulid")
        )
        for (bad in invalidMaps) {
            assertThrows("Expected rejection for $bad", IllegalArgumentException::class.java) {
                EndpointSecurity.validateEndpointQueryParams(productsPath, bad)
            }
        }

        // Invalid raw query strings fail closed (duplicate keys, %69ds, arrays, empty segments, >2048 bytes, >867 raw ids, +)
        val invalidRawQueries = listOf(
            "ids=${id1.value}",
            "warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&ids=${id2.value}&warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&%69ds=${id2.value}&warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&warehouse_id=${warehouseId.value}&warehouse_id=${warehouseId.value}",
            "ids[]=${id1.value}&warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&warehouse_id[]=${warehouseId.value}",
            "ids=${id1.value}&warehouse_id=${warehouseId.value}&",
            "ids=${id1.value}&&warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&warehouse_id",
            "ids=${id1.value}+${id2.value}&warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&warehouse_id=${warehouseId.value}&limit=10",
            "ids=${thirtyEncoded}%2C${id1.value}&warehouse_id=${warehouseId.value}",
            "ids=${id1.value}&warehouse_id=${warehouseId.value}&" + "x".repeat(2050)
        )
        for (raw in invalidRawQueries) {
            assertThrows("Expected raw query rejection for '$raw'", IllegalArgumentException::class.java) {
                EndpointSecurity.validateRawQueryString(productsPath, raw)
            }
        }
        assertFalse(EndpointSecurity.productsPath(companyId).contains("?"))
    }
}

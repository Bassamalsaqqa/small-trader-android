package com.example.data

import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.offline.InMemoryOfflineLeaseStore
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.model.AppLanguage
import com.example.model.Product
import com.example.model.ProductCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class ProductionTraderRepositoryProductLookupTest {

    private var server: MockWebServer? = null
    private var baseOrigin: String = ""
    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67890")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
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

    private fun validUlidList(count: Int): List<String> {
        val alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        return (0 until count).map { idx ->
            val c1 = alphabet[idx / alphabet.length]
            val c2 = alphabet[idx % alphabet.length]
            "01JCV8X9M6A1B2C3D4E5F6${c1}${c2}00"
        }
    }

    private fun productJson(id: String, sku: String): String = """
        {
          "id": "$id",
          "sku": "$sku",
          "barcode": null,
          "name": "Item $sku",
          "unit_price": "10.000000",
          "tax_rate": null,
          "tax_rate_id": null,
          "is_tracked": true,
          "available_quantity": "25.000000",
          "base_unit": {
            "id": "01JCV8X9MBV4W5X6Y7Z8012345",
            "code": "PCS",
            "name": "Piece"
          },
          "default_unit": {
            "unit_id": "01JCV8X9MBV4W5X6Y7Z8012345",
            "product_unit_id": "01JCV8X9MBV4W5X6Y7Z8012345",
            "conversion_to_base": "1.000000",
            "sale_price": "10.000000"
          },
          "units": [
            {
              "product_unit_id": "01JCV8X9MBV4W5X6Y7Z8012345",
              "unit_id": "01JCV8X9MBV4W5X6Y7Z8012345",
              "code": "PCS",
              "name": "Piece",
              "conversion_to_base": "1.000000",
              "is_base": true,
              "is_default_sale": true,
              "sale_price": "10.000000"
            },
            {
              "product_unit_id": "01JCV8X9MC6789ABCDEFGHJKMN",
              "unit_id": "01JCV8X9MC6789ABCDEFGHJKMN",
              "code": "BOX",
              "name": "Box (6)",
              "conversion_to_base": "6.000000",
              "is_base": false,
              "is_default_sale": false,
              "sale_price": "58.000000"
            }
          ]
        }
    """.trimIndent()

    private fun lookupEnvelopeJson(requestedIds: List<String>, productsJson: List<String>): String = """
        {
          "company_id": "${companyId.value}",
          "generated_at": "2026-12-01T10:00:00Z",
          "lookup_context": {
            "mode": "exact_ids",
            "schema_version": "1",
            "warehouse_id": "${warehouseId.value}",
            "requested_ids": [${requestedIds.joinToString(",") { "\"$it\"" }}]
          },
          "products": [${productsJson.joinToString(",")}]
        }
    """.trimIndent()

    private fun createRepo(
        generationProvider: () -> Long? = { 1L },
        leaseStore: InMemoryOfflineLeaseStore = InMemoryOfflineLeaseStore(),
        permissions: Set<String> = setOf("inventory.stock.view", "sales.invoice.create"),
        bootstrapUnits: List<com.example.data.mobile.readclient.BootstrapUnit> = emptyList()
    ): ProductionTraderRepository {
        val transport = OkHttpTransport(baseOrigin, allowHttpLoopback = true)
        val apiClient = MobileMerchantApiClient(transport, baseOrigin) { validToken }
        return ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            warehouseId = warehouseId,
            bootstrapUnits = bootstrapUnits,
            permissions = permissions,
            authScopeProvider = {
                val gen = generationProvider() ?: return@forTesting null
                CurrentAuthScope(
                    companyId = companyId,
                    actorId = actorId,
                    deviceId = deviceId,
                    token = validToken,
                    generation = gen
                )
            },
            offlineLeaseStore = leaseStore
        )
    }

    @Test
    fun testScopeRevokedBetweenAdmissionAndSnapshotReturnsFailure() = runBlocking {
        var revokeDuringAdmission = false
        var admissionReads = 0
        val repo = createRepo(generationProvider = {
            if (revokeDuringAdmission && ++admissionReads > 1) null else 1L
        })
        revokeDuringAdmission = true
        val result = repo.lookupProductsByIds(validUlidList(1), warehouseId.value)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is SecurityException)
        assertEquals(0, server!!.requestCount)
    }

    @Test
    fun testLookupProductsByIdsDeduplicatesChunksPreservesUnitsAndIsolatesCache() = runBlocking {
        val ids = validUlidList(35)
        val chunk1 = ids.subList(0, 30)
        val chunk2 = ids.subList(30, 35)

        // Chunk 1 returns first 29 items (omits 30th to test missing-ID tolerance), chunk 2 returns all 5
        val chunk1Products = chunk1.take(29).mapIndexed { i, id -> productJson(id, "SKU-$i") }
        val chunk2Products = chunk2.mapIndexed { i, id -> productJson(id, "SKU-${30 + i}") }

        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(lookupEnvelopeJson(chunk1, chunk1Products)))
        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(lookupEnvelopeJson(chunk2, chunk2Products)))

        val leaseStore = InMemoryOfflineLeaseStore()
        val repo = createRepo(leaseStore = leaseStore)

        // Seed _productsFlow with one unrelated legacy product to prove lookup never pollutes _productsFlow
        val productsFlowField = ProductionTraderRepository::class.java.getDeclaredField("_productsFlow")
        productsFlowField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = productsFlowField.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<Product>>
        val legacyProd = Product(
            id = "01JCV8X9M0LEGACY0000000001",
            nameAr = "Legacy",
            nameEn = "Legacy",
            category = ProductCategory.ALL,
            barcode = "111",
            priceExact = BigDecimal("5.00"),
            unitAr = "Piece",
            unitEn = "PCS",
            stockCount = 999,
            accentHex = 0xFF2E7D32
        )
        flow.value = listOf(legacyProd)

        // Pass duplicates alongside 35 distinct IDs -> still deduplicated to 35 (2 chunks: 30 + 5)
        val inputWithDuplicates = ids + listOf(ids[0], ids[10], ids[34])
        val res = repo.lookupProductsByIds(inputWithDuplicates, warehouseId.value)
        assertTrue("Expected success: ${res.exceptionOrNull()}", res.isSuccess)

        val batch = res.getOrThrow()
        assertEquals(companyId, batch.companyId)
        assertEquals(warehouseId, batch.warehouseId)
        assertEquals(35, batch.requestedIds.size)
        assertEquals(34, batch.productsById.size)
        assertNull("Missing product must remain omitted", batch.productsById[ids[29]])

        // Full non-default packaging units preserved without flattening through mapProductFromCatalog
        val resolvedFirst = batch.productsById[ids[0]]!!
        assertEquals(2, resolvedFirst.units.size)
        assertEquals("BOX", resolvedFirst.units[1].code)
        assertEquals("6.000000", resolvedFirst.units[1].conversionToBase.toPlainString())
        assertEquals("58.000000", resolvedFirst.units[1].salePrice?.toPlainString())

        // Verify exact 2 chunked wire requests
        assertEquals(2, server!!.requestCount)
        val req1 = server!!.takeRequest(5, TimeUnit.SECONDS)!!
        val req2 = server!!.takeRequest(5, TimeUnit.SECONDS)!!
        assertTrue(req1.path!!.contains("ids=" + chunk1.joinToString("%2C")))
        assertTrue(req2.path!!.contains("ids=" + chunk2.joinToString("%2C")))

        // Verify zero _productsFlow or offlineLeaseStore pollution
        assertEquals(listOf(legacyProd), repo.productsFlow.value)
        assertFalse(repo.productsHasMoreFlow.value)
        assertTrue(leaseStore.getCatalogPages(companyId, actorId, deviceId).isEmpty())
        assertNull(leaseStore.getVerifiedCatalogSnapshotVersion(companyId, actorId, deviceId))
    }

    @Test
    fun testLookupProductsByIdsRejectsMissingMismatchedWarehouseAndInvalidInputsBeforeWire() = runBlocking {
        val repo = createRepo()
        val id1 = validUlidList(1).single()
        val otherWarehouse = "01JCV8X9M9A2B3C4D5E6F7G8HA"

        assertTrue(repo.lookupProductsByIds(listOf(id1), null).isFailure)
        assertTrue(repo.lookupProductsByIds(listOf(id1), "").isFailure)
        assertTrue(repo.lookupProductsByIds(listOf(id1), "not-a-ulid").isFailure)
        assertTrue(repo.lookupProductsByIds(listOf(id1), otherWarehouse).isFailure)
        assertTrue(repo.lookupProductsByIds(emptyList(), warehouseId.value).isFailure)
        assertTrue(repo.lookupProductsByIds(listOf("p_olive_oil"), warehouseId.value).isFailure)
        assertTrue(repo.lookupProductsByIds(validUlidList(101), warehouseId.value).isFailure)
        assertEquals(0, server!!.requestCount)
    }

    @Test
    fun testLookupProductsByIdsFailsClosedOnOldServerAndChunk2Failure() = runBlocking {
        val repo = createRepo()
        val ids = validUlidList(35)
        val chunk1 = ids.subList(0, 30)
        val goldenLegacy = File(locateFixturesDir(), "golden-product-catalog.json").readText(Charsets.UTF_8)

        // 1. Old server returns legacy 6-key response
        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(goldenLegacy))
        val oldRes = repo.lookupProductsByIds(listOf(ids[0]), warehouseId.value)
        assertTrue("Old server legacy envelope must fail closed", oldRes.isFailure)

        // 2. Chunk 1 succeeds, chunk 2 fails 422 -> overall failure (no partial result)
        val chunk1Products = chunk1.mapIndexed { i, id -> productJson(id, "SKU-$i") }
        server!!.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(lookupEnvelopeJson(chunk1, chunk1Products)))
        server!!.enqueue(MockResponse().setResponseCode(422).setHeader("Content-Type", "application/json").setBody("""{"error":{"code":"VALIDATION_FAILED","message":"Invalid"}}"""))
        val partialFail = repo.lookupProductsByIds(ids, warehouseId.value)
        assertTrue("Chunk 2 failure must fail closed without partial result", partialFail.isFailure)
    }

    @Test
    fun testLookupProductsByIdsDetectsMidFlightScopeChangeAndCancellation() = runBlocking {
        val generation = AtomicLong(1L)
        val ids = validUlidList(35)
        val chunk1 = ids.subList(0, 30)
        val chunk1Products = chunk1.mapIndexed { i, id -> productJson(id, "SKU-$i") }

        val firstChunkStarted = CompletableDeferred<Unit>()
        val releaseFirstChunk = CompletableDeferred<Unit>()
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                firstChunkStarted.complete(Unit)
                runBlocking { releaseFirstChunk.await() }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(lookupEnvelopeJson(chunk1, chunk1Products))
            }
        }

        val repo = createRepo(generationProvider = { generation.get() })

        // 1. Scope change while chunk 1 is in flight -> fails closed with IllegalStateException/SecurityException and never sends chunk 2
        val scopeJob = launch(Dispatchers.Default) {
            firstChunkStarted.await()
            generation.set(2L)
            releaseFirstChunk.complete(Unit)
        }
        val scopeRes = repo.lookupProductsByIds(ids, warehouseId.value)
        scopeJob.join()
        assertTrue("Scope change mid-lookup must fail closed", scopeRes.isFailure)
        assertEquals(1, server!!.requestCount)

        // 2. Coroutine cancellation rethrows CancellationException
        val cancelRepo = createRepo(generationProvider = { 1L })
        val cancelStarted = CompletableDeferred<Unit>()
        server!!.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                cancelStarted.complete(Unit)
                Thread.sleep(500)
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(lookupEnvelopeJson(listOf(ids[0]), listOf(productJson(ids[0], "SKU-0"))))
            }
        }

        var caughtCancellation = false
        val lookupJob = launch(Dispatchers.IO) {
            try {
                cancelRepo.lookupProductsByIds(listOf(ids[0]), warehouseId.value)
            } catch (_: CancellationException) {
                caughtCancellation = true
            }
        }
        cancelStarted.await()
        lookupJob.cancel()
        lookupJob.join()
        assertTrue("Coroutine cancellation must propagate CancellationException", caughtCancellation)
    }

    @Test
    fun catalogWithoutMinimumDoesNotInventReorderWarnings() = runBlocking {
        val product = productJson(validUlidList(1).single(), "SIX").replace("25.000000", "6.000000")
        val page = """
            {"company_id":"${companyId.value}","catalog_snapshot_version":"snap-1",
            "generated_at":"2026-12-01T10:00:00Z","next_cursor":null,"has_more":false,
            "products":[$product]}
        """.trimIndent()
        val s = server!!
        s.enqueue(MockResponse().setBody(page))
        val repo = createRepo()
        repo.refreshProducts().getOrThrow()
        val row = repo.getProducts().single()
        assertEquals(0, row.stockCountExact.compareTo(BigDecimal("6")))
        assertNull(row.minStockThreshold)
        assertNull(row.minStockThresholdExact)
        assertFalse(row.isLowStock)
        assertFalse(row.isOutOfStock)
        assertEquals(1, s.requestCount)
    }

    @Test
    fun restoredSingleUnitNeedsProofAndRejectsOldDetailOrNullAssociation() = runBlocking {
        val id = validUlidList(1).single()
        val unit = "01JCV8X9MBV4W5X6Y7Z8012345"
        val product = productJson(id, "SKU-ONLY").substringBeforeLast("},") + "}]}"
        val page = """
            {"company_id":"${companyId.value}","catalog_snapshot_version":"snap-1",
            "generated_at":"2026-12-01T10:00:00Z","next_cursor":null,"has_more":false,
            "products":[${product.replace("\"barcode\": null", "\"barcode\": \"00123\"")}]}
        """.trimIndent()
        val store = InMemoryOfflineLeaseStore()
        store.saveCatalogPages(companyId, actorId, deviceId, "snap-1", listOf(page.toByteArray()))
        val repo = createRepo(leaseStore = store)
        val restored = kotlinx.coroutines.withTimeout(3000) { repo.productsFlow.first { it.isNotEmpty() } }.single()
        assertEquals("", restored.barcode)
        repo.isNetworkOffline = true
        assertEquals(listOf(restored), repo.searchProducts("00123"))
        assertNull(repo.resolveSaleBarcode("00123"))
        assertEquals(0, server!!.requestCount)
        repo.isNetworkOffline = false
        val offline = com.example.viewmodel.TraderUiState(
            currentSession = repo.getCurrentSession(), products = listOf(restored),
            searchQuery = "00123", isNetworkOffline = true,
            productSearchQuery = "00123", productSearchResults = emptyList()
        )
        assertEquals(listOf(restored), offline.filteredProducts)
        assertEquals(listOf(restored), ProductSearch.search(offline.products, "0012"))
        assertTrue(offline.copy(isScopeInvalidated = true).filteredProducts.isEmpty())
        val s = server!!
        fun detail(fields: String) = s.enqueue(MockResponse().setBody("""{"id":"$id","barcode":"00123",$fields}"""))
        detail(""""sale_unit_id":"$unit"""")
        assertNull(repo.resolveSaleBarcode("00123"))
        detail(""""sale_unit_id":null,"sale_barcode":"00123"""")
        assertNull(repo.resolveSaleBarcode("00123"))
        detail(""""sale_unit_id":"$unit","sale_barcode":null""")
        assertNull(repo.resolveSaleBarcode("00123"))
        assertEquals("", repo.getProducts().single().barcode)
        assertEquals(3, s.requestCount)
    }

    @Test
    fun suffixSkuAndDuplicateListCodesCannotSelectAPackage() = runBlocking {
        val s = server!!
        val ids = validUlidList(2)
        val products = ids.joinToString(",") {
            productJson(it, "SKU-$it").replace("\"barcode\": null", "\"barcode\": \"00123\"")
        }
        val page = """
            {"company_id":"${companyId.value}","catalog_snapshot_version":"snap-1",
            "generated_at":"2026-12-01T10:00:00Z","next_cursor":null,"has_more":false,
            "products":[$products]}
        """.trimIndent()
        repeat(3) { s.enqueue(MockResponse().setBody(page)) }
        val repo = createRepo()
        repo.refreshProducts().getOrThrow()
        assertNull(repo.resolveSaleBarcode("00123"))
        assertEquals(1, s.requestCount)
        assertNull(repo.resolveSaleBarcode("123"))
        assertNull(repo.resolveSaleBarcode("SKU-${ids.first()}"))
        s.enqueue(MockResponse().setBody(page.replace(ids.last(), ids.first())))
        repo.refreshProducts().getOrThrow()
        assertNull(repo.resolveSaleBarcode("00123"))
        assertEquals(4, s.requestCount)
    }

    @Test
    fun scannerRequiresSaleAndCatalogPermissionsAndLiveScope() = runBlocking {
        val s = server!!
        for (permission in listOf("inventory.stock.view", "sales.invoice.create")) {
            assertNull(createRepo(permissions = setOf(permission)).resolveSaleBarcode("00123"))
        }
        var generation = 1L
        val repo = createRepo(generationProvider = { generation })
        generation++
        assertNull(repo.resolveSaleBarcode("00123"))
        assertEquals(0, s.requestCount)
    }

    @Test
    fun catalogMappingUsesSelectedDefaultSalePackagingLabelInsteadOfBaseUnit() = runBlocking {
        val prodId = "01JCV8X9M6A1B2C3D4E5F60199"
        val baseUnitId = "01JCV8X9MBV4W5X6Y7Z8012345"
        val boxUnitId = "01JCV8X9MC6789ABCDEFGHJKMN"
        val s = server!!
        s.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "company_id": "${companyId.value}",
                  "catalog_snapshot_version": "snap-pkg-1",
                  "generated_at": "2026-12-01T10:00:00Z",
                  "next_cursor": null,
                  "has_more": false,
                  "products": [
                    {
                      "id": "$prodId",
                      "sku": "PKG-BOX",
                      "barcode": "00.4,56",
                      "name": "Boxed Tea",
                      "unit_price": "10.000000",
                      "tax_rate": null,
                      "tax_rate_id": null,
                      "is_tracked": true,
                      "available_quantity": "24.000000",
                      "base_unit": {
                        "id": "$baseUnitId",
                        "code": "PCS",
                        "name": "قطعة"
                      },
                      "default_unit": {
                        "unit_id": "$boxUnitId",
                        "product_unit_id": "$boxUnitId",
                        "conversion_to_base": "6.000000",
                        "sale_price": "58.000000"
                      },
                      "units": [
                        {
                          "product_unit_id": "$baseUnitId",
                          "unit_id": "$baseUnitId",
                          "code": "PCS",
                          "name": "قطعة",
                          "conversion_to_base": "1.000000",
                          "is_base": true,
                          "is_default_sale": false,
                          "sale_price": "10.000000"
                        },
                        {
                          "product_unit_id": "$boxUnitId",
                          "unit_id": "$boxUnitId",
                          "code": "BOX",
                          "name": "صندوق",
                          "conversion_to_base": "6.000000",
                          "is_base": false,
                          "is_default_sale": true,
                          "sale_price": "58.000000"
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        var generation = 1L
        val repo = createRepo(generationProvider = { generation })
        repo.refreshProducts().getOrThrow()
        val mapped = repo.getProducts().single()
        assertEquals(boxUnitId, mapped.productUnitId)
        assertEquals(0, BigDecimal("6.000000").compareTo(mapped.conversionToBaseExact))
        assertEquals(0, BigDecimal("58.000000").compareTo(mapped.priceExact!!))
        assertEquals("صندوق", mapped.unitAr)
        assertEquals("BOX", mapped.unitEn)
        assertEquals("قطعة", mapped.stockUnit(AppLanguage.AR))
        assertEquals("PCS", mapped.stockUnit(AppLanguage.EN))
        assertEquals(0, BigDecimal("24").compareTo(mapped.stockCountExact))
        assertEquals("", mapped.barcode)
        assertEquals(listOf(mapped), ProductSearch.search(repo.getProducts(), "00.4,56"))
        assertEquals(1, s.requestCount)
        fun detail(unit: String, code: String) = s.enqueue(MockResponse().setBody(
            """{"id":"$prodId","sale_unit_id":"$unit","sale_barcode":"$code"}"""
        ))
        detail(baseUnitId, "00.4,56")
        assertNull(repo.resolveSaleBarcode("00.4,56"))
        detail(boxUnitId, "piece-only")
        assertNull(repo.resolveSaleBarcode("00.4,56"))
        detail(boxUnitId, "00.4,56")
        val scanned = requireNotNull(repo.resolveSaleBarcode("00.4,56"))
        assertEquals(boxUnitId, scanned.productUnitId)
        assertEquals(0, BigDecimal("6").compareTo(scanned.conversionToBaseExact))
        assertEquals(scanned, repo.resolveSaleBarcode("00.4,56"))
        assertEquals(4, s.requestCount)
        for (other in listOf("4,56", "00456", "PKG-BOX")) {
            s.enqueue(MockResponse().setResponseCode(404))
            assertNull(repo.resolveSaleBarcode(other))
        }
        repo.isNetworkOffline = true
        assertEquals(scanned, repo.resolveSaleBarcode("00.4,56"))
        generation++
        assertNull(repo.resolveSaleBarcode("00.4,56"))
        assertEquals(7, s.requestCount)
    }

    @Test
    fun catalogMappingWithoutUnitsNeverGuessesBaseUnitForDifferentDefaultUnitId() = runBlocking {
        val prodId = "01JCV8X9M6A1B2C3D4E5F60200"
        val baseUnitId = "01JCV8X9MBV4W5X6Y7Z8012345"
        val boxUnitId = "01JCV8X9MC6789ABCDEFGHJKMN"
        val body = """
            {
              "company_id": "${companyId.value}",
              "catalog_snapshot_version": "snap-pkg-2",
              "generated_at": "2026-12-01T10:00:00Z",
              "next_cursor": null,
              "has_more": false,
              "products": [
                {
                  "id": "$prodId",
                  "sku": "PKG-NOUNITS",
                  "barcode": null,
                  "name": "Boxed Juice",
                  "unit_price": "5.000000",
                  "tax_rate": null,
                  "tax_rate_id": null,
                  "is_tracked": true,
                  "available_quantity": "12.000000",
                  "base_unit": {
                    "id": "$baseUnitId",
                    "code": "PCS",
                    "name": "قطعة"
                  },
                  "default_unit": {
                    "unit_id": "$boxUnitId",
                    "product_unit_id": "$boxUnitId",
                    "conversion_to_base": "6.000000",
                    "sale_price": "28.000000"
                  },
                  "units": []
                }
              ]
            }
        """.trimIndent()
        val s = server!!
        s.enqueue(MockResponse().setResponseCode(200).setBody(body))
        s.enqueue(MockResponse().setResponseCode(200).setBody(body))

        val repoNoBootstrap = createRepo(bootstrapUnits = emptyList())
        repoNoBootstrap.refreshProducts().getOrThrow()
        val blankUnitProduct = repoNoBootstrap.getProducts().single()
        assertEquals("", blankUnitProduct.unitAr)
        assertEquals("", blankUnitProduct.unitEn)

        val repoWithBootstrap = createRepo(
            bootstrapUnits = listOf(
                com.example.data.mobile.readclient.BootstrapUnit(
                    id = ServerUlid.parse(boxUnitId),
                    code = "BOX",
                    name = "صندوق",
                    symbol = null,
                    allowsFraction = false,
                    decimalPlaces = 0
                )
            )
        )
        repoWithBootstrap.refreshProducts().getOrThrow()
        val resolvedFromBootstrap = repoWithBootstrap.getProducts().single()
        assertEquals("صندوق", resolvedFromBootstrap.unitAr)
        assertEquals("BOX", resolvedFromBootstrap.unitEn)
    }
}

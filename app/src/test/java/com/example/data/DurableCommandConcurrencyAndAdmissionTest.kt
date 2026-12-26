package com.example.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.PayloadDigest
import com.example.data.mobile.readclient.BootstrapUnit
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.MerchantCommandStore
import com.example.data.mobile.outbox.OutboxDatabase
import com.example.data.mobile.outbox.RoomMerchantCommandStore
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import com.example.model.PaymentAllocationInput
import com.example.model.UserRole
import com.example.model.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DurableCommandConcurrencyAndAdmissionTest {
    @Test
    fun grnRestartAndDismissalRequireExplicitOriginalReplayThenAllowAnotherPartial() = runBlocking {
        val posts = java.util.concurrent.CopyOnWriteArrayList<TransportRequest>()
        val refreshes = AtomicInteger()
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.method != HttpMethod.POST) {
                    if (posts.size == 5) throw kotlinx.coroutines.CancellationException("refresh cancelled")
                    refreshes.incrementAndGet()
                    return TransportResponse(200, body = """{"available_quantity":"invalid","lines":false}""")
                }
                posts.add(request)
                return when (posts.size) {
                    1 -> TransportResponse(503, body = "{}")
                    3 -> TransportResponse(422, headers = mapOf("Content-Type" to "application/json"),
                        body = """{"error":{"code":"VALIDATION_FAILED","message":"Invalid quantity"}}""")
                    else -> TransportResponse(200, body = """{"id":"01JCV8X9M2NQW3TYZ4R5S0007${posts.size}"}""")
                }
            }
        }
        val line = com.example.model.PurchaseLineItem(
            id = "01JCV8X9M2NQW3TYZ4R5S00012", productId = "01JCV8X9M2NQW3TYZ4R5S00014",
            quantityExact = BigDecimal.TEN, unitCostExact = BigDecimal.ONE
        )
        val bill = com.example.model.PurchaseBill(
            id = "01JCV8X9M2NQW3TYZ4R5S00004", billNumber = "B-1", totalExact = BigDecimal.TEN,
            supplierId = "01JCV8X9M2NQW3TYZ4R5S00015", lines = listOf(line)
        )
        fun repo(db: OutboxDatabase, warehouse: ServerUlid) = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com") { validToken },
            companyId = companyId, actorId = actorId, deviceId = deviceId, warehouseId = warehouse,
            commandStore = RoomMerchantCommandStore(db, cryptoEngine), authScopeProvider = { validScope }
        ).apply { seedPurchaseBill(bill) }
        suspend fun ProductionTraderRepository.send(key: String, qty: String = "2") =
            confirmPhysicalGoodsReceipt(bill.id, line.productId, BigDecimal(qty), "lot", getCurrentSession(), key, line.id)
        withDatabase { db ->
            val first = repo(db, actorId)
            assertTrue(first.send("original").isFailure)
            assertTrue(first.send("reopen").isFailure)
            assertEquals(1, posts.size)
        }
        ProductionTraderRepository.clearInFlightForTest()
        withDatabase { db ->
            val restarted = repo(db, companyId)
            assertTrue(restarted.send("changed", "3").isFailure)
            assertEquals(1, posts.size)
            val draft = checkNotNull(restarted.receiptHistory(bill.id, line.id).pending)
            assertEquals("original", draft.operation)
            assertEquals(actorId.value, draft.warehouse)
            restarted.submitReceipt(bill.id, line.productId, draft.quantity, draft.note,
                draft.operation, line.id, recovering = true).getOrThrow()
            assertEquals(posts.first().body, posts.last().body)
            assertEquals(posts.first().headers["Idempotency-Key"], posts.last().headers["Idempotency-Key"])
            assertEquals(2, refreshes.get())
            assertTrue(restarted.send("unreviewed").isFailure)
        }
        ProductionTraderRepository.clearInFlightForTest()
        withDatabase { db ->
            val reopened = repo(db, companyId)
            val history = reopened.receiptHistory(bill.id, line.id)
            assertNull(history.pending)
            val prior = history.completed.getValue("01JCV8X9M2NQW3TYZ4R5S00072")
            assertEquals("original", prior.operation)
            assertEquals(actorId.value, prior.warehouse)
            assertEquals(BigDecimal("2.000000"), prior.quantity)
            assertEquals("lot", prior.note)
            assertTrue(reopened.send("after-death").isFailure)
            assertEquals(2, posts.size)
            suspend fun reviewed(key: String) = reopened.submitReceipt(
                bill.id, line.productId, BigDecimal.ONE, "another lot", key, line.id,
                reviewedReceipts = setOf(prior.operation)
            )
            assertTrue(reviewed("rejected").isFailure)
            val results = coroutineScope {
                listOf("second", "racing").map { async(Dispatchers.IO) { reviewed(it) } }.map { it.await() }
            }
            assertEquals(1, results.count { it.isSuccess })
            assertTrue(reviewed("stale-review").isFailure)
            assertEquals(2, reopened.receiptHistory(bill.id, line.id).completed.size)
            assertEquals(4, posts.size)
            val reviewedIds = reopened.receiptHistory(bill.id, line.id).completed.values.map { it.operation }.toSet()
            try {
                reopened.submitReceipt(bill.id, line.productId, BigDecimal.ONE, "third lot",
                    "cancelled", line.id, reviewedReceipts = reviewedIds)
                throw AssertionError("Refresh cancellation must propagate")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                assertEquals("refresh cancelled", cancelled.message)
            }
        }
        withDatabase { db ->
            val reopened = repo(db, companyId)
            assertEquals(3, reopened.receiptHistory(bill.id, line.id).completed.size)
            assertTrue(reopened.send("duplicate-after-cancellation").isFailure)
            assertEquals(5, posts.size)
        }
    }


    private lateinit var context: Context
    private lateinit var dbFile: File
    private val cryptoEngine = JvmAesGcmCryptoEngine()

    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val validToken = "bearer_sample_token_length_min_20_chars_xyz"
    private val validScope = CurrentAuthScope(companyId, actorId, deviceId, token = validToken, generation = 1L)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbFile = File(context.filesDir, "test_durable_concurrency_${System.currentTimeMillis()}.db")
        if (dbFile.exists()) dbFile.delete()
        ProductionTraderRepository.clearInFlightForTest()
    }

    @After
    fun tearDown() {
        ProductionTraderRepository.clearInFlightForTest()
        if (dbFile.exists()) {
            dbFile.delete()
        }
    }

    private suspend fun withDatabase(block: suspend (OutboxDatabase) -> Unit) {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    @Test
    fun lostProductRejectionRequiresExactProofAcrossRestartsAndRetiresOnlyThatRequest() = runBlocking {
        val unit = BootstrapUnit(actorId, "kg", "Kilogram", "kg", true, 3)
        val original = CatalogCreation("زيت", "Oil", "0023", unit.id, BigDecimal("12.35"), null)
        val wire = ProductionTraderRepositoryReadWireTest.QueueMockTransport()
        var active = validScope
        var changeScope = false
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest) = wire.execute(request).also {
                if (changeScope) active = validScope.copy(generation = validScope.generation + 1)
            }
        }
        fun repo(db: OutboxDatabase) = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(transport, "https://api.example.com") { validToken }, companyId, actorId, deviceId,
            commandStore = RoomMerchantCommandStore(db, cryptoEngine), authScopeProvider = { active },
            permissions = setOf("inventory.product.manage"), bootstrapUnits = listOf(unit)
        )
        withDatabase { db ->
            val first = repo(db)
            try {
                wire.defaultResponse = TransportResponse(503, body = "{}")
                assertTrue(runCatching { first.createCatalogProduct(original) }.isFailure)
            } finally { first.close() }
        }
        val sent = wire.requests.single()
        val key = sent.headers.getValue("Idempotency-Key")
        assertNull(sent.headers["X-Product-Create-Recovery"])
        val hash = PayloadDigest.fromUtf8String(checkNotNull(sent.body)).hexString
        val proof = TransportResponse(422, mapOf("Idempotency-Key" to key), """
            {"error":{"code":"PRODUCT_CREATE_REJECTED","message":"Product creation was rejected.","details":{
             "version":"v1","command_type":"product_create","status":"rejected","company_id":"${companyId.value}",
             "idempotency_key":"$key","request_sha256":"$hash"}}}
        """.trimIndent())
        val oldServer = """{"error":{"code":"VALIDATION_FAILED","message":"Duplicate barcode"}}"""
        withDatabase { db ->
            val next = repo(db)
            try {
                val saved = checkNotNull(next.pendingCatalogCreation())
                assertEquals(original.copy(pendingKey = key), saved)
                for (bad in listOf(
                    proof.copy(body = oldServer), proof.copy(statusCode = 404), proof.copy(statusCode = 409),
                    proof.copy(statusCode = 403), proof.copy(statusCode = 401), proof.copy(headers = emptyMap()),
                    proof.copy(headers = mapOf("X-Idempotency-Key" to key)),
                    proof.copy(headers = mapOf("Idempotency-Key" to "wrong")),
                    proof.copy(headers = proof.headers + ("X-Company-Id" to actorId.value)),
                    proof.copy(body = proof.body.replace(companyId.value, actorId.value)),
                    proof.copy(body = proof.body.replace(key, "wrong")),
                    proof.copy(body = proof.body.replace(hash, hash.uppercase())),
                    proof.copy(body = proof.body.replace("request_sha256", "missing")),
                    proof.copy(body = proof.body.replace("product_create", "other")),
                    proof.copy(body = proof.body.replace("\"rejected\"", "\"unknown\"")),
                    proof.copy(body = proof.body.replace("\"v1\"", "1")),
                    proof.copy(body = proof.body.replace("PRODUCT_CREATE_REJECTED", "VALIDATION_FAILED"))
                )) {
                    wire.defaultResponse = bad
                    val before = wire.requests.size
                    assertTrue(runCatching { next.createCatalogProduct(saved) }.isFailure)
                    assertEquals(before + 1, wire.requests.size)
                    assertEquals(saved, next.pendingCatalogCreation())
                    assertEquals(sent.body, wire.requests.last().body)
                    assertEquals(key, wire.requests.last().headers["Idempotency-Key"])
                    assertEquals("v1", wire.requests.last().headers["X-Product-Create-Recovery"])
                }
                // A valid reply arriving after a staff change must not unlock this workspace.
                wire.defaultResponse = proof
                changeScope = true
                assertTrue(runCatching { next.createCatalogProduct(saved) }.exceptionOrNull() is SecurityException)
                assertEquals(CommandStatus.SUBMITTED, next.commandStore.findCommand(
                    companyId.value, actorId.value, deviceId.value, key)?.status)
                changeScope = false
            } finally { next.close() }
        }
        withDatabase { db ->
            val next = repo(db)
            try {
                val saved = checkNotNull(next.pendingCatalogCreation())
                val store = next.commandStore
                fun command() = checkNotNull(store.findCommand(companyId.value, actorId.value, deviceId.value, key))
                val stale = command()
                assertNull(store.transitionProductRecovery(stale.copy(actorId = companyId.value), CommandStatus.FAILED))
                assertNull(store.transitionProductRecovery(stale.copy(payloadDigest = "wrong"), CommandStatus.FAILED))
                assertNull(store.transitionProductRecovery(stale.copy(updatedAt = stale.updatedAt - 1), CommandStatus.FAILED))
                wire.defaultResponse = proof
                assertTrue(runCatching { next.createCatalogProduct(saved) }.isFailure)
                assertEquals(CommandStatus.FAILED, command().status)
                assertNull(next.pendingCatalogCreation())
                val before = wire.requests.size
                assertTrue(runCatching { next.createCatalogProduct(saved) }.isFailure)
                assertEquals(before, wire.requests.size)
                wire.defaultResponse = TransportResponse(201, body =
                    """{"id":"${actorId.value}","sku":"M-12","price_ils":"12.35","stock_count":"0.0000"}""")
                val correction = original.copy(barcode = "0024")
                next.createCatalogProduct(correction)
                // A successful creation also refreshes the catalog with a GET on the same path.
                val posts = wire.requests.drop(before).filter { it.method == HttpMethod.POST }
                assertEquals(1, posts.size)
                val corrected = posts.single()
                assertEquals(sent.path, corrected.path)
                assertEquals(correction.bytes().decodeToString(), corrected.body)
                assertNotEquals(sent.body, corrected.body)
                assertNotEquals(key, corrected.headers.getValue("Idempotency-Key"))
                assertNull(corrected.headers["X-Product-Create-Recovery"])
                assertNull(next.pendingCatalogCreation())
                assertNull(store.transitionProductRecovery(stale, CommandStatus.SUBMITTED))
            } finally { next.close() }
        }
    }

    @Test
    fun catalogPriceRestartUsesStoredKeyAndPriceEvenAfterCacheDrift() = runBlocking {
        val id = "01JCV8X9M2NQW3TYZ4R5S6789D"
        val transport = ProductionTraderRepositoryReadWireTest.QueueMockTransport()
        val product = com.example.model.Product(
            id = id, nameAr = "سكر", nameEn = "Sugar", category = com.example.model.ProductCategory.PANTRY,
            barcode = "0001", priceExact = BigDecimal("10.00"), productUnitId = actorId.value,
            unitAr = "كغم", unitEn = "kg", stockCount = 1, accentHex = 0xFF2E7D32
        )
        fun repo(db: OutboxDatabase) = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com", tokenProvider = { validToken }),
            companyId = companyId, actorId = actorId, deviceId = deviceId,
            permissions = setOf("inventory.product.manage"),
            commandStore = RoomMerchantCommandStore(db, cryptoEngine), authScopeProvider = { validScope }
        )
        withDatabase { db ->
            val first = repo(db)
            transport.responseQueue += TransportResponse(200, body = """
                {"id":"$id","base_unit":{"id":"${actorId.value}"},"barcode":null,
                "sale_unit_id":"${actorId.value}","can_edit_sale_price":true}
            """.trimIndent())
            assertTrue(first.updateProductPrice(product, BigDecimal("12"), first.getCurrentSession()).isFailure)
        }
        withDatabase { db ->
            val reopened = repo(db)
            reopened.seedProduct(product.copy(priceExact = BigDecimal("15")))
            assertTrue(reopened.updateProductPrice(product, BigDecimal("13"), reopened.getCurrentSession()).isFailure)
            assertEquals(1, transport.requests.count { it.method == HttpMethod.PUT })
            transport.responseQueue += TransportResponse(200, body = """
                {"id":"$id","base_unit":{"id":"${actorId.value}"},"barcode":null,
                "sale_unit_id":"${actorId.value}","can_edit_sale_price":true}
            """.trimIndent())
            transport.responseQueue += TransportResponse(200, body = """{"id":"$id","sale_price":"12.00"}""")
            reopened.updateProductPrice(product, BigDecimal("12"), reopened.getCurrentSession()).getOrThrow()
            val writes = transport.requests.filter { it.method == HttpMethod.PUT }
            assertEquals(2, writes.size)
            assertEquals(writes.first().body, writes.last().body)
            assertEquals(writes.first().headers["Idempotency-Key"], writes.last().headers["Idempotency-Key"])
            assertNull(reopened.findProductById(id))
        }
    }

    @Test
    fun catalogLostAckReopensOriginalAndRefreshesInterveningEdits() = runBlocking {
        val id = "01JCV8X9M2NQW3TYZ4R5S6789D"
        val piece = actorId.value
        val box = "01JCV8X9MC6789ABCDEFGHJKMN"
        val transport = ProductionTraderRepositoryReadWireTest.QueueMockTransport()
        fun repo(db: OutboxDatabase) = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com", tokenProvider = { validToken }),
            companyId = companyId, actorId = actorId, deviceId = deviceId,
            permissions = setOf("inventory.product.manage"),
            commandStore = RoomMerchantCommandStore(db, cryptoEngine), authScopeProvider = { validScope }
        )
        fun detail(name: String, code: String) = TransportResponse(200, body = """
            {"id":"$id","base_unit":{"id":"$piece"},"name_ar":null,"name_en":"$name","barcode":"$code",
            "can_edit_names":true,"can_edit_barcode":true,"sale_unit_id":"$box","sale_barcode":null,"can_edit_sale_price":false}
        """.trimIndent())
        val lookup = TransportResponse(200, body = """
            {"company_id":"${companyId.value}","generated_at":"2026-12-01T10:00:00Z",
            "lookup_context":{"mode":"exact_ids","schema_version":"1","warehouse_id":"01JMB000000000000000000003","requested_ids":["$id"]},
            "products":[{"id":"$id","sku":"S","barcode":"piece-new","name":"Later","unit_price":"10.000000",
            "tax_rate":null,"tax_rate_id":null,"is_tracked":true,"available_quantity":"25.000000",
            "base_unit":{"id":"$piece","code":"PCS","name":"Piece"},
            "default_unit":{"unit_id":"$box","product_unit_id":"$box","conversion_to_base":"6.000000","sale_price":"60.000000"},
            "units":[{"unit_id":"$piece","product_unit_id":"$piece","code":"PCS","name":"Piece","conversion_to_base":"1.000000",
            "is_base":true,"is_default_sale":false,"sale_price":"10.000000"},
            {"unit_id":"$box","product_unit_id":"$box","code":"BOX","name":"Case","conversion_to_base":"6.000000",
            "is_base":false,"is_default_sale":true,"sale_price":"60.000000"}]}]}
        """.trimIndent())
        val draft = com.example.model.CatalogDraft("", "First", "piece-first", null)
        withDatabase { db ->
            val first = repo(db)
            transport.responseQueue += detail("Old", "piece-old")
            val original = first.loadProductEdit(id)
            assertFalse(original.supportsPrice(box))
            assertTrue(runCatching { first.saveProductEdit(original, draft) }.isFailure)
            val store = RoomMerchantCommandStore(db, cryptoEngine)
            val pending = requireNotNull(store.getActiveDraftRecord(companyId.value, actorId.value, deviceId.value, "product.edit.$id"))
            assertEquals(CommandStatus.UNKNOWN_ACK, pending.status)
            assertFalse(pending.payloadBytes.decodeToString().contains("piece-first"))
        }
        withDatabase { db ->
            val reopened = repo(db)
            transport.responseQueue += detail("Later", "piece-new")
            val original = reopened.loadProductEdit(id)
            val ack = TransportResponse(200, body = """{"id":"$id","catalog_saved":true,"barcode":"piece-first"}""")
            val outcome = runCatching { reopened.saveProductEdit(original, draft.copy(nameEn = "Replacement")) }
            assertTrue(outcome.isFailure)
            transport.responseQueue += detail("Later", "piece-new")
            val review = requireNotNull(reopened.reviewProductEdit(id))
            assertEquals("Old" to "First", review.changes["name_en"])
            assertEquals(1, transport.requests.count { it.method == HttpMethod.PUT })
            transport.responseQueue.addAll(listOf(detail("Later", "piece-new"), ack, lookup, detail("Later", "piece-new")))
            reopened.retryProductEdit(review)
            val writes = transport.requests.filter { it.method == HttpMethod.PUT }
            assertEquals(2, writes.size)
            assertEquals(writes.first().body, writes.last().body)
            assertEquals(writes.first().headers["Idempotency-Key"], writes.last().headers["Idempotency-Key"])
            val fresh = requireNotNull(reopened.findProductById(id))
            assertEquals("Later", fresh.nameEn)
            assertEquals(box, fresh.productUnitId)
            assertEquals("", fresh.barcode)
            assertNull(fresh.catalogBarcodeHint)
            transport.responseQueue.addAll(listOf(ack, lookup, TransportResponse(404, body = "{}")))
            reopened.saveProductEdit(original, draft)
            assertEquals("", reopened.findProductById(id)?.barcode)
            assertNull(reopened.findProductById(id)?.catalogBarcodeHint)
        }
    }

    @Test
    fun customerCachedCompletionRecoversBeforeFirstDraftLookupCanRotate() = runBlocking {
        verifyCachedPaymentRecovery(supplier = false)
    }

    @Test
    fun supplierCachedCompletionRecoversBeforeFirstDraftLookupCanRotate() = runBlocking {
        verifyCachedPaymentRecovery(supplier = true)
    }

    private suspend fun verifyCachedPaymentRecovery(supplier: Boolean) {
        val form = if (supplier) "supplier_payment" else "customer_payment"
        val keyPrefix = if (supplier) "suppay" else "custpay"
        val partyField = if (supplier) "supplier_id" else "customer_id"
        val party = "01JCV8X9M2NQW3TYZ4R5S6789C"
        val otherParty = "01JCV8X9M2NQW3TYZ4R5S6789D"
        val cash = "01JCV8X9M2NQW3TYZ4R5S6789E"
        val target = "01JCV8X9M2NQW3TYZ4R5S6789F"
        val targetType = if (supplier) "purchase" else "invoice"
        val balanceField = if (supplier) "balance_owed" else "balance"
        val directory = if (supplier) "suppliers" else "customers"
        val partyPath = "/api/mobile/v1/companies/${companyId.value}/$directory/$party"
        val currentBalance = BigDecimal("7.654321")
        val detailReads = AtomicInteger()
        val allocations = listOf(PaymentAllocationInput(targetType, target, BigDecimal("0.234567")))
        val operator = UserSession(actorId.value, "Owner", "owner", UserRole.OWNER, "فرع", "Branch", false)
        val snapshot = """
            {"id":"payment-1","$partyField":"$party","currency":"ILS","amount_exact":"1.234567",
             "allocated_amount_exact":"0.234567","unallocated_amount_exact":"1.000000",
             "$balanceField":"8.765433","is_advance":false,
             "allocations":[{"target_type":"$targetType","target_id":"$target",
                             "amount_exact":"0.234567","allocated_amount_exact":"0.234567"}]}
        """.trimIndent()
        val malformed = if (supplier) {
            snapshot.replace("\"amount_exact\":\"0.234567\"", "\"amount_exact\":false")
        } else {
            snapshot.replace("\"unallocated_amount_exact\":\"1.000000\"", "\"unallocated_amount_exact\":1.000000")
        }
        val posts = mutableListOf<String>()
        val lookups = mutableListOf<String>()
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.method == HttpMethod.POST) {
                    assertEquals("$partyPath/payments", request.path)
                    val key = request.headers.getValue("Idempotency-Key")
                    posts.add(key)
                    val body = if (posts.size == 1) malformed else snapshot.replace("payment-1", "payment-2")
                    return TransportResponse(201, emptyMap(), body)
                }
                assertEquals(HttpMethod.GET, request.method)
                if (request.path == partyPath) {
                    assertEquals(1, detailReads.incrementAndGet())
                    assertEquals(posts, lookups)
                    return TransportResponse(200, body =
                        """{"id":"$party","company_id":"${companyId.value}","currency":"ILS","$balanceField":"$currentBalance"}""")
                }
                assertEquals("/api/mobile/v1/companies/${companyId.value}/receipts/status", request.path)
                val key = request.queryParams.getValue("idempotency_key")
                lookups.add(key)
                return TransportResponse(
                    200,
                    emptyMap(),
                    """{"status":"completed","command_type":"$form","outcome":"replay","idempotency_key":"$key","result":$snapshot,"response_snapshot":$snapshot}"""
                )
            }
        }

        fun repository(store: MerchantCommandStore) = ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, "https://api.example.com", tokenProvider = { validToken }),
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            currencyMinorUnits = 6,
            authScopeProvider = { validScope }
        )

        suspend fun submit(
            repo: ProductionTraderRepository,
            id: String,
            partyId: String = party,
            amount: BigDecimal = BigDecimal("1.234567")
        ): Result<BigDecimal?> = if (supplier) {
            repo.recordSupplierPayment(partyId, amount, "Test", operator, id, cash, "2026-11-28", allocations)
                .map { it.refreshedBalance?.owed }
        } else {
            repo.recordCustomerPayment(partyId, amount, "Test", id, cash, "2026-11-28", allocations)
                .map { it.runningBalanceExact }
        }

        lateinit var operation: String
        lateinit var originalBytes: ByteArray
        lateinit var originalDigest: String
        withDatabase { db ->
            val store = RoomMerchantCommandStore(db, cryptoEngine)
            val repo = repository(store)
            try {
                operation = repo.getDraftOperationId(form)
                assertTrue(submit(repo, operation).isFailure)
                val original = store.findCommand(companyId.value, actorId.value, deviceId.value, "$keyPrefix-$operation")!!
                assertEquals(CommandStatus.UNKNOWN_ACK, original.status)
                originalBytes = store.decryptPayload(original)
                originalDigest = original.payloadDigest
                assertTrue(store.markCompleted(companyId.value, operation, malformed.toByteArray()))
                if (supplier) {
                    // Simulate the previous client having already rotated an empty intent.
                    assertNotEquals(operation, store.rotateDraftOperationId(companyId.value, actorId.value, deviceId.value, form))
                }
            } finally {
                repo.close()
            }
        }
        val key = "$keyPrefix-$operation"
        withDatabase { db1 ->
            withDatabase { db2 ->
                val store1 = RoomMerchantCommandStore(db1, cryptoEngine)
                val store2 = RoomMerchantCommandStore(db2, cryptoEngine)
                val repo1 = repository(store1)
                val repo2 = repository(store2)
                try {
                    val stale = store2.findCommand(companyId.value, actorId.value, deviceId.value, key)!!
                    assertEquals(CommandStatus.COMPLETED, stale.status)
                    coroutineScope {
                        val first = async(Dispatchers.IO) { repo1.getDraftOperationId(form) }
                        val second = async(Dispatchers.IO) { repo2.getDraftOperationId(form) }
                        assertEquals(operation, first.await())
                        assertEquals(operation, second.await())
                    }
                    val recovered = repo2.getActiveDraftRecord(form)!!
                    assertEquals(CommandStatus.UNKNOWN_ACK, recovered.status)
                    assertEquals(key, recovered.idempotencyKey)
                    assertEquals(originalDigest, recovered.payloadDigest)
                    assertArrayEquals(originalBytes, store2.decryptPayload(recovered))
                    assertNull(recovered.responseSnapshot)
                    assertEquals(operation, repo1.rotateDraftOperationId(form))
                    repo1.cancelDraftOperation(form)
                    assertEquals(operation, repo2.getDraftOperationId(form))

                    assertTrue(submit(repo2, java.util.UUID.randomUUID().toString()).isFailure)
                    assertTrue(submit(repo2, "", partyId = otherParty).isFailure)
                    assertTrue(submit(repo1, operation, amount = BigDecimal("1.24")).isFailure)
                    assertEquals(listOf(key), posts)
                    assertTrue(lookups.isEmpty())

                    val valid = submit(repo2, operation)
                    assertTrue(valid.exceptionOrNull()?.message, valid.isSuccess)
                    assertEquals(currentBalance, valid.getOrThrow())
                    assertEquals(listOf(key), lookups)
                    assertEquals(listOf(key), posts)
                    assertFalse(store1.reopenInvalidCompletedCommand(form, stale, "Stale validator"))
                    assertFalse(repo1.isDraftRecovering(form))

                    val next = repo2.getDraftOperationId(form)
                    assertNotEquals(operation, next)
                    assertEquals(next, repo1.getDraftOperationId(form))
                    assertTrue(submit(repo2, operation).isSuccess)
                    assertEquals(next, repo2.getDraftOperationId(form))
                    assertEquals(listOf(key), lookups)
                    assertEquals(listOf(key), posts)
                    if (supplier) {
                        assertEquals(BigDecimal("1.234567"), repo2.getSupplierPayments().single().amountExact)
                    } else {
                        assertEquals(BigDecimal("1.234567"), repo2.getCustomerTransactions().single().creditExact)
                    }
                    assertTrue(submit(repo2, next).isSuccess)
                    assertEquals(listOf(key, "$keyPrefix-$next"), posts)
                    assertEquals(1, detailReads.get())
                } finally {
                    repo1.close()
                    repo2.close()
                }
            }
        }
    }

    @Test
    fun concurrentCompletionCasHasOneWinnerAndValidCompletionRotatesAfterRestart() = runBlocking {
        val form = "customer_payment"
        val repoCompany = companyId.value
        val repoActor = actorId.value
        val repoDevice = deviceId.value
        val payload = """{"amount":"1.00","currency":"ILS","customer_id":"01JCV8X9M2NQW3TYZ4R5S6789C","notes":""}""".toByteArray()
        val digest = "sha256:" + MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val valid = """{"id":"payment-crash","amount_exact":"1.000000","currency":"ILS","customer_id":"01JCV8X9M2NQW3TYZ4R5S6789C"}""".toByteArray()

        lateinit var operation: String
        withDatabase { db1 ->
            withDatabase { db2 ->
                val store1 = RoomMerchantCommandStore(db1, cryptoEngine)
                val store2 = RoomMerchantCommandStore(db2, cryptoEngine)
                operation = store1.getDraftOperationId(repoCompany, repoActor, repoDevice, form)
                store1.recordPendingCommand(repoCompany, operation, repoActor, repoDevice, "customer.payment", "custpay-$operation", digest, payload)
                assertTrue(store1.markSubmitted(repoCompany, operation))
                assertTrue(store1.markCompleted(repoCompany, operation, """{"amount_exact":null}""".toByteArray()))

                val stale1 = store1.peekCompletedCommandForDraft(repoCompany, repoActor, repoDevice, form)!!
                val stale2 = store2.peekCompletedCommandForDraft(repoCompany, repoActor, repoDevice, form)!!
                val results = coroutineScope {
                    val first = async(Dispatchers.IO) { store1.reopenInvalidCompletedCommand(form, stale1, "First") }
                    val second = async(Dispatchers.IO) { store2.reopenInvalidCompletedCommand(form, stale2, "Second") }
                    listOf(first.await(), second.await())
                }
                assertEquals(1, results.count { it })
                assertEquals(CommandStatus.UNKNOWN_ACK, store2.getActiveDraftRecord(repoCompany, repoActor, repoDevice, form)?.status)
                assertTrue(store2.markCompleted(repoCompany, operation, valid))
                assertFalse(store1.reopenInvalidCompletedCommand(form, stale1, "Stale validator"))
            }
        }
        withDatabase { db ->
            val store = RoomMerchantCommandStore(db, cryptoEngine)
            val repo = ProductionTraderRepository.forTesting(
                apiClient = MobileMerchantApiClient(
                    transport = object : ReadClientTransport {
                        override fun execute(request: TransportRequest): TransportResponse = error("Unexpected network request")
                    },
                    baseOrigin = "https://api.example.com",
                    tokenProvider = { validToken }
                ),
                companyId = companyId,
                actorId = actorId,
                deviceId = deviceId,
                commandStore = store,
                authScopeProvider = { validScope }
            )
            try {
                val next = repo.getDraftOperationId(form)
                assertNotEquals(operation, next)
                assertEquals(next, repo.getDraftOperationId(form))
                val completed = store.findCommand(repoCompany, repoActor, repoDevice, "custpay-$operation")!!
                assertEquals(CommandStatus.COMPLETED, completed.status)
                assertArrayEquals(valid, store.decryptSnapshot(completed))
            } finally {
                repo.close()
            }
        }
    }

    @Test
    fun testPersistedSubmittedCommand_reopenRealRoom_concurrentDelayedPost404_exactlyOneOutboundPost() = runBlocking {
        // Step 1: Open real disk-backed Room DB
        val db1 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store1 = RoomMerchantCommandStore(db1, cryptoEngine)

        val commandId = "01JCV8X9M2NQW3TYZ4R5S67891"
        val idempotencyKey = "custcreate-$commandId"
        val payloadJson = """{"name_ar":"شركة الأقصى التجارية","phone":"0599112233","address_ar":"القدس"}"""
        val payloadBytes = payloadJson.toByteArray(StandardCharsets.UTF_8)
        val payloadDigest = "sha256:" + MessageDigest.getInstance("SHA-256").digest(payloadBytes).joinToString("") { "%02x".format(it) }

        // Record pending command and transition to SUBMITTED
        val rec1 = store1.recordPendingCommand(
            companyId = companyId.value,
            commandId = commandId,
            actorId = actorId.value,
            deviceId = deviceId.value,
            commandType = "customer_create",
            idempotencyKey = idempotencyKey,
            payloadDigest = payloadDigest,
            canonicalPayloadBytes = payloadBytes
        )
        assertEquals(CommandStatus.PENDING, rec1.status)
        assertTrue(store1.transitionStatus(companyId.value, commandId, CommandStatus.PENDING, CommandStatus.SUBMITTED))

        // Step 2: Simulate process death by closing DB connection
        db1.close()

        // Step 3: Reopen real disk-backed DB from same file (new process recovery)
        val db2 = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store2 = RoomMerchantCommandStore(db2, cryptoEngine)

        val restoredRecord = store2.findCommand(companyId.value, actorId.value, deviceId.value, idempotencyKey)
        assertNotNull(restoredRecord)
        assertEquals(CommandStatus.SUBMITTED, restoredRecord!!.status)
        assertEquals(idempotencyKey, restoredRecord.idempotencyKey)
        val decryptedBytes = store2.decryptPayload(restoredRecord)
        assertEquals(payloadJson, String(decryptedBytes, StandardCharsets.UTF_8))

        // Step 4: Setup transport where receipt status check is delayed (50ms) and returns 404 (Not Found)
        val outboundPostCount = AtomicInteger(0)
        val mockTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.GET && request.path.contains("/receipts/status") -> {
                        // Simulate network latency on receipt status lookup
                        Thread.sleep(60)
                        TransportResponse(
                            statusCode = 404,
                            headers = mapOf("Content-Type" to "application/json"),
                            body = """{"error":{"code":"NOT_FOUND","message":"Not found"}}"""
                        )
                    }
                    request.method == HttpMethod.POST && request.path.contains("/customers") -> {
                        outboundPostCount.incrementAndGet()
                        assertEquals(idempotencyKey, request.headers["Idempotency-Key"])
                        TransportResponse(
                            statusCode = 201,
                            headers = emptyMap(),
                            body = """{"id":"01JCV8X9M2NQW3TYZ4R5S67891","name_ar":"شركة الأقصى التجارية","phone":"0599112233","address_ar":"القدس"}"""
                        )
                    }
                    else -> TransportResponse(statusCode = 200, emptyMap(), """{}""")
                }
            }
        }

        val apiClient = MobileMerchantApiClient(
            transport = mockTransport,
            baseOrigin = "https://api.example.com",
            tokenProvider = { validToken }
        )

        // Multiple repository instances sharing the same underlying store/scope
        val repo1 = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store2,
            authScopeProvider = { validScope }
        )
        val repo2 = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store2,
            authScopeProvider = { validScope }
        )

        // Step 5: Launch concurrent coroutines attempting to submit the same command
        val results = coroutineScope {
            val d1 = async {
                repo1.createCustomer(
                    name = "شركة الأقصى التجارية",
                    phone = "0599112233",
                    address = "القدس",
                    operationId = commandId
                )
            }
            val d2 = async {
                // Short delay to ensure d1 enters first while receipt check is in flight
                delay(15)
                repo2.createCustomer(
                    name = "شركة الأقصى التجارية",
                    phone = "0599112233",
                    address = "القدس",
                    operationId = commandId
                )
            }
            listOf(d1.await(), d2.await())
        }

        // Step 6: Exactly 1 mutating outbound request must have executed!
        assertEquals("Exactly 1 mutating outbound POST request must be made across concurrent delayed 404 calls", 1, outboundPostCount.get())

        // One call must have succeeded
        val successCount = results.count { it.isSuccess }
        assertTrue("At least one coroutine must succeed with the authoritative result", successCount >= 1)

        // The other coroutine either failed admission or succeeded without a second network POST
        val failureCount = results.count { it.isFailure }
        if (failureCount > 0) {
            val failure = results.first { it.isFailure }.exceptionOrNull()
            assertTrue(
                "Admission failure must indicate command is already being submitted",
                failure?.message?.contains("Command is already being submitted") == true
            )
        }

        // Room command store must now reflect COMPLETED
        val finalRecord = store2.findCommand(companyId.value, actorId.value, deviceId.value, idempotencyKey)
        assertNotNull(finalRecord)
        assertEquals(CommandStatus.COMPLETED, finalRecord!!.status)
        db2.close()
    }

    @Test
    fun testFailureOrCancellation_releasesInFlightLock_noPermanentLock() = runBlocking {
        val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
        val store = RoomMerchantCommandStore(db, cryptoEngine)

        val commandId = "01JCV8X9M2NQW3TYZ4R5S67892"
        var shouldFailNetwork = true

        val mockTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.GET && request.path.contains("/receipts/status") -> {
                        TransportResponse(
                            statusCode = 404,
                            headers = mapOf("Content-Type" to "application/json"),
                            body = """{"error":{"code":"NOT_FOUND","message":"Not found"}}"""
                        )
                    }
                    request.method == HttpMethod.POST && request.path.contains("/customers") -> {
                        if (shouldFailNetwork) {
                            throw RuntimeException("Simulated transient socket timeout")
                        } else {
                            TransportResponse(
                                statusCode = 201,
                                headers = emptyMap(),
                                body = """{"id":"01JCV8X9M2NQW3TYZ4R5S67892","name_ar":"تاجر النصر","phone":"0599000000"}"""
                            )
                        }
                    }
                    else -> TransportResponse(statusCode = 200, emptyMap(), """{}""")
                }
            }
        }

        val apiClient = MobileMerchantApiClient(
            transport = mockTransport,
            baseOrigin = "https://api.example.com",
            tokenProvider = { validToken }
        )

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            commandStore = store,
            authScopeProvider = { validScope }
        )

        // Attempt 1 fails with transient socket timeout
        val res1 = repo.createCustomer(
            name = "تاجر النصر",
            phone = "0599000000",
            address = "نابلس - رفيديا",
            creditLimitIls = 1000.0,
            operationId = commandId
        )
        assertTrue("Attempt 1 must fail due to network error", res1.isFailure)

        // Verify in-flight admission was released in finally (no permanent lock)
        val admissionKey = "${companyId.value}:${actorId.value}:${deviceId.value}:$commandId"
        assertEquals("In-flight lock must be released on failure", false, ProductionTraderRepository.isInFlight(companyId.value, actorId.value, deviceId.value, commandId))

        // Attempt 2 succeeds now that network is back
        shouldFailNetwork = false
        val res2 = repo.createCustomer(
            name = "تاجر النصر",
            phone = "0599000000",
            address = "نابلس - رفيديا",
            creditLimitIls = 1000.0,
            operationId = commandId
        )
        assertTrue("Attempt 2 must succeed without permanent lock: ${res2.exceptionOrNull()?.message}", res2.isSuccess)

        val completed = store.findCommand(companyId.value, actorId.value, deviceId.value, "custcreate-$commandId")
        assertNotNull(completed)
        assertEquals(CommandStatus.COMPLETED, completed!!.status)
        db.close()
    }
}

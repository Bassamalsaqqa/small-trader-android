package com.example.data

import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.PayloadDigest
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.merchantread.MerchantReadResult
import com.example.data.mobile.merchantread.MerchantReadTokenProvider
import com.example.data.mobile.merchantread.SalesInvoicesQuery
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.InMemoryMerchantCommandStore
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.model.AppLanguage
import com.example.model.BasketItem
import com.example.model.ExpenseCategory
import com.example.model.InvoiceRecord
import com.example.model.Product
import com.example.model.ProductCategory
import com.example.model.CatalogDraft
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonNull
import androidx.lifecycle.viewModelScope
import com.example.model.TraderScreen
import com.example.model.WesternFormatters
import com.example.viewmodel.CatalogEntry
import com.example.viewmodel.MissingProductEditStatus
import com.example.viewmodel.ReadStatus
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pure Wire DTO Contract and Repository Integration Tests for ProductionTraderRepository Live Reads.
 *
 * UNEXECUTED: Designed as executable reference fixtures without requiring live Android/Gradle daemon execution.
 * Validates:
 * 1. Merging persisted server history with pending outbox invoices without dropping UNKNOWN_ACK events.
 * 2. Strict BigDecimal economics without Double conversion or synthetic fake basket items.
 * 3. Nullable balances and missing permissions (403 Forbidden) remaining null without fake 0 invention.
 * 4. On-demand single GET reads for customer statements and product movements (Zero N+1 full catalog queries).
 * 5. Bounded paging detection of has_more without cursor.
 * 6. Scoped generation token verification pre- and post-GET rejecting stale tokens.
 */
class ProductionTraderRepositoryReadWireTest {

    private val companyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
    private val deviceId = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val customerId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789C")
    private val productId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789D")
    private val validToken = "bearer_sample_token_length_min_20_chars_xyz"

    class QueueMockTransport : ReadClientTransport {
        var dropNextWrite = false
        val requests = mutableListOf<TransportRequest>()
        val responseQueue = mutableListOf<TransportResponse>()
        var defaultResponse = TransportResponse(200, emptyMap(), "{}")

        override fun execute(request: TransportRequest): TransportResponse {
            requests.add(request)
            if (dropNextWrite && request.method == HttpMethod.PUT) {
                dropNextWrite = false
                throw java.io.IOException("Dropped before delivery")
            }
            return if (responseQueue.isNotEmpty()) responseQueue.removeAt(0) else defaultResponse
        }
    }

    private fun createRepository(
        transport: ReadClientTransport,
        generation: Long = 1L,
        editPermissions: Set<String>? = null,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
        commands: InMemoryMerchantCommandStore = InMemoryMerchantCommandStore(),
        units: List<com.example.data.mobile.readclient.BootstrapUnit> = emptyList()
    ): Pair<ProductionTraderRepository, MerchantReadClient> {
        val tokenProvider = MerchantReadTokenProvider { reqComp, reqGen ->
            if (reqComp == companyId && (reqGen == null || reqGen == generation)) validToken else null
        }

        val readClient = MerchantReadClient(
            transport = transport,
            baseOrigin = "https://api.example.com",
            tokenProvider = tokenProvider
        )

        val apiClient = MobileMerchantApiClient(
            transport = transport,
            baseOrigin = "https://api.example.com",
            tokenProvider = { validToken }
        )

        val repo = ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            authScopeProvider = {
                CurrentAuthScope(
                    companyId = companyId,
                    actorId = actorId,
                    deviceId = deviceId,
                    token = validToken,
                    generation = generation
                )
            },
            ioDispatcher = dispatcher,
            commandStore = commands,
            bootstrapUnits = units,
            permissions = editPermissions ?: setOf("pos.sale", "purchases.manage", "purchasing.purchase.create",
                "purchasing.purchase.post", "purchasing.purchase.view", "purchasing.cost.view", "money.expense.view", "money.expense.manage", "reports.financial.view"),
            merchantReadClient = readClient
        )

        return Pair(repo, readClient)
    }

    // ------------------------------------------------------------------------
    @Test
    fun lateCustomerRefreshKeepsWalkInDetailAndRedaction() = checkLateCustomerPage(search = false)

    @Test
    fun lateCustomerSearchKeepsWalkInDetailAndRedaction() = checkLateCustomerPage(search = true)

    private fun checkLateCustomerPage(search: Boolean) = runBlocking {
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire)
        val id = customerId.value
        try {
            wire.response = TransportResponse(200, body = """{"id":"$id","name":"Cash","balance":"12.34"}""")
            assertEquals(BigDecimal("12.34"), repo.getCustomerDetail(id).getOrThrow().balanceExact)
            wire.response = TransportResponse(200, body = """
                {"company_id":"${companyId.value}","generated_at":"2026-12-01T10:00:00Z","has_more":false,
                 "next_cursor":null,"customers":[{"id":"$id","name":"Cash","code":null,"is_walk_in":false}]}
            """.trimIndent())
            val result = wire.delayed({
                if (search) repo.searchCustomers("Cash").getOrThrow().rows.single()
                else {
                    repo.refreshCustomers().getOrThrow()
                    repo.getCustomers().single()
                }
            }) {
                wire.response = TransportResponse(200, body = """{"id":"$id","name":"Cash","is_walk_in":true,"balance":null}""")
                assertTrue(repo.getCustomerDetail(id).getOrThrow().isWalkIn)
            }
            assertTrue(result.isWalkIn)
            assertNull(result.balanceExact)
            assertTrue(repo.getCustomers().single().isWalkIn)
            assertNull(repo.getCustomers().single().balanceExact)
        } finally {
            repo.close()
        }
    }

    @Test
    fun confirmedPriceRejectsCacheDriftAndPreservesExactWireValues() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport, editPermissions = setOf("inventory.product.manage"))
        val confirmed = Product(
            id = productId.value, nameAr = "سكر", nameEn = "Sugar", category = ProductCategory.PANTRY,
            barcode = "7290001234567", priceExact = BigDecimal("10.123400"), productUnitId = actorId.value,
            unitAr = "كغم", unitEn = "kg", stockCount = 100, accentHex = 0xFF2E7D32
        )
        @Suppress("UNCHECKED_CAST")
        val cache = ProductionTraderRepository::class.java.getDeclaredField("_productsFlow")
            .apply { isAccessible = true }.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<Product>>
        suspend fun submit() = repo.updateProductPrice(confirmed, BigDecimal("12.00"), repo.getCurrentSession())
        for (changed in listOf(
            confirmed.copy(priceExact = BigDecimal("10.123401")),
            confirmed.copy(priceExact = null),
            confirmed.copy(productUnitId = customerId.value)
        )) {
            cache.value = listOf(changed)
            assertTrue(submit().isFailure)
            assertEquals(changed, repo.findProductById(productId.value))
        }
        assertTrue(transport.requests.isEmpty())
        cache.value = listOf(confirmed.copy(priceExact = BigDecimal("10.1234")))
        val detail = """{"id":"${productId.value}","base_unit":{"id":"${actorId.value}"},"barcode":null,"sale_unit_id":"${actorId.value}","can_edit_sale_price":true}"""
        transport.responseQueue += TransportResponse(200, body = detail.replace("true", "false"))
        assertTrue(submit().isFailure)
        assertTrue(transport.requests.none { it.method == HttpMethod.PUT })
        transport.responseQueue += TransportResponse(200, body = detail)
        assertTrue(submit().isFailure)
        val firstKey = transport.requests.single { it.method == HttpMethod.PUT }.headers.getValue("Idempotency-Key")
        cache.value = emptyList()
        transport.responseQueue += TransportResponse(200, body = detail)
        transport.defaultResponse = TransportResponse(200, body = """{"id":"${productId.value}","sale_price":"12.00"}""")
        submit().getOrThrow()
        val request = transport.requests.last { it.method == HttpMethod.PUT }
        assertEquals(firstKey, request.headers.getValue("Idempotency-Key"))
        assertEquals(HttpMethod.PUT, request.method)
        assertEquals("""{"sale_price_change":{"previous":"10.123400","price":"12.00","unit_id":"${actorId.value}"}}""", request.body)
    }

    @Test
    fun creationReusesReviewedPayloadAcrossRestartWithoutInventingStockOrUnitIdentity() = runBlocking {
        val wire = QueueMockTransport()
        val store = InMemoryMerchantCommandStore()
        val kg = com.example.data.mobile.readclient.BootstrapUnit(actorId, "kg", "Kilogram", "kg", true, 3)
        val box = com.example.data.mobile.readclient.BootstrapUnit(customerId, "box", "Box", null, false, 0)
        val grants = setOf("inventory.product.manage", "inventory.cost.view")
        fun open(generation: Long, permissions: Set<String> = grants) = createRepository(
            wire, generation, permissions, commands = store, units = listOf(kg, box)
        ).first
        val draft = CatalogCreation("زيت", "Oil", "001234", box.id, BigDecimal("19.90"), BigDecimal("8.75"))
        val first = open(1L)
        try {
            assertTrue(runCatching { first.createCatalogProduct(draft.copy(price = BigDecimal("1.234"))) }.isFailure)
            assertTrue(runCatching { first.createCatalogProduct(draft.copy(unitId = productId)) }.isFailure)
            assertTrue(wire.requests.isEmpty())
            wire.defaultResponse = TransportResponse(201, body = """{"price_ils":"19.90","name":"Oil"}""")
            assertTrue(runCatching { first.createCatalogProduct(draft) }.isFailure)
            assertTrue(first.getProducts().isEmpty())
            val fields = StrictJsonParser.parseObject(wire.requests.single().body!!).properties
            assertEquals(box.id.value, fields.getValue("base_unit_id").asString())
            assertEquals("001234", fields.getValue("barcode").asString())
            assertEquals("19.90", fields.getValue("price_ils").asString())
            assertFalse(fields.containsKey("stock_count"))
        } finally { first.close() }
        val restricted = open(2L, grants - "inventory.cost.view")
        try {
            assertTrue(runCatching { restricted.pendingCatalogCreation() }.isFailure)
            assertTrue(runCatching { restricted.createCatalogProduct(draft) }.isFailure)
            assertTrue(runCatching { restricted.createCatalogProduct(draft.copy(cost = null)) }.isFailure)
            assertEquals(1, wire.requests.size)
        } finally { restricted.close() }
        // The original unit has since been retired. Only the original command may be retried.
        val next = createRepository(wire, 3L, grants, commands = store, units = listOf(kg)).first
        try {
            val restored = checkNotNull(next.pendingCatalogCreation())
            assertEquals(draft.copy(pendingKey = wire.requests.single().headers.getValue("Idempotency-Key")), restored)
            assertTrue(runCatching { next.createCatalogProduct(restored.copy(nameAr = "مختلف")) }.isFailure)
            assertEquals(1, wire.requests.size)
            val receipt = TransportResponse(201, body =
                """{"id":"${productId.value}","name":"Oil","sku":"M-32","price_ils":"19.90","stock_count":"0.0000"}""")
            val conflicts = listOf(
                mapOf("Idempotency-Key" to "wrong"),
                mapOf("Company-Id" to actorId.value),
                mapOf("Idempotency-Key" to checkNotNull(restored.pendingKey), "x-idempotency-key" to "wrong"),
                mapOf("Company-Id" to companyId.value, "X-Company-Id" to actorId.value)
            )
            for (status in listOf(200, 201)) for (headers in conflicts) {
                wire.responseQueue += receipt.copy(statusCode = status, headers = headers)
                assertTrue(runCatching { next.createCatalogProduct(restored) }.isFailure)
                assertEquals(restored, next.pendingCatalogCreation())
            }
            // A legacy success without optional receipt headers is still supported.
            wire.responseQueue += receipt
            wire.defaultResponse = TransportResponse(503, body = "{}")
            val created = next.createCatalogProduct(restored)
            assertEquals(productId, created.id)
            assertFalse(created.inCatalog)
            assertTrue(next.getProducts().isEmpty())
            val requests = wire.requests.filter { it.method == HttpMethod.POST }
            assertEquals(2 + 2 * conflicts.size, requests.size)
            assertNull(requests.first().headers["X-Product-Create-Recovery"])
            for (retry in requests.drop(1)) {
                assertEquals(restored.pendingKey, retry.headers["Idempotency-Key"])
                assertEquals(requests.first().body, retry.body)
                assertEquals("v1", retry.headers["X-Product-Create-Recovery"])
            }
            assertNull(next.pendingCatalogCreation())
            assertTrue(runCatching { next.createCatalogProduct(restored) }.isFailure)
            assertEquals(requests.size, wire.requests.count { it.method == HttpMethod.POST })
        } finally { next.close() }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun verifiedProductCorrectionBelongsOnlyToTheSubmittingForm() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wire = QueueMockTransport()
        val unit = com.example.data.mobile.readclient.BootstrapUnit(actorId, "kg", "Kilogram", "kg", true, 3)
        val (repo, _) = createRepository(wire, editPermissions = setOf("inventory.product.manage"),
            dispatcher = dispatcher, units = listOf(unit))
        Dispatchers.setMain(dispatcher)
        val vm = TraderViewModel(repo)
        try {
            wire.defaultResponse = TransportResponse(503, body = "{}")
            val original = CatalogCreation("زيت", "Oil", "001234", unit.id, BigDecimal("19.90"), null)
            assertTrue(runCatching { repo.createCatalogProduct(original) }.isFailure)
            vm.openCustomItemDialog(true)
            val pending = checkNotNull(vm.pendingCatalogCreation())
            val key = checkNotNull(pending.pendingKey)
            val hash = PayloadDigest.fromUtf8String(checkNotNull(wire.requests.single().body)).hexString
            wire.defaultResponse = TransportResponse(422, mapOf("Idempotency-Key" to key), """
                {"error":{"code":"PRODUCT_CREATE_REJECTED","message":"Product creation was rejected.","details":{
                 "version":"v1","command_type":"product_create","status":"rejected","company_id":"${companyId.value}",
                 "idempotency_key":"$key","request_sha256":"$hash"}}}
            """.trimIndent())
            vm.createCatalogProduct(pending)
            advanceUntilIdle()
            assertTrue(vm.catalogForm.failure.value?.rejected == true)
            assertEquals(CatalogEntry(original), vm.catalogForm.entry)
            assertNull(vm.pendingCatalogCreation())
            vm.createCatalogProduct(original.copy(barcode = "001235"))
            advanceUntilIdle()
            assertEquals(3, wire.requests.size)
            assertTrue(wire.requests.last().headers.getValue("Idempotency-Key") != key)
            assertNull(wire.requests.last().headers["X-Product-Create-Recovery"])
            vm.switchUserSession(vm.uiState.value.currentSession.copy(permissions = emptySet()))
            assertFalse(vm.uiState.value.isCustomItemDialogOpen)
            assertEquals(CatalogEntry(), vm.catalogForm.entry)
            assertNull(vm.catalogForm.failure.value)
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun catalogRetryUsesDetailAndRequiresAcknowledgmentWithoutCachedProduct() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport, editPermissions = setOf("inventory.product.manage", "inventory.cost.view"))
        transport.defaultResponse = TransportResponse(200, body = """
            {"id":"${productId.value}","base_unit":{"id":"${actorId.value}"},"name_ar":null,"name_en":"Sugar",
             "barcode":"00123","cost_ils":"30.123456","can_edit_names":true,"can_edit_cost":true,"can_edit_barcode":true}
        """.trimIndent())
        val original = repo.loadProductEdit(productId.value)
        val detail = transport.defaultResponse
        assertNull(original.nameAr)
        assertEquals("Sugar", original.nameEn)
        assertEquals(HttpMethod.GET, transport.requests.single().method)
        val draft = CatalogDraft("سكر", "Sugar", "00.4,56", BigDecimal.ZERO)
        transport.defaultResponse = TransportResponse(200, body = """{"id":"${productId.value}"}""")
        assertTrue(runCatching { repo.saveProductEdit(original, draft) }.isFailure)
        val first = transport.requests.last { it.method == HttpMethod.PUT }
        assertEquals(HttpMethod.PUT, first.method)
        assertEquals(transport.requests.first().path, first.path)
        val key = first.headers.getValue("Idempotency-Key")
        java.util.UUID.fromString(key)
        val root = StrictJsonParser.parseObject(requireNotNull(first.body)).properties
        assertEquals(setOf("catalog_edit"), root.keys)
        val edit = root.getValue("catalog_edit").asObject().properties
        assertEquals(setOf("unit_id", "name_ar", "barcode", "cost"), edit.keys)
        assertEquals(actorId.value, edit.getValue("unit_id").asString())
        fun change(field: String) = edit.getValue(field).asObject().properties
        assertEquals(StrictJsonNull, change("name_ar").getValue("previous"))
        assertEquals("سكر", change("name_ar").getValue("value").asString())
        assertEquals("30.123456", change("cost").getValue("previous").asString())
        assertEquals("0.00", change("cost").getValue("value").asString())
        assertEquals("00123", change("barcode").getValue("previous").asString())
        assertEquals("00.4,56", change("barcode").getValue("value").asString())
        transport.defaultResponse = TransportResponse(200, body = """{"id":"${productId.value}","catalog_saved":true}""")
        transport.responseQueue += detail
        assertTrue(runCatching { repo.saveProductEdit(original, draft) }.isFailure)
        assertTrue(runCatching { repo.saveProductEdit(original, draft.copy(barcode = "00123")) }.isFailure)
        transport.defaultResponse = TransportResponse(200, body = """{"id":"${productId.value}","catalog_saved":true,"barcode":"00.4,56"}""")
        transport.responseQueue += detail
        repo.saveProductEdit(original, draft)
        val writes = transport.requests.filter { it.method == HttpMethod.PUT }
        assertEquals(3, writes.size)
        assertTrue(writes.all { it.headers["Idempotency-Key"] == key && it.body == first.body })
        assertNull(repo.findProductById(productId.value))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun reportDenialHidesCompletedCountAndClosesDialogWithoutDiscardingPendingCount() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wire = QueueMockTransport()
        val today = WesternFormatters.currentDate()
        val summary = TransportResponse(200, body = """
            {"company_id":"${companyId.value}","shift_date":"$today","currency":"ILS","currency_minor_units":2,
             "approved_cash_account_id":"01JMB000000000000000000004","opening_float":null,"cash_sales":"0.00","cash_collections":"0.00","cash_disbursements":"0.00",
             "operating_expenses":"0.00","expected_cash":null,"sales_count":0}
        """.trimIndent())
        val denied = TransportResponse(403, body = """{"error":{"code":"FORBIDDEN","message":"Denied"}}""")
        val (repo, _) = createRepository(wire, dispatcher = dispatcher)
        Dispatchers.setMain(dispatcher)
        try {
            val available = TransportResponse(200, body = summary.body.replace("\"expected_cash\":null", "\"expected_cash\":\"10.00\""))
            wire.responseQueue += available
            repo.refreshShiftSummary().getOrThrow()
            wire.responseQueue += TransportResponse(200, body = """
                {"id":"${productId.value}","shift_closure_id":"${productId.value}","shift_date":"$today","currency":"ILS","currency_minor_units":2,
                 "success":true,"observation_recorded":true,"is_shift_closed":false,"closed_at":"${today}T10:00:00Z",
                 "expected_cash":"10.00","counted_cash":"12.00","variance":"2.00","variance_status":"OVERAGE"}
            """.trimIndent())
            wire.responseQueue += available
            val completed = repo.closeShift(BigDecimal("12.00"), commandId = "saved-count").getOrThrow()
            wire.defaultResponse = TransportResponse(503, body = "{}")
            assertTrue(repo.closeShift(BigDecimal("13.00"), commandId = "pending-count").isFailure)
            val pending = checkNotNull(repo.getActiveDraftRecord("shift_close"))
            val vm = TraderViewModel(repo)
            try {
                val screen = TraderScreen.FINANCIAL_REPORTS
                vm.navigateTo(screen)
                advanceUntilIdle()
                for (denyTreasury in listOf(false, true)) {
                    assertEquals(completed, vm.uiState.value.shiftCloseSuccessSnapshot)
                    vm.openShiftCloseDialog(true)
                    assertEquals("13.00", vm.uiState.value.shiftCloseCountedCashInput)
                    wire.responseQueue += denied // Home has its own grant.
                    if (denyTreasury) wire.responseQueue += summary
                    wire.responseQueue += denied
                    vm.loadScreen(screen, retry = true)
                    advanceUntilIdle()
                    val hidden = vm.uiState.value
                    assertTrue(hidden.reportAccessDenied)
                    assertEquals(ReadStatus.FAILED, hidden.readStatus[screen])
                    assertFalse(hidden.isShiftCloseDialogOpen)
                    assertNull(hidden.liveShiftSummary)
                    assertNull(hidden.liveTreasurySummary)
                    assertNull(hidden.shiftCloseSuccessSnapshot)
                    assertNull(repo.getLatestCompletedShiftClose())
                    assertNull(hidden.activeShiftCloseDraft)
                    assertTrue(hidden.shiftCloseCountedCashInput.isEmpty())
                    vm.openShiftCloseDialog(true)
                    assertFalse(vm.uiState.value.isShiftCloseDialogOpen)
                    assertEquals(pending, repo.getActiveDraftRecord("shift_close"))
                    wire.responseQueue += summary
                    assertNull(checkNotNull(repo.refreshShiftSummary().getOrThrow()).expectedCash)
                    advanceUntilIdle()
                    assertFalse(vm.uiState.value.reportAccessDenied)
                    assertTrue(vm.uiState.value.isShiftCloseRecovering)
                    assertEquals(completed, vm.uiState.value.shiftCloseSuccessSnapshot)
                }
            } finally { vm.viewModelScope.cancel() }
        } finally {
            repo.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun unreadableForbiddenReportResponsesStillRevokeAccess() = runBlocking {
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Unreadable", 403)
            }
        }
        val (repo, _) = createRepository(transport)
        try {
            assertTrue(repo.refreshShiftSummary().exceptionOrNull() is SecurityException)
            assertTrue(repo.refreshTreasuryReport().exceptionOrNull() is SecurityException)
            assertTrue(repo.reportAccess.value.denied)
        } finally { repo.close() }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun reportsRequestTheirOwnFreshDataOnlyForAuthorizedSessions() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val screen = TraderScreen.FINANCIAL_REPORTS
        Dispatchers.setMain(dispatcher)
        try {
            for (allowed in listOf(false, true)) {
                val wire = QueueMockTransport()
                val permissions = if (allowed) setOf("reports.financial.view") else setOf("money.cash.view")
                val (repo, _) = createRepository(wire, editPermissions = permissions, dispatcher = dispatcher)
                val vm = TraderViewModel(repo)
                try {
                    wire.defaultResponse = TransportResponse(503, body = "{}")
                    vm.navigateTo(screen)
                    vm.loadScreen(screen)
                    vm.loadScreen(screen)
                    advanceUntilIdle()
                    if (!allowed) {
                        assertTrue(wire.requests.isEmpty())
                        continue
                    }
                    val paths = listOf("/home", "/reports/shift-summary", "/reports/treasury")
                    assertEquals(ReadStatus.FAILED, vm.uiState.value.readStatus[screen])
                    assertEquals(3, wire.requests.size)
                    assertTrue(paths.all { path -> wire.requests.count { it.path.endsWith(path) } == 1 })
                    vm.loadScreen(screen, retry = true)
                    advanceUntilIdle()
                    assertEquals(6, wire.requests.size)
                    assertTrue(wire.requests.all { it.method == HttpMethod.GET })
                    for (request in wire.requests) {
                        val expected = if (request.path.endsWith("/reports/shift-summary")) "v1" else null
                        assertEquals(expected, request.headers["X-Shift-Review"])
                    }
                } finally {
                    repo.close()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun historyLoadsOnEntryAndRetriesWithoutEverReadingForARestrictedCashier() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val screen = TraderScreen.INVOICES_HISTORY
        Dispatchers.setMain(dispatcher)
        try {
            for (allowed in listOf(false, true)) {
                val wire = QueueMockTransport()
                val permissions = if (allowed) setOf("sales.invoice.view") else setOf("sales.invoice.create")
                val (repo, _) = createRepository(wire, editPermissions = permissions, dispatcher = dispatcher)
                val vm = TraderViewModel(repo)
                try {
                    vm.navigateTo(screen)
                    wire.defaultResponse = TransportResponse(503, body = "{}")
                    vm.loadScreen(screen)
                    vm.loadScreen(screen)
                    advanceUntilIdle()
                    if (!allowed) {
                        vm.loadScreen(screen, retry = true)
                        vm.loadMoreInvoices()
                        advanceUntilIdle()
                        assertTrue(wire.requests.isEmpty())
                        assertTrue(vm.uiState.value.invoices.isEmpty())
                        continue
                    }
                    assertEquals(ReadStatus.FAILED, vm.uiState.value.readStatus[screen])
                    assertEquals(1, wire.requests.size)
                    wire.defaultResponse = TransportResponse(200, body = """
                        {"company_id":"${companyId.value}","count":1,"has_more":false,"next_cursor":null,
                         "invoices":[{"id":"01JCV8X9M2NQW3TYZ4R5S6789E","invoice_number":"INV-2026-0001",
                         "status":"posted","customer_id":"${customerId.value}","customer_name":"Customer",
                         "date":"2026-12-20","subtotal":"10.00","discount":"0.00","tax":"1.60",
                         "total":"11.60","paid":"11.60","remaining":"0.00","currency":"ILS",
                         "currency_minor_units":2,"payment_status":"PAID_CASH","created_at":"2026-12-20T10:47:54Z"}]}
                    """.trimIndent())
                    vm.loadScreen(screen, retry = true)
                    advanceUntilIdle()
                    val history = vm.uiState.value
                    assertEquals(ReadStatus.READY, history.readStatus[screen])
                    val row = history.invoices.single()
                    assertEquals("INV-2026-0001", row.serverInvoiceNumber)
                    assertEquals(0, BigDecimal("11.60").compareTo(row.settledPaidExact))
                    assertEquals(2, wire.requests.size)
                    assertTrue(wire.requests.all { it.method == HttpMethod.GET && it.path.endsWith("/sales/invoices") })
                    vm.navigateTo(TraderScreen.HOME)
                    vm.navigateTo(screen)
                    wire.defaultResponse = TransportResponse(403, body = "{}")
                    vm.loadScreen(screen)
                    advanceUntilIdle()
                    assertEquals(ReadStatus.FAILED, vm.uiState.value.readStatus[screen])
                    assertEquals(3, wire.requests.size)
                } finally {
                    vm.viewModelScope.cancel()
                    repo.close()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun editable(cost: Boolean = true) = TransportResponse(200, body = """
        {"id":"${productId.value}","base_unit":{"id":"${actorId.value}"},"barcode":null,
         "name_ar":null,"name_en":"Old","can_edit_names":true,"cost_ils":"3.00","can_edit_cost":$cost}
    """.trimIndent())

    @Test
    fun acknowledgedEditWithFailedLookupReloadsWithoutReplay() = verifyFailedLookup(true)

    @Test
    fun ambiguousEditWithFailedLookupRecoversOriginalAfterReload() = verifyFailedLookup(false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun verifyFailedLookup(confirmed: Boolean) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val wire = QueueMockTransport()
        val (repo, _) = createRepository(wire, editPermissions = setOf("inventory.product.manage", "pos.sale"),
            dispatcher = dispatcher)
        fun page(name: String) = TransportResponse(200, body = """
            {"company_id":"${companyId.value}","catalog_snapshot_version":"1","generated_at":"2026-11-25T08:00:00Z",
             "has_more":false,"next_cursor":null,"products":[{
               "id":"${productId.value}","sku":"A","barcode":null,"name":"$name","unit_price":"1.00",
               "tax_rate_id":null,"tax_rate":null,"is_tracked":true,"available_quantity":"100.000000",
               "base_unit":{"id":"${actorId.value}","code":"kg","name":"kg"},
               "default_unit":{"product_unit_id":"${customerId.value}","unit_id":"${actorId.value}",
                               "conversion_to_base":"1.000000","sale_price":"1.00"},"units":[]}]}
        """.trimIndent())
        val ack = TransportResponse(200, body = """{"id":"${productId.value}","catalog_saved":true}""")
        Dispatchers.setMain(dispatcher)
        try {
            val vm = TraderViewModel(repo)
            try {
                val catalog = TraderScreen.PRODUCTS_CATALOG
                wire.defaultResponse = page("Old")
                vm.navigateTo(catalog)
                vm.loadScreen(catalog)
                advanceUntilIdle()
                assertEquals(ReadStatus.READY, vm.uiState.value.readStatus[catalog])
                vm.selectProductForDetail(vm.uiState.value.products.single())
                advanceUntilIdle()
                wire.defaultResponse = editable()
                val original = vm.loadProductEdit(productId.value)
                wire.dropNextWrite = !confirmed
                if (confirmed) wire.responseQueue += ack
                wire.defaultResponse = TransportResponse(503, body = "{}")
                val result = runCatching { vm.saveProductEdit(original, CatalogDraft("", "First", "", null)) }
                advanceUntilIdle()
                assertEquals(confirmed, result.isSuccess)
                val first = wire.requests.single { it.method == HttpMethod.PUT }
                assertEquals(HttpMethod.GET, wire.requests.last().method)
                assertEquals(productId.value, wire.requests.last().queryParams["ids"])
                val state = vm.uiState.value
                assertEquals(TraderScreen.PRODUCT_DETAIL, state.currentScreen)
                assertNull(state.selectedProductForDetail)
                assertTrue(state.products.isEmpty())
                assertNull(state.readStatus[catalog])
                assertEquals(if (confirmed) MissingProductEditStatus.CONFIRMED else MissingProductEditStatus.UNCONFIRMED,
                    state.missingProductEditStatus)
                assertTrue(vm.navigateBack())
                assertEquals(catalog, vm.uiState.value.currentScreen)
                wire.defaultResponse = page("Reloaded")
                vm.loadScreen(catalog)
                advanceUntilIdle()
                vm.selectProductForDetail(vm.uiState.value.products.single())
                advanceUntilIdle()
                assertNull(vm.uiState.value.missingProductEditStatus)
                wire.defaultResponse = editable()
                val review = vm.reviewProductEdit(productId.value)
                assertEquals(1, wire.requests.count { it.method == HttpMethod.PUT })
                if (confirmed) {
                    assertNull(review)
                } else {
                    requireNotNull(review)
                    assertEquals("First", review.changes["name_en"]?.second)
                    wire.responseQueue += editable()
                    wire.responseQueue += ack
                    vm.retryProductEdit(review)
                    val writes = wire.requests.filter { it.method == HttpMethod.PUT }
                    assertEquals(2, writes.size)
                    assertEquals(first.body, writes.last().body)
                    assertEquals(first.headers.getValue("Idempotency-Key"), writes.last().headers.getValue("Idempotency-Key"))
                }
            } finally {
                vm.viewModelScope.cancel()
                repo.close()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun droppedBeforeDeliveryRequiresExplicitReviewAndFreshCostPermission() = runBlocking {
        val wire = QueueMockTransport()
        val (repo, _) = createRepository(wire, editPermissions = setOf("inventory.product.manage", "inventory.cost.view"))
        wire.defaultResponse = editable()
        val original = repo.loadProductEdit(productId.value)
        val draft = CatalogDraft("", "First", "", BigDecimal.ONE)
        wire.dropNextWrite = true
        assertTrue(runCatching { repo.saveProductEdit(original, draft) }.isFailure)
        val first = wire.requests.single { it.method == HttpMethod.PUT }
        assertTrue(runCatching { repo.saveProductEdit(original, draft.copy(nameEn = "Other", cost = null)) }.isFailure)
        val review = requireNotNull(repo.reviewProductEdit(productId.value))
        assertEquals("First", review.changes["name_en"]?.second)
        assertEquals("1.00", review.changes["cost"]?.second)
        wire.defaultResponse = editable(false)
        assertTrue(runCatching { repo.reviewProductEdit(productId.value) }.isFailure)
        assertTrue(runCatching { repo.retryProductEdit(review) }.isFailure)
        assertTrue(runCatching { repo.saveProductEdit(original, draft) }.isFailure)
        assertEquals(1, wire.requests.count { it.method == HttpMethod.PUT })
        wire.responseQueue += editable()
        wire.defaultResponse = TransportResponse(200, body = """{"id":"${productId.value}","catalog_saved":true}""")
        repo.retryProductEdit(review)
        assertTrue(runCatching { repo.retryProductEdit(review) }.isFailure)
        val writes = wire.requests.filter { it.method == HttpMethod.PUT }
        assertEquals(2, writes.size)
        assertEquals(first.body, writes.last().body)
        assertEquals(first.headers["Idempotency-Key"], writes.last().headers["Idempotency-Key"])
    }

    @Test
    fun onlyVerifiedFirstCatalogChangedReleasesTheDraft() = runBlocking {
        val json = mapOf("Content-Type" to "application/json")
        fun conflict(code: String = "CATALOG_CHANGED", headers: Map<String, String> = json) =
            TransportResponse(409, headers, """{"error":{"code":"$code","message":"Refresh the product or edit it on the web."}}""")
        val verified = conflict()
        for (response in listOf(verified, conflict(headers = mapOf("Content-Type" to "text/html")), conflict("CONFLICT"),
            conflict(headers = json + ("X-Company-Id" to actorId.value)),
            conflict(headers = json + ("Idempotency-Key" to "wrong")))) {
            val wire = QueueMockTransport()
            val (repo, _) = createRepository(wire, editPermissions = setOf("inventory.product.manage"))
            wire.defaultResponse = editable()
            val original = repo.loadProductEdit(productId.value)
            val draft = CatalogDraft("", "First", "", null)
            wire.responseQueue += response
            assertTrue(runCatching { repo.saveProductEdit(original, draft) }.isFailure)
            val key = wire.requests.single { it.method == HttpMethod.PUT }.headers.getValue("Idempotency-Key")
            fun status() = repo.commandStore.findCommand(companyId.value, actorId.value, deviceId.value, key)?.status?.name
            if (response === verified) {
                assertEquals("FAILED", status())
                wire.responseQueue += TransportResponse(200, body = """{"id":"${productId.value}","catalog_saved":true}""")
                repo.saveProductEdit(original, draft.copy(nameEn = "Corrected"))
                assertFalse(key == wire.requests.last { it.method == HttpMethod.PUT }.headers["Idempotency-Key"])
            } else {
                assertEquals("UNKNOWN_ACK", status())
                wire.responseQueue.addAll(listOf(editable(), verified))
                assertTrue(runCatching { repo.saveProductEdit(original, draft) }.isFailure)
                assertEquals("UNKNOWN_ACK", status())
                assertEquals(key, wire.requests.last { it.method == HttpMethod.PUT }.headers["Idempotency-Key"])
            }
        }
    }

    @Test
    fun missingCapabilitiesAndOtherSessionCannotWrite() = runBlocking {
        val transport = QueueMockTransport()
        val grants = setOf("inventory.product.manage")
        val (repo, _) = createRepository(transport, editPermissions = grants)
        transport.defaultResponse = TransportResponse(200, body = """
            {"id":"${productId.value}","base_unit":{"id":"${actorId.value}"},"barcode":null,
             "can_edit_cost":true,"cost_ils":"200.00","can_edit_barcode":true}
        """.trimIndent())
        val original = repo.loadProductEdit(productId.value)
        assertFalse(original.canEditNames)
        assertFalse(original.canEditCost)
        assertNull(original.cost)
        val draft = CatalogDraft("", "", "00-A", null)
        val (other, _) = createRepository(transport, generation = 2L, editPermissions = grants)
        assertTrue(runCatching { other.saveProductEdit(original, draft) }.isFailure)
        assertTrue(runCatching { repo.saveProductEdit(original, draft.copy(nameEn = "New")) }.isFailure)
        assertTrue(runCatching { repo.saveProductEdit(original, draft.copy(cost = BigDecimal.ONE)) }.isFailure)
        assertTrue(runCatching { repo.saveProductEdit(original, draft.copy(barcode = "")) }.isFailure)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun clearingCostRequiresExistingCostAndBlankInput() {
        assertTrue(com.example.model.clearingCost(BigDecimal.ZERO, ""))
        assertFalse(com.example.model.clearingCost(null, ""))
        assertFalse(com.example.model.clearingCost(BigDecimal.ONE, "0"))
    }

    // 1. Invoices Refresh & Outbox Merge Test
    // ------------------------------------------------------------------------
    @Test
    fun testRefreshInvoices_MergesServerWithPendingOutboxWithoutDroppingUnknownAck() = runBlocking {
        val transport = QueueMockTransport()

        // 1. Response for sales invoices index
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 2,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S6789E",
                            "invoice_number": "INV-202611-0001",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Tariq Hardware",
                            "date": "2026-11-18",
                            "subtotal": "250.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "250.00",
                            "paid": "250.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-18T14:30:00Z"
                        },
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S6789F",
                            "invoice_number": "INV-202611-0002",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Nablus Wholesale",
                            "date": "2026-11-18",
                            "subtotal": "800.00",
                            "discount": "50.00",
                            "tax": "0.00",
                            "total": "750.00",
                            "paid": "200.00",
                            "remaining": "550.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PARTIAL",
                            "created_at": "2026-11-18T15:10:00Z"
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)

        // Seed local outbox with 1 pending sale and 1 unknown ACK sale
        val demoProduct = Product(
            id = productId.value,
            nameAr = "سكر 1 كغم",
            nameEn = "Sugar 1kg",
            category = ProductCategory.PANTRY,
            barcode = "7290001234567",
            priceExact = BigDecimal("10.00"),
            unitAr = "كغم",
            unitEn = "kg",
            stockCount = 100,
            accentHex = 0xFF2E7D32
        )

        val pendingSale = InvoiceRecord(
            id = "local-pending-uuid-001",
            invoiceNumber = 9991,
            timestamp = "2026-11-18 16:00:00",
            items = listOf(BasketItem(product = demoProduct, quantity = BigDecimal("2"))),
            subtotalExact = BigDecimal("20.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("20.00"),
            cashReceivedExact = BigDecimal("20.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Local Pending Outbox",
            cashierNameAr = "كاشير",
            cashierNameEn = "Cashier",
            isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440001",
            outboxStatus = "PENDING_SYNC"
        )

        val unknownAckSale = InvoiceRecord(
            id = "local-unknown-ack-uuid-002",
            invoiceNumber = 9992,
            timestamp = "2026-11-18 16:05:00",
            items = listOf(BasketItem(product = demoProduct, quantity = BigDecimal("5"))),
            subtotalExact = BigDecimal("50.00"),
            discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("50.00"),
            cashReceivedExact = BigDecimal("50.00"),
            changeReturnedExact = BigDecimal.ZERO,
            customerNote = "Unknown Ack Outbox",
            cashierNameAr = "كاشير",
            cashierNameEn = "Cashier",
            isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440002",
            outboxStatus = "UNKNOWN_ACK"
        )

        // Pre-seed local repository invoices flow
        val invoicesFlowField = ProductionTraderRepository::class.java.getDeclaredField("_invoicesFlow")
        invoicesFlowField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = invoicesFlowField.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<InvoiceRecord>>
        flow.value = listOf(pendingSale, unknownAckSale)

        // Execute refreshInvoices
        val result = repo.refreshInvoices(SalesInvoicesQuery(limit = 30))

        assertTrue(result.exceptionOrNull()?.toString() ?: "Expected success", result.isSuccess)
        val mergedList = result.getOrThrow()

        // 4 total: 2 pending/unknown local outbox + 2 server invoices
        assertEquals(4, mergedList.size)

        // Verify pending local outbox invoices were preserved without being dropped
        val pendingFound = mergedList.firstOrNull { it.id == "local-pending-uuid-001" }
        assertNotNull(pendingFound)
        assertEquals("PENDING_SYNC", pendingFound!!.outboxStatus)
        assertEquals(1, pendingFound.items.size)

        val unknownAckFound = mergedList.firstOrNull { it.id == "local-unknown-ack-uuid-002" }
        assertNotNull(unknownAckFound)
        assertEquals("UNKNOWN_ACK", unknownAckFound!!.outboxStatus)

        // Verify server-originated invoice: items must be empty list (NOT fake synthesized items!)
        val serverInv1 = mergedList.firstOrNull { it.serverInvoiceUlid == "01JCV8X9M2NQW3TYZ4R5S6789E" }
        assertNotNull(serverInv1)
        assertEquals("INV-202611-0001", serverInv1!!.serverInvoiceNumber)
        assertEquals(BigDecimal("250.00"), serverInv1.netTotalExact)
        assertEquals(BigDecimal("250.00"), serverInv1.cashReceivedExact)
        assertEquals(BigDecimal("0.00"), serverInv1.remainingDebitExact)
        assertTrue(serverInv1.isPaidInFull)
        assertTrue(serverInv1.items.isEmpty()) // Invariant: No synthetic basket lines

        // Verify partial invoice
        val serverInv2 = mergedList.firstOrNull { it.serverInvoiceUlid == "01JCV8X9M2NQW3TYZ4R5S6789F" }
        assertNotNull(serverInv2)
        assertEquals(BigDecimal("750.00"), serverInv2!!.netTotalExact)
        assertEquals(BigDecimal("200.00"), serverInv2.cashReceivedExact)
        assertEquals(BigDecimal("550.00"), serverInv2.remainingDebitExact)
        assertFalse(serverInv2.isPaidInFull)

        // Verify bounded paging gap status
        assertFalse(repo.invoicesHasMoreFlow.value)
    }

    // ------------------------------------------------------------------------
    // 2. Bounded Paging has_more and next_cursor Test
    // ------------------------------------------------------------------------
    @Test
    fun testRefreshInvoices_SurfacesBoundedPagingHasMoreWithCursor() = runBlocking {
        val transport = QueueMockTransport()
        val nextCursorToken = "eyJ2IjoxLCJjIjoiMDFKQ1Y4WDkiLCJmaCI6ImFiYzEyMyIsInAiOiIwMUpDLi4ifQ.cursor_sig"
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 1,
                    "has_more": true,
                    "next_cursor": "$nextCursorToken",
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S6789G",
                            "invoice_number": "INV-202611-0099",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": null,
                            "date": "2026-11-18",
                            "subtotal": "100.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.00",
                            "paid": "100.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": null
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)
        val result = repo.refreshInvoices(SalesInvoicesQuery(limit = 1))

        assertTrue(result.exceptionOrNull()?.toString() ?: "Expected success", result.isSuccess)
        // has_more and next_cursor are surfaced faithfully
        assertTrue(repo.invoicesHasMoreFlow.value)
        assertEquals(nextCursorToken, repo.invoicesNextCursorFlow.value)

        // Ensure request did not invent offset or page parameter
        val req = transport.requests.last()
        assertEquals(HttpMethod.GET, req.method)
        assertEquals("/api/mobile/v1/companies/${companyId.value}/sales/invoices", req.path)
        assertEquals("1", req.queryParams["limit"])
        assertNull(req.queryParams["offset"])
        assertNull(req.queryParams["page"])
        assertNull(req.queryParams["cursor"])
    }

    // ------------------------------------------------------------------------
    // 3. Home Dashboard Metrics: Null Preserved (No Fake Zeroes)
    // ------------------------------------------------------------------------
    @Test
    fun testRefreshHomeMetrics_Forbidden403PreservesNullNoFakeZeroes() = runBlocking {
        val transport = QueueMockTransport()
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 403,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "code": "FORBIDDEN",
                    "message": "Action is unauthorized. Missing required permissions."
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)
        val result = repo.refreshHomeMetrics()

        assertTrue(result.exceptionOrNull()?.toString() ?: "Expected success", result.isSuccess)
        // Must remain null; never coerced to 0.00 ₪
        assertNull(result.getOrThrow())
        assertNull(repo.homeMetricsFlow.value)
    }

    @Test
    fun testRefreshHomeMetrics_SuccessPreservesExactBigDecimalsAndNullDrawer() = runBlocking {
        val transport = QueueMockTransport()
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "today": "2026-11-18",
                    "sales_today_count": 14,
                    "sales_today_total": "3420.50",
                    "cash_in_drawer": null,
                    "low_stock_count": 3,
                    "total_receivables": "8900.25",
                    "total_payables": null,
                    "recent_invoices": [],
                    "business_info": {
                        "name_ar": "سوبرماركت التاجر",
                        "name_en": "Trader Market",
                        "city_ar": "", "city_en": "", "phone": "", "tax_number": "",
                        "default_currency": "ILS",
                        "default_currency_minor_units": 2
                    }
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)
        val result = repo.refreshHomeMetrics()

        assertTrue(result.exceptionOrNull()?.toString() ?: "Expected success", result.isSuccess)
        val home = result.getOrThrow()
        assertNotNull(home)
        assertEquals(14, home!!.salesTodayCount)
        assertEquals(BigDecimal("3420.50"), home.salesTodayTotal)
        assertNull(home.cashInDrawer) // Invariant: Null preserved when drawer unauthorized
        assertEquals(BigDecimal("8900.25"), home.totalReceivables)
        assertNull(home.totalPayables) // Invariant: Null preserved
    }

    // ------------------------------------------------------------------------
    // 4. On-Demand Customer Statement (Zero N+1 Full Directory Queries)
    // ------------------------------------------------------------------------
    @Test
    fun statementNeedsBothReadGrantsBeforeTransport() = runBlocking {
        for (grants in listOf(emptySet(), setOf("customers.view"), setOf("sales.statement.view"),
            setOf("customers.view", "customers.statement.view", "sales.document.share", "sales.document.pdf"))) {
            val transport = QueueMockTransport()
            val (repo, _) = createRepository(transport, editPermissions = grants)
            try {
                val customer = com.example.model.Customer(customerId.value, "الأمل", "Amal")
                assertTrue(repo.getCustomerStatement(customer.id).exceptionOrNull() is SecurityException)
                assertTrue(transport.requests.isEmpty())
            } finally {
                repo.close()
            }
        }
    }

    @Test
    fun testOnDemandCustomerStatement_RealGetWithoutNPlusOneFullCatalog() = runBlocking {
        val transport = QueueMockTransport()
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "customer_id": "${customerId.value}",
                    "customer_name": "Al-Arabi Trading",
                    "from_date": "2026-11-01",
                    "to_date": "2026-11-18",
                    "currencies": {
                        "ILS": {
                            "currency": "ILS",
                            "opening_balance": "1000.00",
                            "closing_balance": "1250.00",
                            "total_debits": "500.00",
                            "total_credits": "250.00",
                            "entries": [
                                {
                                    "date": "2026-11-05",
                                    "type": "invoice",
                                    "number": "INV-202611-0005",
                                    "reference": null,
                                    "description": "Sales invoice on credit",
                                    "debit": "500.00",
                                    "credit": "0.00",
                                    "balance": "1500.00"
                                },
                                {
                                    "date": "2026-11-10",
                                    "type": "payment",
                                    "number": "RCP-202611-0002",
                                    "reference": "cash-01",
                                    "description": "Customer cash payment",
                                    "debit": "0.00",
                                    "credit": "250.00",
                                    "balance": "1250.00"
                                }
                            ],
                            "aging": {
                                "current": "250.00",
                                "days_1_30": "1000.00",
                                "days_31_60": "0.00",
                                "days_61_90": "0.00",
                                "days_90_plus": "0.00",
                                "total": "1250.00"
                            }
                        }
                    }
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport, editPermissions = setOf("customers.view", "sales.statement.view"))

        // Call on-demand
        val result = repo.getCustomerStatement(customerId.value, fromDate = "2026-11-01", toDate = "2026-11-18")

        assertTrue(result.exceptionOrNull()?.toString() ?: "Expected success", result.isSuccess)
        val statement = result.getOrThrow()
        assertEquals(customerId, statement.customerId)
        assertEquals("Al-Arabi Trading", statement.customerName)

        // Verify exact single request was made
        assertEquals(1, transport.requests.size)
        val req = transport.requests.first()
        assertEquals(HttpMethod.GET, req.method)
        assertEquals("/api/mobile/v1/companies/${companyId.value}/customers/${customerId.value}/statement", req.path)
        assertEquals("2026-11-01", req.queryParams["from_date"])
        assertEquals("2026-11-18", req.queryParams["to_date"])

        // A statement GET must never populate or replace the shift's confirmed collections.
        assertTrue(repo.customerTransactionsFlow.value.isEmpty())
        val txs = statement.currencies.getValue("ILS").entries.map {
            com.example.data.mobile.merchantread.MerchantReadAdapter.toDomainCustomerTransaction(it, customerId.value, currency = "ILS")
        }
        assertEquals(2, txs.size)
        assertEquals("فاتورة مبيعات", txs[0].typeAr)
        assertEquals(BigDecimal("500.00"), txs[0].debitExact)
        assertEquals(BigDecimal("1500.00"), txs[0].runningBalanceExact)
        assertEquals("سداد دفعة نقداً", txs[1].typeAr)
        assertEquals(BigDecimal("250.00"), txs[1].creditExact)
        assertEquals(BigDecimal("1250.00"), txs[1].runningBalanceExact)
    }

    // ------------------------------------------------------------------------
    // 5. On-Demand Product Stock Movement History (Zero N+1 Full Catalog)
    // ------------------------------------------------------------------------
    @Test
    fun testOnDemandProductStockHistory_RealGetWithoutNPlusOneFullCatalog() = runBlocking {
        val transport = QueueMockTransport()
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "product_id": "${productId.value}",
                    "movements": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S6789H",
                            "movement_type": "manual_adjustment",
                            "delta": "-3.0000",
                            "date": "2026-11-18",
                            "reason": "Expired batch",
                            "resulting_stock": "47.0000"
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)

        // Call on-demand
        val result = repo.getProductStockHistory(productId.value, limit = 50)

        assertTrue(result.exceptionOrNull()?.toString() ?: "Expected success", result.isSuccess)
        val history = result.getOrThrow()
        assertEquals(productId, history.productId)
        assertEquals(1, history.movements.size)

        // Verify single request made
        assertEquals(1, transport.requests.size)
        val req = transport.requests.first()
        assertEquals(HttpMethod.GET, req.method)
        assertEquals("/api/mobile/v1/companies/${companyId.value}/products/${productId.value}/movements", req.path)
        assertEquals("50", req.queryParams["limit"])

        // Verify stockMovementsFlow was updated
        val movements = repo.stockMovementsFlow.value
        assertEquals(1, movements.size)
        assertEquals("تسوية مخزنية", movements[0].reasonAr)
        assertEquals(BigDecimal("-3.0000"), movements[0].deltaExact)
        assertEquals(BigDecimal("47.0000"), movements[0].resultingStockExact)
    }

    // ------------------------------------------------------------------------
    // 6. Scoped Generation Token Verification Pre- and Post-GET
    // ------------------------------------------------------------------------
    @Test
    fun testTokenProvider_RejectsGenerationChangePreAndPostGet() = runBlocking {
        var currentGen = 1L
        val transport = QueueMockTransport()
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "today": "2026-11-18",
                    "sales_today_count": 5,
                    "sales_today_total": "100.00",
                    "cash_in_drawer": "100.00",
                    "low_stock_count": 0,
                    "total_receivables": "0.00",
                    "total_payables": "0.00",
                    "recent_invoices": [],
                    "business_info": {
                        "name_ar": "Company",
                        "name_en": "Company",
                        "city_ar": "", "city_en": "", "phone": "", "tax_number": "",
                        "default_currency": "ILS",
                        "default_currency_minor_units": 2
                    }
                }
                """.trimIndent()
            )
        )

        // Token provider strictly checks that requested generation matches active generation
        val dynamicTokenProvider = MerchantReadTokenProvider { reqComp, reqGen ->
            if (reqComp == companyId && (reqGen == null || reqGen == currentGen)) "test-only-token-for-generation-$currentGen" else null
        }

        val client = MerchantReadClient(
            transport = object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    // Simulate generation rotation (e.g. concurrent logout or session switch) while GET in-flight
                    currentGen = 2L
                    return TransportResponse(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """
                        {
                            "company_id": "${companyId.value}",
                            "today": "2026-11-18",
                            "sales_today_count": 5,
                            "sales_today_total": "100.00",
                            "cash_in_drawer": "100.00",
                            "low_stock_count": 0,
                            "total_receivables": "0.00",
                            "total_payables": "0.00",
                            "recent_invoices": [],
                            "business_info": {
                                "name_ar": "Company",
                                "name_en": "Company",
                                "city_ar": "", "city_en": "", "phone": "", "tax_number": "",
                        "default_currency": "ILS",
                                "default_currency_minor_units": 2
                            }
                        }
                        """.trimIndent()
                    )
                }
            },
            baseOrigin = "https://api.example.com",
            tokenProvider = dynamicTokenProvider
        )

        // Read initiated under generation 1L
        val res = client.getHome(companyId, retainedGeneration = 1L)

        // Must fail with AuthDenial because generation changed during GET execution (NO fallback to old token!)
        assertTrue(res is MerchantReadResult.AuthDenial)
        assertEquals(401, (res as MerchantReadResult.AuthDenial).statusCode)
        assertEquals("UNAUTHENTICATED", res.error.code)
        assertTrue(res.error.message.contains("generation changed"))
    }

    // ------------------------------------------------------------------------
    // 8. Keyset Cursor Pagination: Meaningful Two-Page Load & Real ULID Deduplication
    // ------------------------------------------------------------------------
    @Test
    fun testPagination_MeaningfulTwoPageLoad_AppendsAndDedupesRealULID() = runBlocking {
        val transport = QueueMockTransport()
        val cursorPage1 = "eyJ2IjoxLCJjIjoiMDFKQ1Y4WDkiLCJmaCI6ImFiYzEyMyIsInAiOiIwMUpDLi4ifQ.page1"

        // Page 1 Response: 2 invoices, has_more = true, next_cursor = cursorPage1
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 2,
                    "has_more": true,
                    "next_cursor": "$cursorPage1",
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67891",
                            "invoice_number": "INV-101",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Customer 1",
                            "date": "2026-11-18",
                            "subtotal": "100.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.00",
                            "paid": "100.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-18T10:00:00Z"
                        },
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67892",
                            "invoice_number": "INV-102",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Customer 2",
                            "date": "2026-11-18",
                            "subtotal": "50.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "50.00",
                            "paid": "50.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-18T09:00:00Z"
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        // Page 2 Response: 2 invoices (one duplicate of INV-102 to verify ULID deduplication, one new INV-103), has_more = false
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 2,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67892",
                            "invoice_number": "INV-102",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Customer 2",
                            "date": "2026-11-18",
                            "subtotal": "50.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "50.00",
                            "paid": "50.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-18T09:00:00Z"
                        },
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67893",
                            "invoice_number": "INV-103",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Customer 3",
                            "date": "2026-11-18",
                            "subtotal": "75.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "75.00",
                            "paid": "75.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-18T08:00:00Z"
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)

        // 1. First Page Refresh
        val firstPageResult = repo.refreshInvoices(SalesInvoicesQuery(limit = 2))
        assertTrue(firstPageResult.isSuccess)
        assertEquals(2, repo.invoicesFlow.value.size)
        assertTrue(repo.invoicesHasMoreFlow.value)
        assertEquals(cursorPage1, repo.invoicesNextCursorFlow.value)

        // 2. Load More Action
        val loadMoreResult = repo.loadMoreInvoices()
        assertTrue(loadMoreResult.isSuccess)

        // Verifies deduped append: 3 unique invoices total (INV-101, INV-102, INV-103)
        assertEquals(3, repo.invoicesFlow.value.size)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S67891", repo.invoicesFlow.value[0].id)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S67892", repo.invoicesFlow.value[1].id)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S67893", repo.invoicesFlow.value[2].id)

        // Exhaustion reached
        assertFalse(repo.invoicesHasMoreFlow.value)
        assertNull(repo.invoicesNextCursorFlow.value)

        // Verify that the second request sent cursorPage1
        val secondReq = transport.requests.last()
        assertEquals(HttpMethod.GET, secondReq.method)
        assertEquals(cursorPage1, secondReq.queryParams["cursor"])
    }

    // ------------------------------------------------------------------------
    // 9. Keyset Cursor Pagination: Exhaustion Avoids Unnecessary Network Calls
    // ------------------------------------------------------------------------
    @Test
    fun testPagination_ExhaustedPagingDoesNotQueryServer() = runBlocking {
        val transport = QueueMockTransport()
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 0,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": []
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)
        repo.refreshInvoices()
        assertEquals(1, transport.requests.size)
        assertFalse(repo.invoicesHasMoreFlow.value)
        assertNull(repo.invoicesNextCursorFlow.value)

        // Calling loadMore on exhausted pagination must be a no-op
        val res = repo.loadMoreInvoices()
        assertTrue(res.isSuccess)
        assertEquals(1, transport.requests.size) // No extra request dispatched
    }

    // ------------------------------------------------------------------------
    // 10. Keyset Cursor Pagination: Error Retains Previous Invoices (No Data Wipe)
    // ------------------------------------------------------------------------
    @Test
    fun testPagination_ErrorRetainsPreviousInvoices() = runBlocking {
        val transport = QueueMockTransport()
        val cursorPage1 = "cursor_1"

        // Page 1 succeeds
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 1,
                    "has_more": true,
                    "next_cursor": "$cursorPage1",
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67891",
                            "invoice_number": "INV-101",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "date": "2026-11-18",
                            "subtotal": "100.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.00",
                            "paid": "100.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": null
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        // Page 2 fails with 500 error
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 500,
                headers = mapOf("Content-Type" to "application/json"),
                body = """{"error":{"code":"INTERNAL_SERVER_ERROR","message":"Database timeout"}}"""
            )
        )

        val (repo, _) = createRepository(transport)
        repo.refreshInvoices(SalesInvoicesQuery(limit = 1))
        assertEquals(1, repo.invoicesFlow.value.size)

        // Load more fails
        val failResult = repo.loadMoreInvoices()
        assertFalse(failResult.isSuccess)

        // Previous invoices must be strictly retained (never wiped!)
        assertEquals(1, repo.invoicesFlow.value.size)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S67891", repo.invoicesFlow.value[0].id)
    }

    // ------------------------------------------------------------------------
    // 11. Keyset Cursor Pagination: Filter Changed Resets Pagination Per Filter
    // ------------------------------------------------------------------------
    @Test
    fun testPagination_FilterChangedResetsPaginationPerFilter() = runBlocking {
        val transport = QueueMockTransport()
        val cursorA = "cursor_filter_a"
        val cursorB = "cursor_filter_b"

        // Response for Filter A (All)
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 1,
                    "has_more": true,
                    "next_cursor": "$cursorA",
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67891",
                            "invoice_number": "INV-101",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "date": "2026-11-18",
                            "subtotal": "100.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.00",
                            "paid": "100.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": null
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        // Response for Filter B (status = PAID_CASH)
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 1,
                    "has_more": true,
                    "next_cursor": "$cursorB",
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S67892",
                            "invoice_number": "INV-201",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "date": "2026-11-18",
                            "subtotal": "200.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "200.00",
                            "paid": "200.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": null
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        val (repo, _) = createRepository(transport)

        // Query with Filter A
        repo.refreshInvoices(SalesInvoicesQuery(limit = 1))
        assertEquals(cursorA, repo.invoicesNextCursorFlow.value)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S67891", repo.invoicesFlow.value.first().id)

        // Query with Filter B (different status)
        repo.refreshInvoices(SalesInvoicesQuery(limit = 1, status = "PAID_CASH"))
        // Previous server list is replaced with Filter B results and cursor resets to cursorB
        assertEquals(cursorB, repo.invoicesNextCursorFlow.value)
        assertEquals("01JCV8X9M2NQW3TYZ4R5S67892", repo.invoicesFlow.value.first().id)
        assertNull(transport.requests.last().queryParams["cursor"]) // Fresh refresh starts with cursor = null
    }

    // ------------------------------------------------------------------------
    // 12. Keyset Cursor Pagination: Deduplicate Pending Outbox with Real History
    // ------------------------------------------------------------------------
    @Test
    fun testPagination_HistoryPreservesUnknownAckUntilDigestStatusConfirmation() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport)

        // Stage a local pending invoice with UNKNOWN_ACK in repository
        val localPending = InvoiceRecord(
            id = "local-pending-merge", invoiceNumber = 0, timestamp = "2026-11-18 15:00:00",
            items = emptyList(), subtotalExact = BigDecimal("120"), discountExact = BigDecimal.ZERO,
            netTotalExact = BigDecimal("120"), cashReceivedExact = BigDecimal("120"),
            changeReturnedExact = BigDecimal.ZERO, customerNote = "",
            cashierNameAr = "", cashierNameEn = "", isPaidInFull = true,
            clientEventId = "550e8400-e29b-41d4-a716-446655440012", outboxStatus = "UNKNOWN_ACK"
        )
        val field = ProductionTraderRepository::class.java.getDeclaredField("_invoicesFlow").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<InvoiceRecord>>
        flow.value = listOf(localPending)

        assertEquals(1, repo.invoicesFlow.value.size)
        val localEventId = localPending.clientEventId

        // Server returns matching invoice with official ULID
        transport.responseQueue.add(
            TransportResponse(
                statusCode = 200,
                headers = mapOf("Content-Type" to "application/json"),
                body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 1,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": [
                        {
                            "id": "01JCV8X9M2NQW3TYZ4R5S6789A",
                            "invoice_number": "INV-SERVER-999",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Tariq Hardware",
                            "date": "2026-11-18",
                            "subtotal": "120.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "120.00",
                            "paid": "120.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-18T15:00:00Z"
                        }
                    ]
                }
                """.trimIndent()
            )
        )

        // Refresh invoices
        repo.refreshInvoices()

        // Local record and server record merge; no duplicate invoices
        val mergedList = repo.invoicesFlow.value
        assertEquals(2, mergedList.size)
        assertEquals("UNKNOWN_ACK", mergedList.first { it.clientEventId == localEventId }.outboxStatus)
        val mergedInvoice = mergedList.first { it.serverInvoiceUlid == "01JCV8X9M2NQW3TYZ4R5S6789A" }
        assertEquals("01JCV8X9M2NQW3TYZ4R5S6789A", mergedInvoice.id)
        assertEquals("INV-SERVER-999", mergedInvoice.serverInvoiceNumber)
        assertEquals("CONFIRMED", mergedInvoice.outboxStatus)
    }

    @Test
    fun failedProductReadCanRetryWithoutFetchingOtherScreens() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport)
        transport.responseQueue += TransportResponse(500, emptyMap(), "{}")
        assertTrue(repo.refreshProducts().isFailure)
        transport.responseQueue += TransportResponse(200, emptyMap(), """
            {"company_id":"${companyId.value}","catalog_snapshot_version":"1","generated_at":"2026-11-20T00:00:00Z",
             "products":[],"has_more":false,"next_cursor":null}
        """.trimIndent())
        assertTrue(repo.refreshProducts().isSuccess)
        assertTrue(repo.productsFlow.value.isEmpty())
        assertEquals(List(2) { "/api/mobile/v1/companies/${companyId.value}/products" }, transport.requests.map { it.path })
    }

    @Test
    fun refreshInvoices_acceptsBackendExactAndReturnedFields_andRejectsDriftWithoutWipingState() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport)

        // Response 1: Real e087b2d6 payload shape + exact 6dp fractional invoice + legacy invoice without new fields
        transport.responseQueue += TransportResponse(
            statusCode = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 3,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": [
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP1",
                            "invoice_number": "INV-2026-0001",
                            "status": "posted",
                            "customer_id": "01JCV8X9M2NQW3TYZ4R5S6789C",
                            "customer_name": "Paired Real Customer",
                            "date": "2026-12-02",
                            "subtotal": "20.00",
                            "discount": "0.00",
                            "tax": "3.20",
                            "total": "23.20",
                            "paid": "23.20",
                            "returned": "0.00",
                            "total_exact": "23.200000",
                            "paid_exact": "23.200000",
                            "returned_exact": "0",
                            "remaining_exact": "0",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-12-02T12:00:00Z"
                        },
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP2",
                            "invoice_number": "INV-2026-0002",
                            "status": "posted",
                            "customer_id": "01JCV8X9M2NQW3TYZ4R5S6789C",
                            "customer_name": "Exact Six-Dp Customer",
                            "date": "2026-12-02",
                            "subtotal": "23.20",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "23.20",
                            "paid": "10.00",
                            "returned": "0.00",
                            "total_exact": "23.204000",
                            "paid_exact": "10.002000",
                            "returned_exact": "0",
                            "remaining_exact": "13.202000",
                            "remaining": "13.20",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PARTIAL",
                            "created_at": "2026-12-02T12:05:00Z"
                        },
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP3",
                            "invoice_number": "INV-LEGACY-0003",
                            "status": "posted",
                            "customer_id": "01JCV8X9M2NQW3TYZ4R5S6789C",
                            "customer_name": "Legacy Customer",
                            "date": "2026-11-19",
                            "subtotal": "50.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "50.00",
                            "paid": "50.00",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": "2026-11-19T10:00:00Z"
                        }
                    ]
                }
            """.trimIndent()
        )

        val refreshOk = repo.refreshInvoices(SalesInvoicesQuery(limit = 50))
        assertTrue("Expected refreshInvoices success, got $refreshOk", refreshOk.isSuccess)
        assertEquals(3, repo.serverInvoicesFlow.value.size)
        assertEquals(3, repo.invoicesFlow.value.size)

        val sixDpDomain = repo.invoicesFlow.value[1]
        assertEquals(BigDecimal("23.204000"), sixDpDomain.netTotalExact)
        assertEquals(BigDecimal("10.002000"), sixDpDomain.cashReceivedExact)
        assertEquals(BigDecimal("13.202000"), sixDpDomain.remainingDebitExact)

        val sixDpLive = com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveInvoiceRecord(repo.serverInvoicesFlow.value[1])
        assertEquals(BigDecimal("0"), sixDpLive.returnedExact)
        val legacyLive = com.example.data.mobile.merchantread.MerchantReadAdapter.toLiveInvoiceRecord(repo.serverInvoicesFlow.value[2])
        assertNull(legacyLive.returnedExact)
        assertEquals(BigDecimal("50.00"), legacyLive.totalExact)

        // Response 2: Unknown drift field must still fail closed and keep previously loaded invoices intact
        transport.responseQueue += TransportResponse(
            statusCode = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 1,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": [
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP4",
                            "invoice_number": "INV-DRIFT-0004",
                            "status": "posted",
                            "customer_id": "01JCV8X9M2NQW3TYZ4R5S6789C",
                            "customer_name": "Drifted",
                            "date": "2026-12-02",
                            "subtotal": "10.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "10.00",
                            "paid": "10.00",
                            "remaining": "0.00",
                            "unexpected_drift": "disallowed",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID_CASH",
                            "created_at": null
                        }
                    ]
                }
            """.trimIndent()
        )

        val refreshFail = repo.refreshInvoices(SalesInvoicesQuery(limit = 50))
        assertTrue(refreshFail.isFailure)
        assertTrue(refreshFail.exceptionOrNull()?.message?.contains("Schema validation error") == true)
        assertEquals(3, repo.invoicesFlow.value.size)
    }

    @Test
    fun testRefreshInvoices_PreservesServerPaidReturnedPaymentStatusAndLegacyFallback() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport)

        transport.responseQueue += TransportResponse(
            statusCode = 200,
            headers = mapOf("Content-Type" to "application/json"),
            body = """
                {
                    "company_id": "${companyId.value}",
                    "count": 4,
                    "has_more": false,
                    "next_cursor": null,
                    "invoices": [
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP5",
                            "invoice_number": "INV-2026-0005",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Partial Return Customer",
                            "date": "2026-12-02",
                            "subtotal": "100.01",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.01",
                            "paid": "40.00",
                            "returned": "10.00",
                            "total_exact": "100.006000",
                            "paid_exact": "40.004000",
                            "returned_exact": "10.002000",
                            "remaining_exact": "50.000000",
                            "remaining": "50.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PARTIAL",
                            "created_at": "2026-12-02T12:10:00Z"
                        },
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP6",
                            "invoice_number": "INV-2026-0006",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Fully Returned Unpaid",
                            "date": "2026-12-02",
                            "subtotal": "100.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.00",
                            "paid": "0.00",
                            "returned": "100.00",
                            "total_exact": "100.000000",
                            "paid_exact": "0",
                            "returned_exact": "100.000000",
                            "remaining_exact": "0",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID",
                            "created_at": "2026-12-02T12:15:00Z"
                        },
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP7",
                            "invoice_number": "INV-2026-0007",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Paid Non Cash",
                            "date": "2026-12-02",
                            "subtotal": "80.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "80.00",
                            "paid": "80.00",
                            "returned": "0.00",
                            "total_exact": "80.000000",
                            "paid_exact": "80.000000",
                            "returned_exact": "0",
                            "remaining_exact": "0",
                            "remaining": "0.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PAID",
                            "created_at": "2026-12-02T12:20:00Z"
                        },
                        {
                            "id": "01M8W8H38K63S888KG0KZAYRP8",
                            "invoice_number": "INV-2026-0008",
                            "status": "posted",
                            "customer_id": "${customerId.value}",
                            "customer_name": "Legacy Intermediate",
                            "date": "2026-11-19",
                            "subtotal": "100.00",
                            "discount": "0.00",
                            "tax": "0.00",
                            "total": "100.00",
                            "paid": "20.00",
                            "total_exact": "100.000000",
                            "paid_exact": "20.000000",
                            "remaining_exact": "50.000000",
                            "remaining": "50.00",
                            "currency": "ILS",
                            "currency_minor_units": 2,
                            "payment_status": "PARTIAL",
                            "created_at": null
                        }
                    ]
                }
            """.trimIndent()
        )

        val refreshRes = repo.refreshInvoices(SalesInvoicesQuery(limit = 50))
        assertTrue("Expected refreshInvoices success, got $refreshRes", refreshRes.isSuccess)
        val invoices = repo.invoicesFlow.value
        assertEquals(4, invoices.size)

        val partialRet = invoices[0]
        assertEquals(BigDecimal("40.004000"), partialRet.settledPaidExact)
        assertEquals(BigDecimal("10.002000"), partialRet.serverReturnedExact)
        assertEquals(BigDecimal("50.000000"), partialRet.remainingDebitExact)
        assertEquals(com.example.model.InvoicePaymentStatus.PARTIAL, partialRet.paymentStatus)

        val fullReturnUnpaid = invoices[1]
        assertEquals(BigDecimal("0"), fullReturnUnpaid.settledPaidExact)
        assertEquals(BigDecimal("100.000000"), fullReturnUnpaid.serverReturnedExact)
        assertEquals(com.example.model.InvoicePaymentStatus.SETTLED, fullReturnUnpaid.paymentStatus)

        val paidNonCash = invoices[2]
        assertEquals(BigDecimal("80.000000"), paidNonCash.settledPaidExact)
        assertEquals(com.example.model.InvoicePaymentStatus.PAID, paidNonCash.paymentStatus)

        val intermediate = invoices[3]
        assertEquals(BigDecimal("20.000000"), intermediate.settledPaidExact)
        assertNull(intermediate.serverReturnedExact)
        assertEquals(com.example.model.InvoicePaymentStatus.PARTIAL, intermediate.paymentStatus)
    }

    private class ExpenseWire : ReadClientTransport {
        @Volatile var response = TransportResponse(403, body = "{}")
        var postResponse: TransportResponse? = null
        @Volatile private var pauseNext: (() -> Unit)? = null

        override fun execute(request: TransportRequest): TransportResponse {
            val captured = if (request.method == HttpMethod.POST) postResponse ?: response else response
            val pause = pauseNext
            pauseNext = null
            pause?.invoke()
            return captured
        }

        suspend fun <T> delayed(request: suspend () -> T, during: suspend () -> Unit): T = coroutineScope {
            val started = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            pauseNext = {
                started.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS))
            }
            val pending = async { request() }
            try {
                withTimeout(5_000) { started.await() }
                during()
            } finally {
                release.countDown()
            }
            pending.await()
        }
    }

    private fun expenseHistory(ids: List<String>, reversed: String? = null): TransportResponse {
        val rows = ids.joinToString(",") { id ->
            val status = if (id == reversed) "reversed" else "posted"
            """{"id":"$id","title":"Taxi","date":"2026-12-01","amount":"4.250000","paid_from":"cash",
                "currency":"ILS","category_name":"نقل","status":"$status"}"""
        }
        return TransportResponse(200, body = """{"company_id":"${companyId.value}","shop_today":"2026-12-02","expenses":[$rows]}""")
    }

    private fun expenseCategories(id: String) = TransportResponse(200, body = """
        {"company_id":"${companyId.value}","categories":[{"id":"$id","name_ar":"نقل","name_en":null,"code":null}]}
    """.trimIndent())

    private fun expenseReceipt(id: String, day: String? = null, postedAt: String? = null): TransportResponse {
        val date = day?.let { "\"expense_date\":\"$it\"," }.orEmpty()
        val timestamp = postedAt?.let { "\"$it\"" } ?: "null"
        return TransportResponse(201, body = """
            {"id":"$id","amount":"4.250000","category_name":"نقل","category_name_en":null,
                ${date}"posted_at":$timestamp}
        """.trimIndent())
    }

    private suspend fun ProductionTraderRepository.submitTaxi(operation: String) = recordExpense(
        "Taxi", ExpenseCategory.TRANSPORT, BigDecimal("4.25"), getCurrentSession(), actorId.value, operation
    ).getOrThrow()

    private fun expenseError(status: Int, code: String) =
        TransportResponse(status, body = """{"error":{"code":"$code","message":"Rejected"}}""")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun reopenedExpenseChecksTheSavedKeyBeforeOfferingAnIdenticalRetry(): Unit = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val wire = QueueMockTransport()
        val commands = InMemoryMerchantCommandStore()
        val (previous, _) = createRepository(wire, commands = commands)
        val draft = previous.getDraftOperationId("expense")
        try {
            wire.defaultResponse = TransportResponse(504, body = "{}")
            assertTrue(runCatching { previous.submitTaxi(draft) }.isFailure)
        } finally {
            previous.close()
        }
        val (repo, _) = createRepository(wire, commands = commands)
        try {
            val vm = TraderViewModel(repo)
            suspend fun checkSaved() = withTimeout(5_000) {
                vm.openAddExpenseDialog(true)
                vm.uiState.first { !it.isActionBusy }
            }
            assertEquals(draft, vm.uiState.value.draftExpenseOperationId)
            assertTrue(vm.uiState.value.expenseRecovery != null)
            wire.responseQueue += expenseError(404, "NOT_FOUND")
            wire.responseQueue += expenseCategories(productId.value)
            val inactive = checkSaved()
            assertTrue(inactive.isAddExpenseDialogOpen)
            assertEquals(com.example.viewmodel.ExpenseRecovery.MissingCategory, inactive.expenseRecovery)
            assertEquals(1, wire.requests.count { it.method == HttpMethod.POST })
            wire.responseQueue += expenseError(404, "NOT_FOUND")
            wire.responseQueue += expenseCategories(actorId.value)
            val ready = checkSaved()
            val retry = ready.expenseRecovery as com.example.viewmodel.ExpenseRecovery.Retry
            assertEquals("Taxi", retry.description)
            assertEquals(actorId.value, retry.category.id)
            assertEquals(0, retry.amount.compareTo(BigDecimal("4.25")))
            assertEquals(1, wire.requests.count { it.method == HttpMethod.POST })
            wire.responseQueue += expenseError(403, "FORBIDDEN")
            assertTrue(repo.refreshExpenses().isFailure)
            withTimeout(5_000) { vm.uiState.first { it.expenseDenialRevision > 0 } }
            assertFalse(vm.uiState.value.expenseRecovery is com.example.viewmodel.ExpenseRecovery.Retry)
            assertEquals(draft, repo.getDraftOperationId("expense"))
            wire.responseQueue += taxiStatus(draft)
            wire.responseQueue += expenseHistory(listOf(productId.value))
            val checked = checkSaved()
            assertNull(checked.expenseRecovery)
            assertFalse(checked.isAddExpenseDialogOpen)
            assertTrue(checked.draftExpenseOperationId != draft)
            assertEquals(1, wire.requests.count { it.method == HttpMethod.POST })
            assertEquals(2, wire.requests.count { it.path.endsWith("/expenses/categories") })
        } finally {
            repo.close()
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun expenseCorrectionUsesANewDurableKeyOnlyAfterConfirmedRejection(): Unit = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val wire = QueueMockTransport()
        val store = InMemoryMerchantCommandStore()
        val (repo, _) = createRepository(wire, commands = store)
        val vm = TraderViewModel(repo)
        try {
            suspend fun submit(amount: String): Boolean = withTimeout(5_000) {
                val done = CompletableDeferred<Boolean>()
                vm.addExpense("Taxi", ExpenseCategory.TRANSPORT, BigDecimal(amount), actorId.value) {
                    done.complete(it)
                }
                val success = done.await()
                vm.uiState.first { !it.isActionBusy }
                success
            }

            wire.responseQueue += expenseCategories(actorId.value)
            vm.openAddExpenseDialog(true)
            withTimeout(5_000) { vm.uiState.first { it.expenseCategoryStatus == ReadStatus.READY } }
            val initial = vm.uiState.value.draftExpenseOperationId
            wire.responseQueue += expenseError(422, "VALIDATION_FAILED")
            assertFalse(submit("9.00"))
            val rejected = vm.uiState.value
            assertTrue(rejected.isAddExpenseDialogOpen && rejected.isExpenseActionError)
            assertEquals(actorId.value, rejected.serverExpenseCategories.single().id)
            assertEquals(CommandStatus.FAILED,
                store.findCommand(companyId.value, actorId.value, deviceId.value, "exp-$initial")?.status)
            val correction = rejected.draftExpenseOperationId
            assertFalse(initial == correction)
            assertEquals(repo.getDraftOperationId("expense"), correction)

            wire.responseQueue += expenseReceipt(productId.value)
            assertTrue(submit("4.25"))
            assertFalse(vm.uiState.value.isAddExpenseDialogOpen)
            val posts = wire.requests.filter { it.method == HttpMethod.POST }
            assertEquals(listOf("exp-$initial", "exp-$correction"), posts.map { it.headers["Idempotency-Key"] })
            assertEquals("4.250000", StrictJsonParser.parseObject(posts.last().body!!).properties.getValue("amount").asString())
        } finally {
            vm.viewModelScope.cancel()
            repo.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun expenseDenialAndUncertainRetryRetainTheDurableIntent() = runBlocking {
        for (failure in listOf(expenseError(403, "FORBIDDEN"), TransportResponse(504, body = "{}"),
            TransportResponse(422, body = "{}"))) {
            val wire = QueueMockTransport()
            val (repo, _) = createRepository(wire)
            try {
                val draft = repo.getDraftOperationId("expense")
                wire.defaultResponse = expenseError(404, "NOT_FOUND")
                wire.responseQueue += failure
                assertTrue(runCatching { repo.submitTaxi(draft) }.isFailure)
                assertEquals(draft, repo.getDraftOperationId("expense"))
                // A later validation failure cannot disprove the unacknowledged first attempt.
                wire.responseQueue += wire.defaultResponse
                wire.responseQueue += expenseError(422, "VALIDATION_FAILED")
                assertTrue(runCatching { repo.submitTaxi(draft) }.isFailure)
                assertEquals(draft, repo.getDraftOperationId("expense"))
                assertEquals(listOf("exp-$draft", "exp-$draft"),
                    wire.requests.filter { it.method == HttpMethod.POST }.map { it.headers["Idempotency-Key"] })
            } finally {
                repo.close()
            }
        }
    }

    // The server adds the stored command identity and repeats the same snapshot under both names.
    private fun taxiStatus(
        operation: String,
        snapshot: String = expenseReceipt(productId.value).body,
        result: String = snapshot
    ) = TransportResponse(200, body = """
        {"idempotency_key":"exp-$operation","command_type":"expense","status":"completed",
         "entity_type":"expense","entity_public_id":"${productId.value}","outcome":"replay",
         "result":$result,"response_snapshot":$snapshot}
    """.trimIndent())

    @Test
    fun conflictingExpenseStatusCannotCompleteOrReplaceTheOriginalOperation() = runBlocking {
        val commands = InMemoryMerchantCommandStore()
        val wire = QueueMockTransport()
        val (repo, _) = createRepository(wire, commands = commands)
        try {
            val draft = repo.getDraftOperationId("expense")
            val key = "exp-$draft"
            fun status() = commands.findCommand(companyId.value, actorId.value, deviceId.value, key)?.status
            wire.defaultResponse = TransportResponse(504, body = "{}")
            assertTrue(runCatching { repo.submitTaxi(draft) }.isFailure)
            val valid = taxiStatus(draft)
            fun changed(from: String, to: String): TransportResponse {
                check(from in valid.body)
                return valid.copy(body = valid.body.replaceFirst(from, to))
            }
            val invalid = listOf(
                changed("completed", "failed"),
                changed(""""status":"completed",""", ""),
                changed(""""command_type":"expense"""", """"command_type":"supplier_payment""""),
                changed(""""command_type":"expense",""", ""),
                changed(key, "another-key"),
                changed(""""idempotency_key":"$key",""", ""),
                changed("{", """{"company_id":"${actorId.value}","""),
                changed(""""entity_type":"expense"""", """"entity_type":"customer_payment""""),
                changed(""""entity_public_id":"${productId.value}"""", """"entity_public_id":"${customerId.value}""""),
                changed("{", """{"success":false,"""),
                changed("replay", "failed"),
                // Both snapshots are independently valid. Only the second describes the original receipt.
                taxiStatus(draft, result = expenseReceipt(customerId.value).body),
                taxiStatus(draft, result = "null"),
                valid.copy(headers = mapOf("iDeMpOtEnCy-KeY" to "other")),
                valid.copy(headers = mapOf("Idempotency-Key" to key, "X-Idempotency-Key" to "other")),
                valid.copy(headers = mapOf("X-Company-Id" to actorId.value)),
                expenseError(404, "NOT_FOUND").copy(headers = mapOf("Idempotency-Key" to key, "X-Idempotency-Key" to "other")),
                expenseError(403, "FORBIDDEN")
            )
            for ((index, reply) in invalid.withIndex()) {
                wire.responseQueue += reply
                val error = runCatching { repo.submitTaxi(draft) }.exceptionOrNull()
                assertNotNull("Rejected status $index", error)
                if (reply.statusCode == 403) {
                    assertEquals(403, (error as? com.example.data.mobile.readclient.http.HttpTransportException)?.httpStatusCode)
                }
                assertEquals(CommandStatus.UNKNOWN_ACK, status())
                assertEquals(draft, repo.getDraftOperationId("expense"))
                assertTrue(repo.getExpenses().isEmpty())
            }
            wire.responseQueue += valid.copy(headers = mapOf("Idempotency-Key" to key))
            assertEquals(productId.value, repo.submitTaxi(draft).id)
            assertEquals(CommandStatus.COMPLETED, status())
            assertEquals(key, wire.requests.single { it.method == HttpMethod.POST }.headers["Idempotency-Key"])
            val lookups = wire.requests.filter { it.path.endsWith("/receipts/status") }
            assertEquals(invalid.size + 2, lookups.size)
            assertTrue(lookups.all { it.method == HttpMethod.GET && it.queryParams["idempotency_key"] == key })
        } finally {
            repo.close()
        }
    }

    @Test
    fun invalidExpenseConfirmationsRemainPendingAcrossRestartAndOnlyReadStatus() = runBlocking {
        val valid = expenseReceipt(productId.value).body
        for (reply in listOf(
            TransportResponse(201, body = ""),
            TransportResponse(200, body = "{}"),
            TransportResponse(201, body = valid.replace(productId.value, "bad-id")),
            TransportResponse(201, body = """{"id":"${productId.value}"}"""),
            TransportResponse(201, body = valid.replace("4.250000", "4.250001")),
            TransportResponse(201, mapOf("idempotency-key" to "other"), valid),
            TransportResponse(201, mapOf("Company-Id" to actorId.value), valid),
            TransportResponse(200, mapOf("X-Idempotency-Key" to "other"), valid),
            TransportResponse(201, body = valid.replaceFirst("{", """{"idempotency_key":"other",""")),
            TransportResponse(201, body = valid.replaceFirst("{", """{"expense_id":"${customerId.value}",""")),
            TransportResponse(201, body = valid.replaceFirst("{", """{"entity_public_id":"${customerId.value}",""")),
            TransportResponse(201, body = valid.replaceFirst("{", """{"command_type":"customer_payment",""")),
            TransportResponse(201, body = valid.replaceFirst("{", """{"currency":"USD",""")),
            TransportResponse(201, body = valid.replaceFirst("{", """{"category_id":"${customerId.value}","""))
        )) {
            val commands = InMemoryMerchantCommandStore()
            val wire = QueueMockTransport()
            wire.defaultResponse = TransportResponse(503, body = "{}")
            val (repo, _) = createRepository(wire, commands = commands)
            val draft = repo.getDraftOperationId("expense")
            fun status() = commands.findCommand(companyId.value, actorId.value, deviceId.value, "exp-$draft")?.status
            try {
                wire.responseQueue += reply
                assertTrue(runCatching { repo.submitTaxi(draft) }.isFailure)
                assertEquals(CommandStatus.UNKNOWN_ACK, status())
                assertTrue(repo.getExpenses().isEmpty())
            } finally {
                repo.close()
            }
            val (restarted, _) = createRepository(wire, commands = commands)
            try {
                assertEquals(draft, restarted.getDraftOperationId("expense"))
                wire.responseQueue += taxiStatus(draft, """{"amount":"4.25"}""")
                assertTrue(runCatching { restarted.submitTaxi(draft) }.isFailure)
                assertEquals(CommandStatus.UNKNOWN_ACK, status())
                assertEquals(draft, restarted.getDraftOperationId("expense"))
                wire.responseQueue += taxiStatus(draft)
                assertEquals(productId.value, restarted.submitTaxi(draft).id)
                assertEquals(CommandStatus.COMPLETED, status())
                assertEquals(1, wire.requests.count { it.method == HttpMethod.POST })
                assertTrue(wire.requests.filter { it.path.endsWith("/receipts/status") }
                    .all { it.queryParams["idempotency_key"] == "exp-$draft" })
            } finally {
                restarted.close()
            }
        }
    }

    @Test
    fun incompleteCachedExpenseFromOlderBuildReopensUnderTheSameKey() = runBlocking {
        val commands = InMemoryMerchantCommandStore()
        val wire = QueueMockTransport()
        val (repo, _) = createRepository(wire, commands = commands)
        val draft = repo.getDraftOperationId("expense")
        try {
            wire.defaultResponse = TransportResponse(504, body = "{}")
            assertTrue(runCatching { repo.submitTaxi(draft) }.isFailure)
            assertTrue(commands.markCompleted(companyId.value, draft, "{}".encodeToByteArray()))
        } finally {
            repo.close()
        }
        val (restarted, _) = createRepository(wire, commands = commands)
        try {
            assertEquals(draft, restarted.getDraftOperationId("expense"))
            wire.responseQueue += taxiStatus(draft)
            assertEquals(productId.value, restarted.submitTaxi(draft).id)
            assertTrue(draft != restarted.getDraftOperationId("expense"))
            assertEquals(1, wire.requests.count { it.method == HttpMethod.POST })
        } finally {
            restarted.close()
        }
    }

    @Test
    fun delayedDenialClearsExpensesEvenWhenReplayOrANewerRefreshFails() = runBlocking {
        for (replay in listOf(true, false)) {
            val wire = ExpenseWire()
            val (repo, _) = createRepository(wire)
            try {
                wire.response = expenseHistory(listOf(actorId.value))
                repo.refreshExpenses().getOrThrow()
                wire.response = expenseCategories(actorId.value)
                repo.loadExpenseCategories().getOrThrow()
                wire.response = TransportResponse(403, body = "{}")
                val denied = wire.delayed({ repo.refreshExpenses() }) {
                    wire.response = TransportResponse(503, body = "{}")
                    if (replay) {
                        wire.postResponse = expenseReceipt(productId.value).copy(statusCode = 200)
                        assertEquals(productId.value, repo.submitTaxi(repo.getDraftOperationId("expense")).id)
                    } else {
                        assertTrue(repo.refreshExpenses().isFailure)
                    }
                }
                assertTrue(denied.isFailure)
                assertTrue(repo.getExpenses().isEmpty())
                assertTrue(repo.getServerExpenseCategories().isEmpty())
            } finally {
                repo.close()
            }
        }
    }

    @Test
    fun expenseUnknownAckRecoveryRefreshesTheLatestFiftyWithoutInsertingAnOldVoucher() = runBlocking {
        val wire = QueueMockTransport()
        val (repo, _) = createRepository(wire)
        try {
            val draft = repo.getDraftOperationId("expense")
            wire.defaultResponse = TransportResponse(504, body = "{}")
            assertTrue(runCatching { repo.submitTaxi(draft) }.isFailure)
            val ids = (1..50).map { it.toString().padStart(26, '0') }
            wire.responseQueue += expenseHistory(ids)
            repo.refreshExpenses().getOrThrow()
            wire.responseQueue += taxiStatus(draft)
            wire.responseQueue += expenseHistory(ids, reversed = ids.last())
            assertEquals(productId.value, repo.submitTaxi(draft).id)
            assertEquals(ids, repo.getExpenses().map { it.id })
            assertTrue(repo.getExpenses().last().reversed)
            assertEquals(1, wire.requests.count { it.method == HttpMethod.POST })
            assertEquals(2, wire.requests.count { it.path.endsWith("/receipts/status") })
        } finally {
            repo.close()
        }
    }

    @Test
    fun expenseWireReplayAndImmediateRecoveryKeepConfirmationOnHistoryFailureOrDenial() = runBlocking {
        for (status in listOf(200, 403, 503)) {
            val wire = QueueMockTransport()
            val (repo, _) = createRepository(wire)
            try {
                wire.responseQueue += expenseHistory(listOf(actorId.value))
                repo.refreshExpenses().getOrThrow()
                val draft = repo.getDraftOperationId("expense")
                if (status == 200) {
                    wire.responseQueue += expenseReceipt(productId.value).copy(statusCode = 200)
                    wire.responseQueue += expenseHistory(listOf(productId.value), reversed = productId.value)
                } else {
                    wire.responseQueue += TransportResponse(504, body = "{}")
                    wire.responseQueue += taxiStatus(draft)
                    wire.responseQueue += TransportResponse(status, body = "{}")
                }
                assertEquals(productId.value, repo.submitTaxi(draft).id)
                assertEquals(2, wire.requests.count { it.method == HttpMethod.GET && it.path.endsWith("/expenses") })
                when (status) {
                    200 -> assertTrue(repo.getExpenses().single().reversed)
                    403 -> assertTrue(repo.getExpenses().isEmpty())
                    503 -> assertEquals(actorId.value, repo.getExpenses().single().id)
                }
            } finally {
                repo.close()
            }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun expenseHistoryDenialAlsoRemovesLoadedFormChoices() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire, dispatcher = dispatcher)
        try {
            val vm = TraderViewModel(repo)
            wire.response = expenseHistory(listOf(actorId.value))
            vm.loadScreen(TraderScreen.EXPENSES)
            advanceUntilIdle()
            assertEquals(actorId.value, vm.uiState.value.expenses.single().id)
            assertEquals("2026-12-02", vm.uiState.value.expenseShopToday)
            wire.response = expenseCategories(productId.value)
            vm.openAddExpenseDialog(true)
            advanceUntilIdle()
            assertEquals(1, vm.uiState.value.serverExpenseCategories.size)
            wire.response = TransportResponse(403, body = "{}")
            vm.loadScreen(TraderScreen.EXPENSES)
            advanceUntilIdle()
            val denied = vm.uiState.value
            assertEquals(ReadStatus.FAILED, denied.readStatus[TraderScreen.EXPENSES])
            assertTrue(denied.expenses.isEmpty())
            assertTrue(denied.serverExpenseCategories.isEmpty())
            assertNull(denied.expenseShopToday)
            assertNull(denied.lastExpenseActionMessageEn)
            wire.response = expenseHistory(listOf(customerId.value))
            vm.loadScreen(TraderScreen.EXPENSES, retry = true)
            advanceUntilIdle()
            assertEquals(customerId.value, vm.uiState.value.expenses.single().id)
            assertTrue(vm.uiState.value.serverExpenseCategories.isEmpty())
        } finally {
            repo.close()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun expenseDenialClearsBothCachesAndBlocksAnOlderReadUntilFreshAccess() = runBlocking {
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire)
        wire.response = expenseHistory(listOf(actorId.value))
        repo.refreshExpenses().getOrThrow()
        wire.response = expenseCategories(productId.value)
        assertEquals("نقل", repo.loadExpenseCategories().getOrThrow().single().name(AppLanguage.EN))
        val draft = repo.getDraftOperationId("expense")

        val late = wire.delayed({ repo.loadExpenseCategories() }) {
            wire.response = TransportResponse(403, body = "{}")
            assertTrue(repo.refreshExpenses().isFailure)
            assertTrue(repo.expensesFlow.value.isEmpty())
            assertTrue(repo.getServerExpenseCategories().isEmpty())
        }
        assertTrue(late.isFailure)
        assertTrue(repo.getServerExpenseCategories().isEmpty())
        assertEquals(draft, repo.getDraftOperationId("expense"))

        wire.response = expenseHistory(listOf(customerId.value))
        repo.refreshExpenses().getOrThrow()
        assertEquals(customerId.value, repo.getExpenses().single().id)
        val oldHistory = wire.delayed({ repo.refreshExpenses() }) {
            wire.response = TransportResponse(403, body = "{}")
            assertTrue(repo.loadExpenseCategories().isFailure)
        }
        assertTrue(oldHistory.isFailure)
        assertTrue(repo.getExpenses().isEmpty())
    }

    @Test
    fun newerExpenseReadsWinOverLateSuccessAndLateDenial() = runBlocking {
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire)
        for (old in listOf(expenseHistory(listOf(actorId.value)), TransportResponse(403, body = "{}"))) {
            wire.response = old
            val late = wire.delayed({ repo.refreshExpenses() }) {
                wire.response = expenseHistory(listOf(productId.value))
                repo.refreshExpenses().getOrThrow()
            }
            assertTrue(late.isFailure)
            assertEquals(productId.value, repo.getExpenses().single().id)
        }
        wire.response = expenseCategories(actorId.value)
        val late = wire.delayed({ repo.loadExpenseCategories() }) {
            wire.response = expenseCategories(productId.value)
            repo.loadExpenseCategories().getOrThrow()
        }
        assertTrue(late.isFailure)
        assertEquals(productId.value, repo.getServerExpenseCategories().single().id)
    }

    @Test
    fun expenseReadsRejectChangedCredentialsAndForeignCompany() = runBlocking {
        val wire = ExpenseWire()
        var active = CurrentAuthScope(companyId, actorId, deviceId, validToken, 1L)
        val repo = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(wire, "https://api.example.com") { active.token },
            companyId, actorId, deviceId, authScopeProvider = { active }
        )
        wire.response = expenseHistory(listOf(productId.value))
        val late = wire.delayed({ repo.refreshExpenses() }) { active = active.copy(token = "rotated-token") }
        assertTrue(late.isFailure)
        assertTrue(repo.getExpenses().isEmpty())
        wire.response = wire.response.copy(body = wire.response.body.replace(companyId.value, actorId.value))
        assertTrue(repo.refreshExpenses().isFailure)
        wire.response = expenseCategories(actorId.value)
        val categories = wire.delayed({ repo.loadExpenseCategories() }) { active = active.copy(generation = 2L) }
        assertTrue(categories.isFailure)
        assertTrue(repo.getServerExpenseCategories().isEmpty())
    }

    @Test
    fun expenseReceiptUsesServerDayEvenOnReplayAndNeverInventsDeviceDay() = runBlocking {
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire)
        wire.response = expenseReceipt(actorId.value, "2026-12-02", "2026-12-01T23:30:00Z")
        val receipt = repo.submitTaxi("taxi-midnight")
        assertEquals("2026-12-02", receipt.date)
        assertEquals("نقل", receipt.categoryLabel(AppLanguage.EN))
        wire.response = expenseReceipt(productId.value, postedAt = "2026-12-01T23:30:00-03:00")
        assertEquals(receipt, repo.submitTaxi("taxi-midnight"))
        assertEquals("2026-12-01", repo.submitTaxi("taxi-legacy").date)
        wire.response = expenseReceipt(customerId.value)
        assertEquals("", repo.submitTaxi("taxi-undated").date)
    }

    @Test
    fun expenseDenialDoesNotLoseACompletedReceiptOrRestoreDeniedHistory() = runBlocking {
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire)
        wire.response = expenseReceipt(productId.value, "2026-12-02")
        val receipt = wire.delayed({ repo.submitTaxi("taxi-in-flight") }) {
            wire.response = TransportResponse(403, body = "{}")
            assertTrue(repo.refreshExpenses().isFailure)
        }
        assertEquals(productId.value, receipt.id)
        assertTrue(repo.getExpenses().isEmpty())
        assertEquals(receipt, repo.submitTaxi("taxi-in-flight"))
        assertTrue(repo.getExpenses().isEmpty())
    }

    @Test
    fun expenseWindowKeepsOnlyMissingConcurrentReceiptsAndServerReversalWins() = runBlocking {
        val wire = ExpenseWire()
        val (repo, _) = createRepository(wire)
        val ids = (1..50).map { it.toString().padStart(26, '0') }
        wire.response = expenseHistory(ids)
        repo.refreshExpenses().getOrThrow()
        val server = listOf(customerId.value) + ids.drop(1)
        wire.response = expenseHistory(server, reversed = customerId.value)
        wire.delayed({ repo.refreshExpenses() }) {
            wire.response = expenseReceipt(customerId.value, "2026-12-02")
            repo.submitTaxi("taxi-reversed")
            assertEquals(50, repo.getExpenses().size)
            wire.response = expenseReceipt(productId.value, "2026-12-02")
            repo.submitTaxi("taxi-concurrent")
            assertEquals(50, repo.getExpenses().size)
        }.getOrThrow()
        val merged = repo.getExpenses()
        assertEquals(listOf(productId.value) + server.take(49), merged.map { it.id })
        assertTrue(merged[1].reversed)
        wire.response = expenseHistory(ids)
        repo.refreshExpenses().getOrThrow()
        assertEquals(ids, repo.getExpenses().map { it.id })
    }

    @Test
    fun expenseHistoryPreservesServerVoucherAndExactReversalAmount() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport)
        transport.defaultResponse = TransportResponse(200, body = """
            {"company_id":"${companyId.value}","expenses":[{
                "id":"${actorId.value}","currency":"ILS","title":"Delivery","date":"2026-12-01",
                "amount":"90071992547409.010000","paid_from":"cash","category_name":"Transport",
                "category_name_en":null,"expense_number":"EXP-000017","status":"reversed"
            }]}
        """.trimIndent())
        repo.refreshExpenses().getOrThrow()
        val entry = repo.getExpenses().single()
        assertEquals("Transport", entry.categoryLabel(AppLanguage.EN))
        assertEquals("EXP-000017", entry.voucherNumber)
        assertEquals(BigDecimal("90071992547409.010000"), entry.amountExact)
        assertTrue(entry.reversed)
    }

    @Test
    fun legacyMetadataCannotAcknowledgeChangedBarcode() = runBlocking {
        val transport = QueueMockTransport()
        val (repo, _) = createRepository(transport)
        val product = Product(
            id = productId.value, nameAr = "سكر", nameEn = "Sugar", category = ProductCategory.PANTRY,
            barcode = "123", priceExact = BigDecimal.TEN, unitAr = "كغم", unitEn = "kg",
            stockCount = 1, accentHex = 0xFF2E7D32
        )
        @Suppress("UNCHECKED_CAST")
        val cache = ProductionTraderRepository::class.java.getDeclaredField("_productsFlow")
            .apply { isAccessible = true }.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<Product>>
        cache.value = listOf(product)
        val result = repo.saveProduct(
            product.id, product.nameAr, product.nameEn, product.category, product.unitAr, product.unitEn,
            "456", BigDecimal.TEN, null, 0, 0, "", "", null, false, repo.getCurrentSession()
        )
        assertTrue(result.isFailure)
        assertTrue(transport.requests.isEmpty())
        assertEquals(product, repo.findProductById(product.id))
    }
}

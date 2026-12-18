package com.example.data

import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.*
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.ui.screens.PurchasesFilter
import androidx.lifecycle.viewModelScope
import com.example.model.TraderScreen
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BillDetailReadTest {
    private val company = ServerUlid.parse("01JMB000000000000000000001")
    private val actor = ServerUlid.parse("01JMB000000000000000000002")
    private val device = ClientUuid.parse("00000000-0000-4000-8000-000000000001")
    private val id = "01JCV8X9M2NQW3TYZ4R5S00004"
    private val header = """
        "id":"$id","bill_number":"B-1","supplier_id":"01JCV8X9M2NQW3TYZ4R5S00015",
        "date":"2026-01-01","total_exact":"9007199254740993.001","paid_exact":"0.001",
        "currency":"ILS","status":"posted"
    """
    private val line = """"product_id":"01JCV8X9M2NQW3TYZ4R5S00014","ordered_quantity":"0.500001","unit_name":"box""""
    private val detail = """{$header,"receiving_status":"partial","lines":[
        {"id":"01JCV8X9M2NQW3TYZ4R5S00011",$line,"previously_received_quantity":"0.500001","remaining_quantity":"0","is_received":true},
        {"id":"01JCV8X9M2NQW3TYZ4R5S00012",$line,"previously_received_quantity":"0.5","remaining_quantity":"0.000001","is_received":false}
    ]}"""
    private val access = setOf("vendors.view", "purchasing.purchase.view", "purchasing.cost.view")
    private var generation = 1L
    private val requests = mutableListOf<TransportRequest>()
    private var respond = { TransportResponse(200, body = detail) }
    private fun repository(grants: Set<String> = access, io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO) = ProductionTraderRepository.forTesting(
        MobileMerchantApiClient(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                requests.add(request)
                return respond()
            }
        }, "https://api.test.example") { "test-token" }, company, actor, device,
        authScopeProvider = { CurrentAuthScope(company, actor, device, "test-token", generation) },
        permissions = grants, ioDispatcher = io
    )
    private val summary = repository().parseAuthoritativePurchaseBill(StrictJsonParser.parseObject("{$header}"))

    @Test fun returnsReducePayableWithoutInventingCashPayments() {
        val repo = repository()
        fun parse(amount: String) = repo.parseAuthoritativePurchaseBill(StrictJsonParser.parseObject(
            """{$header,"returned_exact":"3.000001","remaining_exact":"$amount"}"""
        ))
        val partial = parse("9007199254740989.999999")
        assertEquals(BigDecimal("9007199254740989.999999"), partial.remainingPayableExact)
        assertEquals(BigDecimal("0.001"), partial.paidExact)
        assertEquals(BigDecimal("9007199254740993.000"), summary.remainingPayableExact)
        val settled = parse("0.000000")
        assertEquals(0, settled.remainingPayableExact.signum())
        assertFalse(PurchasesFilter.OPEN_PAYABLES.matches(settled))
        assertFalse(PurchasesFilter.UNPAID.matches(settled.copy(paidExact = BigDecimal.ZERO)))
        assertTrue(runCatching { parse("-1") }.isFailure)
    }

    @Test fun receiptProductUsesOneScopedReadAndRejectsUnverifiedStock() = runBlocking {
        val repo = repository(access + "inventory.stock.transfer")
        val sku = "01JCV8X9M2NQW3TYZ4R5S00014"
        val warehouse = "01JMB000000000000000000003"
        val item = """{"id":"$sku","sku":"SKU","barcode":null,"name":"Test","unit_price":null,
            "tax_rate":null,"tax_rate_id":null,"is_tracked":true,"available_quantity":"0.000000",
            "base_unit":{"id":"$id","code":"PCS","name":"Piece"},
            "default_unit":{"unit_id":"$id","product_unit_id":"$id","conversion_to_base":"1.000000","sale_price":null},
            "units":[]}"""
        fun page(row: String) = TransportResponse(200, body = """{"company_id":"${company.value}",
            "generated_at":"2026-12-01T10:00:00Z","lookup_context":{"mode":"exact_ids","schema_version":"1",
            "warehouse_id":"$warehouse","requested_ids":["$sku"]},"products":[$row]}""")
        respond = { page(item) }
        assertEquals(sku, repo.receiptProduct(sku)?.id)
        assertEquals(HttpMethod.GET, requests.single().method)
        assertEquals("/api/mobile/v1/companies/${company.value}/products", requests.single().path)
        assertEquals(mapOf("ids" to sku, "warehouse_id" to warehouse), requests.single().queryParams)
        assertTrue(repo.getProducts().isEmpty())
        respond = { page("") }
        assertNull(repo.receiptProduct(sku))
        respond = { page(item.replace("true", "false")) }
        assertNull(repo.receiptProduct(sku))
        respond = { TransportResponse(403, body = "{}") }
        assertTrue(runCatching { repo.receiptProduct(sku) }.isFailure)
        respond = { generation++; page(item) }
        assertTrue(runCatching { repo.receiptProduct(sku) }.isFailure)
        assertEquals(5, requests.size)
    }

    @Test fun explicitReadOnlyAndExactMixedLines() = runBlocking {
        val repo = repository()
        assertFalse(PurchasesFilter.TEXT_ONLY.matches(summary))
        assertTrue(PurchasesFilter.AWAITING_RECEIPT.matches(summary))
        assertTrue(requests.isEmpty())
        val bill = repo.readBillDetail(summary)
        assertEquals(HttpMethod.GET, requests.single().method)
        assertEquals("/api/mobile/v1/companies/${company.value}/purchases/$id", requests.single().path)
        assertEquals(BigDecimal("9007199254740993.001"), bill.totalExact)
        assertEquals(BigDecimal("0.001"), bill.paidExact)
        assertTrue(bill.lines.first().isReceived)
        assertEquals(BigDecimal("0.000001"), bill.lines.last().pendingQuantityExact)
        assertEquals("box", bill.lines.last().documentUnitName)
        assertNull(bill.lines.first().unitCostExact)
        assertTrue(repo.getPurchaseBills().isEmpty())
        assertFalse(repo.getCurrentSession().canReceiveBills())
        assertTrue(repository(access + "inventory.stock.transfer").getCurrentSession().canReceiveBills())
    }

    @Test fun deniedStaleOrMismatchedReadsNeverPublish() = runBlocking {
        for (missing in access) {
            assertTrue(runCatching { repository(access - missing).readBillDetail(summary) }.isFailure)
        }
        assertTrue(requests.isEmpty())
        val repo = repository()
        for (bad in listOf(detail.replace(id, "01JCV8X9M2NQW3TYZ4R5S00005"),
            detail.replace("S00015", "S00016"), detail.replace("S00012", "S00011"), "{$header}")) {
            respond = { TransportResponse(200, body = bad) }
            assertTrue(runCatching { repo.readBillDetail(summary) }.isFailure)
        }
        respond = { generation++; TransportResponse(200, body = detail) }
        assertTrue(runCatching { repo.readBillDetail(summary) }.isFailure)
        assertTrue(repo.getPurchaseBills().isEmpty())
    }

    @Test fun retryCompletedBillCannotCreateReceipt() = runBlocking {
        val repo = repository(access + "inventory.stock.transfer")
        repo.seedPurchaseBill(summary)
        respond = { TransportResponse(403, body = "{}") }
        assertTrue(runCatching { repo.readBillDetail(summary) }.isFailure)
        respond = { TransportResponse(200, body = detail.replace("partial", "received")
            .replace("0.000001", "0").replace("false", "true")) }
        val completed = repo.readBillDetail(summary)
        assertTrue(completed.isReceived)
        assertTrue(completed.lines.all { it.isReceived })
        val last = completed.lines.last()
        assertTrue(repo.submitReceipt(id, last.productId, BigDecimal.ONE, "", "new", last.id).isFailure)
        assertEquals(3, requests.size)
        assertTrue(requests.all { it.method == HttpMethod.GET })
    }

    @Test fun historyDoesNotBecomePayableOrReceivable() = runBlocking {
        val repo = repository()
        val legacy = repo.parseAuthoritativePurchaseBill(StrictJsonParser.parseObject("{${header.substringBefore(",\"status")}}"))
        assertTrue(legacy.isPosted)
        for (status in listOf("draft", "void", "unknown")) {
            val row = repo.parseAuthoritativePurchaseBill(StrictJsonParser.parseObject("{${header.replace("posted", status)}}"))
            assertEquals(summary.totalExact, row.totalExact)
            assertEquals(summary.paidExact, row.paidExact)
            assertEquals(BigDecimal.ZERO, row.remainingPayableExact)
            assertEquals(BigDecimal.ZERO, row.copy(serverOutstandingExact = BigDecimal.TEN).remainingPayableExact)
            assertEquals(listOf(PurchasesFilter.ALL), PurchasesFilter.entries.filter { it.matches(row) })
            assertFalse(PurchasesFilter.RECEIVED.matches(row.copy(isReceived = true)))
            val detailed = row.copy(lines = repo.parseAuthoritativePurchaseBill(StrictJsonParser.parseObject(detail)).lines)
            assertTrue(detailed.effectiveLines.isEmpty())
            assertEquals(BigDecimal.ZERO, detailed.pendingQuantityExact)
            assertTrue(runCatching { repo.readBillDetail(row) }.isFailure)
        }
        assertTrue(requests.isEmpty())
    }

    @Test fun stalePostedReadInvalidatesOnlyMatchingSummary() = runBlocking {
        val repo = repository()
        repo.seedPurchaseBill(summary)
        respond = { TransportResponse(200, body = detail.replace("posted", "void")) }
        val failure = runCatching { repo.readBillDetail(summary) }.exceptionOrNull()
        assertTrue(failure is ProductionTraderRepository.BillNoLongerPosted)
        assertEquals(summary.copy(status = "void"), repo.getPurchaseBills().single())
        assertEquals(HttpMethod.GET, requests.single().method)
    }

    private fun billId(number: Int) = id.dropLast(3) + number.toString().padStart(3, '0')

    private fun page(numbers: IntProgression, next: String? = null): String {
        val rows = numbers.map { n ->
            val fields = header.replace(id, billId(n))
            val remaining = if (n == 4) "0.000001" else "0"
            """{$fields,"is_received":${n != 4},"remaining_exact":"$remaining"}"""
        }
        val cursor = next?.let { "\"$it\"" } ?: "null"
        return """{"company_id":"${company.value}","count":${rows.size},"purchases":$rows,
            "data":$rows,"has_more":${next != null},"next_before_id":$cursor}"""
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun signedInEntryLoadsExistingBillOnceFromEitherRoute() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            for (screen in listOf(TraderScreen.PURCHASES, TraderScreen.SUPPLIER_DETAIL)) {
                requests.clear()
                val repo = repository(io = dispatcher)
                val vm = TraderViewModel(repo)
                try {
                    respond = { TransportResponse(200, body = page(4..4)) }
                    advanceUntilIdle()
                    assertTrue(requests.isEmpty())
                    vm.loadScreen(screen)
                    vm.loadScreen(screen)
                    advanceUntilIdle()
                    vm.loadScreen(TraderScreen.PURCHASES)
                    advanceUntilIdle()
                    assertEquals(1, requests.size)
                    assertTrue(vm.uiState.value.hasCompletePurchaseHistory)
                    val existing = vm.uiState.value.purchaseBills.single()
                    respond = { TransportResponse(200, body = detail) }
                    assertEquals(id, requireNotNull(vm.billReader)(existing).id)
                    assertEquals(2, requests.size)
                } finally {
                    vm.viewModelScope.cancel()
                    repo.close()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun entryHonorsPermissionsAndLeavesFailedHistoryForExplicitRetry() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            for (grants in listOf(access - "purchasing.cost.view", access)) {
                val repo = repository(grants, dispatcher)
                val vm = TraderViewModel(repo)
                try {
                    respond = { TransportResponse(503, body = "{}") }
                    vm.loadScreen(TraderScreen.SUPPLIER_DETAIL)
                    advanceUntilIdle()
                    vm.loadScreen(TraderScreen.PURCHASES)
                    advanceUntilIdle()
                    val allowed = grants == access
                    assertEquals(if (allowed) 1 else 0, requests.size)
                    assertEquals(allowed, vm.uiState.value.canRetryPurchaseHistory)
                    respond = { TransportResponse(200, body = page(4..4)) }
                    vm.retryPurchaseHistory()
                    advanceUntilIdle()
                    assertEquals(if (allowed) 2 else 0, requests.size)
                    assertEquals(allowed, vm.uiState.value.hasCompletePurchaseHistory)
                } finally {
                    vm.viewModelScope.cancel()
                    repo.close()
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun restartFindsOldestPartialBillInPurchasesAndSupplierHistory() = runBlocking {
        val repo = repository(access + "inventory.stock.transfer")
        val path = "/api/mobile/v1/companies/${company.value}/purchases"
        respond = {
            val request = requests.last()
            EndpointSecurity.validateEndpointQueryParams(request.path, request.queryParams)
            TransportResponse(200, body = when (requests.size) {
                1 -> page(34 downTo 5, billId(5))
                2 -> page(4..4)
                else -> detail
            })
        }
        repo.refreshPurchases()
        assertEquals(listOf(path, path), requests.map { it.path })
        assertTrue(requests.first().queryParams.isEmpty())
        assertEquals(mapOf("before_id" to billId(5)), requests.last().queryParams)
        val bills = repo.getPurchaseBills()
        assertEquals((34 downTo 4).map(::billId), bills.map { it.id })
        assertEquals(30, bills.count(PurchasesFilter.RECEIVED::matches))
        assertEquals(listOf(id), bills.filter(PurchasesFilter.OPEN_PAYABLES::matches).map { it.id })
        val pending = bills.filter(PurchasesFilter.AWAITING_RECEIPT::matches).single()
        val supplierBill = bills.filter { it.supplierId == summary.supplierId }.last()
        assertEquals(id, pending.id)
        assertEquals(pending, supplierBill)
        assertEquals(BigDecimal("0.000001"), repo.readBillDetail(supplierBill).lines.last().pendingQuantityExact)
        assertEquals("$path/$id", requests.last().path)
        assertTrue(requests.all { it.method == HttpMethod.GET })
    }

    @Test fun brokenContinuationNeverReplacesPriorBills() = runBlocking {
        val repo = repository()
        repo.seedPurchaseBill(summary)
        val first = page(9 downTo 8, billId(8))
        for (bad in listOf(
            page(7..7, billId(8)), page(8..8), page(7..7, "invalid"),
            page(7..7, billId(6)), page(7..7).replace("false,\"next_before_id\"", "true,\"next_before_id\""),
            page(7..7).replace(company.value, actor.value), """{"data":[]}""", null
        )) {
            requests.clear()
            respond = {
                if (requests.size == 1) TransportResponse(200, body = first)
                else if (bad == null) TransportResponse(503, body = "{}")
                else TransportResponse(200, body = bad)
            }
            repo.refreshPurchases()
            assertEquals(2, requests.size)
            assertEquals(listOf(billId(9), billId(8), id), repo.getPurchaseBills().map { it.id })
            assertEquals(summary, repo.getPurchaseBills().last())
            assertEquals(PurchaseHistoryStatus.INCOMPLETE, repo.purchaseHistoryStatus.value)
            assertNotNull(repo.lastRefreshError.value)
        }
    }

    @Test fun laterFailureKeepsVerifiedPageAndRetryCompletesHistory() = runBlocking {
        val repo = repository()
        respond = {
            assertEquals(PurchaseHistoryStatus.LOADING, repo.purchaseHistoryStatus.value)
            when (requests.size) {
                1 -> TransportResponse(503, body = "{}")
                2, 4 -> TransportResponse(200, body = page(34 downTo 5, billId(5)))
                3 -> TransportResponse(503, body = "{}")
                else -> TransportResponse(200, body = page(4..4))
            }
        }
        repo.refreshPurchases()
        assertEquals(PurchaseHistoryStatus.FAILED, repo.purchaseHistoryStatus.value)
        repo.refreshPurchases()
        assertEquals(PurchaseHistoryStatus.INCOMPLETE, repo.purchaseHistoryStatus.value)
        assertEquals((34 downTo 5).map(::billId), repo.getPurchaseBills().map { it.id })
        repo.refreshPurchases()
        assertEquals(PurchaseHistoryStatus.COMPLETE, repo.purchaseHistoryStatus.value)
        assertEquals((34 downTo 4).map(::billId), repo.getPurchaseBills().map { it.id })
    }

    @Test fun concurrentBillAndReceiptSurviveSuccessfulContinuation() = runBlocking {
        val repo = repository()
        val newest = summary.copy(id = billId(35))
        val received = summary.copy(isReceived = true)
        repo.seedPurchaseBill(summary)
        respond = {
            if (requests.size == 1) TransportResponse(200, body = page(34 downTo 5, billId(5)))
            else {
                repo.seedPurchaseBill(received)
                repo.seedPurchaseBill(newest)
                TransportResponse(200, body = page(4..4))
            }
        }
        repo.refreshPurchases()
        val rows = repo.getPurchaseBills()
        assertEquals(PurchaseHistoryStatus.COMPLETE, repo.purchaseHistoryStatus.value)
        assertEquals(32, rows.size)
        assertEquals((35 downTo 4).map(::billId), rows.map { it.id })
        assertEquals(received, rows.single { it.id == id })
        assertEquals(newest, rows.first())
    }

    @Test fun legacyListAndPurchaseOnlyCursorValidation() = runBlocking {
        respond = { TransportResponse(200, body = """{"data":[{$header}]}""") }
        val repo = repository()
        repo.refreshPurchases()
        assertEquals(listOf(summary), repo.getPurchaseBills())
        val path = requests.single().path
        fun allowed(endpoint: String, cursor: String) = runCatching {
            EndpointSecurity.validateEndpointQueryParams(endpoint, mapOf("before_id" to cursor))
        }.isSuccess
        assertTrue(allowed(path, id))
        assertFalse(allowed(path, "not-a-cursor"))
        assertFalse(allowed("$path/$id", id))
        assertFalse(allowed("$path/recovery", id))
    }

    @Test fun deniedSwitchedOrCancelledScopeCannotPublishPages() = runBlocking {
        for (missing in access) repository(access - missing).refreshPurchases()
        assertTrue(requests.isEmpty())
        val repo = repository()
        respond = { generation++; TransportResponse(200, body = page(9..9, billId(9))) }
        repo.refreshPurchases()
        assertEquals(1, requests.size)
        assertTrue(repo.getPurchaseBills().isEmpty())
        val fresh = repository()
        val job = launch {
            respond = { cancel(); TransportResponse(200, body = page(9..9, billId(9))) }
            fresh.refreshPurchases()
            fail("Cancellation was swallowed")
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(2, requests.size)
        assertTrue(fresh.getPurchaseBills().isEmpty())
    }

    @Test fun conflictingAliasesRejectEvenWhenBothListsAreValid() = runBlocking {
        val repo = repository()
        respond = { TransportResponse(200, body = page(7..7).replaceFirst(billId(7), billId(6))) }
        repo.refreshPurchases()
        assertTrue(repo.getPurchaseBills().isEmpty())
        assertEquals(PurchaseHistoryStatus.FAILED, repo.purchaseHistoryStatus.value)
        respond = { TransportResponse(200, body = page(7..7)) }
        repo.refreshPurchases()
        assertEquals(billId(7), repo.getPurchaseBills().single().id)
        assertEquals(PurchaseHistoryStatus.COMPLETE, repo.purchaseHistoryStatus.value)
    }

    @Test fun authDenialOnContinuationDoesNotPublishBufferedBills() = runBlocking {
        for (code in listOf(401, 403)) {
            requests.clear()
            val repo = repository()
            repo.seedPurchaseBill(summary)
            respond = {
                if (requests.size == 1) TransportResponse(200, body = page(9..9, billId(9)))
                else TransportResponse(code, body = "{}")
            }
            repo.refreshPurchases()
            assertEquals(2, requests.size)
            assertTrue(repo.getPurchaseBills().isEmpty())
            assertEquals(PurchaseHistoryStatus.FAILED, repo.purchaseHistoryStatus.value)
        }
    }

    @Test fun timeoutKeepsHistoryOnlyWithoutDenialHeaders() = runBlocking {
        for (status in listOf(null, 403)) {
            requests.clear()
            val repo = repository()
            repo.seedPurchaseBill(summary)
            respond = {
                if (requests.size == 1) TransportResponse(200, body = page(9..9, billId(9)))
                else throw HttpTransportException(HttpTransportException.CATEGORY_TIMEOUT, "Timeout", status)
            }
            repo.refreshPurchases()
            assertEquals(2, requests.size)
            val expected = if (status == null) listOf(billId(9), id) else emptyList()
            assertEquals(expected, repo.getPurchaseBills().map { it.id })
            assertEquals(if (status == null) PurchaseHistoryStatus.INCOMPLETE else PurchaseHistoryStatus.FAILED,
                repo.purchaseHistoryStatus.value)
        }
    }

    @Test fun cancelledContinuationStillHonorsKnownDenialForOriginalScope() = runBlocking {
        for (replaceSession in listOf(false, true)) {
            requests.clear()
            val repo = repository()
            repo.seedPurchaseBill(summary)
            val job = launch {
                respond = {
                    if (requests.size == 1) TransportResponse(200, body = page(9..9, billId(9)))
                    else {
                        if (replaceSession) generation++
                        cancel()
                        TransportResponse(403, body = "{}")
                    }
                }
                repo.refreshPurchases()
            }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(2, requests.size)
            assertEquals(if (replaceSession) listOf(summary) else emptyList(), repo.getPurchaseBills())
        }
    }

    @Test fun cancelledContinuationPreservesConcurrentWriteAndDiscardsBuffer() = runBlocking {
        val repo = repository()
        val job = launch {
            respond = {
                if (requests.size == 1) TransportResponse(200, body = page(9..9, billId(9)))
                else {
                    repo.seedPurchaseBill(summary)
                    cancel()
                    TransportResponse(200, body = page(8..8))
                }
            }
            repo.refreshPurchases()
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(2, requests.size)
        assertEquals(listOf(summary), repo.getPurchaseBills())
        assertEquals(PurchaseHistoryStatus.INCOMPLETE, repo.purchaseHistoryStatus.value)
    }

    @Test fun malformedOrDuplicatePageCannotOverwriteConcurrentReceipt() = runBlocking {
        val repo = repository()
        val received = summary.copy(isReceived = true)
        for (bad in listOf(
            page(7 downTo 6).replace(billId(6), billId(7)),
            page(7 downTo 6).replace(billId(6), "invalid"),
            page(7..7).replace("\"count\":1", "\"count\":2"),
            page(7..7).replaceFirst(billId(7), billId(6))
        )) {
            requests.clear()
            repo.seedPurchaseBill(summary)
            respond = {
                if (requests.size == 1) TransportResponse(200, body = page(9..9, billId(9)))
                else {
                    repo.seedPurchaseBill(received)
                    TransportResponse(200, body = bad)
                }
            }
            repo.refreshPurchases()
            assertEquals(PurchaseHistoryStatus.INCOMPLETE, repo.purchaseHistoryStatus.value)
            assertEquals(listOf(billId(9), id), repo.getPurchaseBills().map { it.id })
            assertEquals(received, repo.getPurchaseBills().last())
        }
    }
}

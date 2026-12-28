package com.example.data

import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.merchantread.CustomerStatementAging
import com.example.data.mobile.merchantread.CustomerStatementCurrencySummary
import com.example.data.mobile.merchantread.CustomerStatementEntry
import com.example.data.mobile.merchantread.LiveCustomerStatement
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.InMemoryMerchantCommandStore
import com.example.data.mobile.outbox.MerchantCommandStore
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.model.AppLanguage
import com.example.model.Customer
import com.example.model.PaymentAllocationInput
import com.example.model.Supplier
import com.example.model.UserRole
import com.example.model.UserSession
import com.example.viewmodel.TraderViewModel
import java.io.IOException
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentPrecisionAndRefreshContractTest {

    private val companyA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val actorA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")
    private val deviceA = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val customerA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789C")
    private val customerB = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789E")
    private val supplierA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789D")
    private val cashAccountA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789F")
    private val targetInvA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S00001")
    private val targetPurA = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S00002")
    private val validToken = "1|sanctum_valid_token_test_1234567890_abcdef"

    private val validScope = CurrentAuthScope(
        companyId = companyA,
        actorId = actorA,
        deviceId = deviceA,
        token = validToken,
        generation = 1L
    )

    private val fullPermissions = setOf(
        "pos.sale",
        "purchases.manage",
        "expenses.manage",
        "reports.financial.view",
        "customers.view",
        "customers.manage",
        "money.receipt.create",
        "vendors.view",
        "vendors.manage",
        "money.payment.create"
    )

    private val ownerSession = UserSession(
        id = actorA.value,
        name = "Owner",
        username = "owner",
        role = UserRole.OWNER,
        branchNameAr = "الفرع الرئيسي",
        branchNameEn = "Main Branch",
        isDemoSession = false,
        permissions = fullPermissions
    )

    private fun seedCustomer(repo: ProductionTraderRepository, customer: Customer) {
        val field = ProductionTraderRepository::class.java.getDeclaredField("_customersFlow")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<Customer>>
        flow.value = listOf(customer)
    }

    private fun seedSupplier(repo: ProductionTraderRepository, supplier: Supplier) {
        val field = ProductionTraderRepository::class.java.getDeclaredField("_suppliersFlow")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(repo) as kotlinx.coroutines.flow.MutableStateFlow<List<Supplier>>
        flow.value = listOf(supplier)
    }

    private fun newRepo(
        transport: ReadClientTransport,
        baseCurrency: String = "ILS",
        minorUnits: Int = 2,
        commandStore: MerchantCommandStore = InMemoryMerchantCommandStore(),
        permissions: Set<String> = fullPermissions
    ): ProductionTraderRepository {
        val apiClient = MobileMerchantApiClient(
            transport = transport,
            baseOrigin = "https://api.example.com",
            tokenProvider = { validToken }
        )
        return ProductionTraderRepository.forTesting(
            apiClient = apiClient,
            companyId = companyA,
            actorId = actorA,
            deviceId = deviceA,
            commandStore = commandStore,
            authScopeProvider = { validScope },
            baseCurrency = baseCurrency,
            currencyMinorUnits = minorUnits,
            permissions = permissions
        )
    }

    private fun exactPaymentSnapshotJson(
        id: String,
        partyField: String,
        partyId: String,
        balanceField: String,
        targetType: String,
        targetId: String
    ): String = """
        {
          "id": "$id",
          "$partyField": "$partyId",
          "amount": "1.23",
          "amount_exact": "1.234567",
          "allocated_amount": "0.23",
          "allocated_amount_exact": "0.234567",
          "unallocated_amount": "1.00",
          "unallocated_amount_exact": "1.000000",
          "is_advance": false,
          "posted_at": "2026-11-28",
          "currency": "USD",
          "$balanceField": "8.765433",
          "allocations": [
            {
              "target_type": "$targetType",
              "target_id": "$targetId",
              "amount": "0.23",
              "amount_exact": "0.234567",
              "allocated_amount": "0.23",
              "allocated_amount_exact": "0.234567"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun rejectedSupplierPaymentCannotMaskDelayedDetailRedaction() = runBlocking {
        delayedDetailAfterPayment(supplier = true)
    }

    @Test
    fun rejectedCollectionCannotMaskDelayedDetailRedaction() = runBlocking {
        delayedDetailAfterPayment(supplier = false)
    }

    @Test
    fun unknownPaymentKeepsItsOperationButCannotMaskDelayedDetailRedaction() = runBlocking {
        for (supplier in listOf(true, false)) delayedDetailAfterPayment(supplier, Overlap.UNKNOWN)
    }

    @Test
    fun rejectedPaymentClearsOnlyUnavailableSupplierFieldsAndPreservesKnownZero() = runBlocking {
        delayedDetailAfterPayment(true, Overlap.HIDE_OWED)
        delayedDetailAfterPayment(true, Overlap.HIDE_ADVANCE)
    }

    @Test
    fun newerDetailAfterRejectionStillWinsOverDelayedRedaction() = runBlocking {
        for (supplier in listOf(true, false)) delayedDetailAfterPayment(supplier, Overlap.NEWER_DETAIL)
    }

    @Test
    fun unknownPaymentStillGuardsAgainstAnOverlappingStaleNumber() = runBlocking {
        for (supplier in listOf(true, false)) delayedDetailAfterPayment(supplier, Overlap.STALE_NUMBER)
    }

    private enum class Overlap { REJECTED, UNKNOWN, HIDE_OWED, HIDE_ADVANCE, NEWER_DETAIL, STALE_NUMBER }

    private suspend fun delayedDetailAfterPayment(
        supplier: Boolean, scenario: Overlap = Overlap.REJECTED
    ) = kotlinx.coroutines.coroutineScope {
        val unknown = scenario == Overlap.UNKNOWN || scenario == Overlap.STALE_NUMBER
        val newer = scenario == Overlap.NEWER_DETAIL
        val advance = scenario == Overlap.HIDE_ADVANCE
        val party = if (supplier) supplierA.value else customerA.value
        val type = if (supplier) "supplier" else "customer"
        val form = "${type}_payment"
        val path = "/${type}s/$party"
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val posts = AtomicInteger()
        val lookups = AtomicInteger()
        val store = InMemoryMerchantCommandStore()
        val grants = fullPermissions + setOf("purchasing.cost.view", "money.vendor_payment.create")
        val repo = newRepo(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.method == HttpMethod.POST && request.path.endsWith("$path/payments")) {
                    posts.incrementAndGet()
                    return if (unknown) TransportResponse(503, emptyMap(), "{}")
                    else TransportResponse(403, emptyMap(), """{"error":{"code":"FORBIDDEN","message":"Permission denied"}}""")
                }
                if (request.path.endsWith("/receipts/status")) {
                    lookups.incrementAndGet()
                    return TransportResponse(503, emptyMap(), "{}")
                }
                check(request.method == HttpMethod.GET && request.path.endsWith(path))
                val fields = when (reads.incrementAndGet()) {
                    1 -> when {
                        !supplier -> """"balance":"120.00""""
                        advance -> """"balance_owed":"0.00","advances":"12.00""""
                        else -> """"balance_owed":"120.00","advances":"0.00""""
                    }
                    2 -> {
                        held.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        when {
                            scenario == Overlap.STALE_NUMBER -> if (supplier) {
                                """"balance_owed":"200.00","advances":"0.00""""
                            } else """"balance":"200.00""""
                            !supplier -> """"balance":null"""
                            advance -> """"balance_owed":"0.00","advances":null"""
                            scenario == Overlap.HIDE_OWED -> """"balance_owed":null,"advances":"0.00""""
                            else -> """"balance_owed":null,"advances":null"""
                        }
                    }
                    3 -> if (supplier) """"balance_owed":"0.00","advances":"7.25"""" else """"balance":"0.00""""
                    else -> error("Unexpected party read")
                }
                return TransportResponse(200, emptyMap(), """{"id":"$party","currency":"ILS","name":"Party",$fields}""")
            }
        }, commandStore = store, permissions = grants)
        suspend fun detail(): Pair<BigDecimal?, BigDecimal?> = if (supplier) {
            repo.getSupplierDetail(party).getOrThrow().let { it.balanceOwedExact to it.advancesExact }
        } else repo.getCustomerDetail(party).getOrThrow().balanceExact to null

        val zero = BigDecimal("0.00")
        val initial = if (advance) zero to BigDecimal("12.00") else BigDecimal("120.00") to zero.takeIf { supplier }
        val expected = when (scenario) {
            Overlap.NEWER_DETAIL -> zero to BigDecimal("7.25").takeIf { supplier }
            Overlap.HIDE_ADVANCE -> zero to null
            Overlap.HIDE_OWED -> null to zero
            Overlap.STALE_NUMBER -> initial
            Overlap.REJECTED, Overlap.UNKNOWN -> null to null
        }
        assertEquals(initial, detail())
        val op = repo.getDraftOperationId(form)
        val delayed = async(Dispatchers.IO) { detail() }
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS))
            val result = if (supplier) {
                repo.recordSupplierPayment(party, BigDecimal("10.00"), "", ownerSession.copy(permissions = grants),
                    op, cashAccountA.value, "2026-11-28")
            } else repo.recordCustomerPayment(party, BigDecimal("10.00"), "", op, cashAccountA.value, "2026-11-28")
            assertTrue(result.isFailure)
            assertEquals(!unknown, result.exceptionOrNull() is ProductionTraderRepository.PaymentRejected)
            if (newer) assertEquals(expected, detail())
        } finally {
            release.countDown()
        }
        val returned = delayed.await()
        assertEquals(1, posts.get())
        assertEquals(if (unknown) 1 else 0, lookups.get())
        assertEquals(if (newer) 3 else 2, reads.get())
        val key = if (supplier) "suppay-$op" else "custpay-$op"
        val record = requireNotNull(store.findCommand(companyA.value, actorA.value, deviceA.value, key))
        assertEquals(op, record.commandId)
        assertEquals(if (unknown) CommandStatus.UNKNOWN_ACK else CommandStatus.FAILED, record.status)
        assertNull(record.responseSnapshot)
        assertTrue(repo.getCustomerTransactions().isEmpty())
        assertTrue(repo.getSupplierPayments().isEmpty())
        assertEquals(unknown, repo.isDraftRecovering(form))
        if (unknown) assertEquals(op, repo.getDraftOperationId(form))
        else assertNotEquals(op, repo.getDraftOperationId(form))
        val cached = if (supplier) {
            repo.getSuppliers().single().let { it.balanceOwedExact to it.advancesExact }
        } else repo.getCustomers().single().balanceExact to null
        assertEquals("$form detail", expected, returned)
        assertEquals("$form directory", expected, cached)
    }

    private enum class Confirmation { VERIFY, RETRY, DIRECT_WITHOUT_BALANCE, DIRECT_WITH_BALANCE }

    @Test
    fun laterPartyDetailWinsOverDelayedPaymentBalanceIncludingRedaction() = runBlocking {
        for (supplier in listOf(false, true)) {
            for (confirmation in Confirmation.values()) {
                for (redacted in listOf(false, true)) {
                    delayedPaymentBalance(supplier, confirmation, redacted, detailLast = false)
                    delayedPaymentBalance(supplier, confirmation, redacted, detailLast = true)
                }
            }
        }
    }

    private suspend fun delayedPaymentBalance(
        supplier: Boolean, confirmation: Confirmation, redacted: Boolean, detailLast: Boolean
    ) = kotlinx.coroutines.coroutineScope {
        val type = if (supplier) "supplier" else "customer"
        val party = if (supplier) supplierA.value else customerA.value
        val form = "${type}_payment"
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val detailStarted = CountDownLatch(1)
        val releaseDetail = CountDownLatch(1)
        val direct = confirmation == Confirmation.DIRECT_WITH_BALANCE
        val delegate = InMemoryMerchantCommandStore()
        val store = object : MerchantCommandStore by delegate {
            override fun markCompleted(companyId: String, commandId: String, responseSnapshotBytes: ByteArray): Boolean {
                if (direct) {
                    started.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
                return delegate.markCompleted(companyId, commandId, responseSnapshotBytes)
            }
        }
        var ready = false
        val posts = AtomicInteger()
        val details = AtomicInteger()
        val calls = AtomicInteger()
        val old = if (supplier) """"balance_owed":"235.00","advances":"15.00"""" else """"balance":"220.00""""
        val latest = when {
            supplier && redacted -> """"balance_owed":null,"advances":null"""
            supplier -> """"balance_owed":"187.25","advances":"7.25""""
            redacted -> """"balance":null"""
            else -> """"balance":"180.00""""
        }
        val receipt = """{"id":"R-23","${type}_id":"$party","amount":"80.00","currency":"ILS","allocations":[]}"""
        val snapshot = if (supplier) """"balance_owed":"265.00","advances":"5.00"""" else """"balance":"260.00""""
        val historical = receipt.dropLast(1) + ",$snapshot}"
        val repo = newRepo(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                calls.incrementAndGet()
                return when {
                    request.method == HttpMethod.POST -> {
                        posts.incrementAndGet()
                        if (direct) TransportResponse(201, emptyMap(), receipt.dropLast(1) + ",$old}")
                        else if (confirmation == Confirmation.DIRECT_WITHOUT_BALANCE) TransportResponse(201, emptyMap(), receipt)
                        else TransportResponse(201, mapOf("Idempotency-Key" to "conflict"), historical)
                    }
                    request.path.endsWith("/receipts/status") && ready -> {
                        val key = request.queryParams.getValue("idempotency_key")
                        TransportResponse(200, emptyMap(),
                            """{"status":"completed","idempotency_key":"$key","command_type":"$form","result":$historical}""")
                    }
                    request.path.endsWith("/${type}s/$party") -> {
                        val first = details.incrementAndGet() == 1 && !direct
                        if (first) {
                            started.countDown()
                            check(release.await(10, TimeUnit.SECONDS))
                        } else if (detailLast) {
                            detailStarted.countDown()
                            check(releaseDetail.await(10, TimeUnit.SECONDS))
                        }
                        val fields = if (first) old else latest
                        TransportResponse(200, emptyMap(), """{"id":"$party","name":"Party","currency":"ILS",$fields}""")
                    }
                    else -> TransportResponse(503, emptyMap(), "{}")
                }
            }
        }, commandStore = store)
        val op = repo.getDraftOperationId(form)
        suspend fun submit(): Result<BigDecimal?> = if (supplier) {
            repo.recordSupplierPayment(party, BigDecimal("80"), "", ownerSession, op, cashAccountA.value, "2026-11-28")
                .map { it.refreshedBalance?.net }
        } else {
            repo.recordCustomerPayment(party, BigDecimal("80"), "", op, cashAccountA.value, "2026-11-28")
                .map { it.runningBalanceExact }
        }
        if (!direct && confirmation != Confirmation.DIRECT_WITHOUT_BALANCE) {
            assertTrue(submit().isFailure)
            ready = true
        }
        val payment = async(Dispatchers.IO) {
            if (confirmation != Confirmation.VERIFY) submit().getOrThrow()
            else when (val verified = repo.verifyPendingPayment(form, op).getOrThrow()) {
                is VerifiedPayment.Collection -> verified.balance
                is VerifiedPayment.Disbursement -> verified.balance.net
                null -> error("Payment missing")
            }
        }
        val expected = if (redacted) null else BigDecimal("180.00")
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val detail = async(Dispatchers.IO) {
                if (supplier) repo.getSupplierDetail(party).getOrThrow().netBalanceExact
                else repo.getCustomerDetail(party).getOrThrow().balanceExact
            }
            if (detailLast) {
                assertTrue(detailStarted.await(5, TimeUnit.SECONDS))
                release.countDown()
                assertEquals("$form $confirmation before detail", BigDecimal("220.00"), payment.await())
                releaseDetail.countDown()
            }
            assertEquals("$form $confirmation detail", expected, detail.await())
        } finally {
            release.countDown()
            releaseDetail.countDown()
        }
        if (!detailLast) assertEquals("$form $confirmation result", expected, payment.await())
        fun checkDirectory() {
            if (supplier) {
                val row = repo.getSuppliers().single()
                assertEquals(if (redacted) null else BigDecimal("187.25"), row.balanceOwedExact)
                assertEquals(if (redacted) null else BigDecimal("7.25"), row.advancesExact)
            } else assertEquals(expected, repo.getCustomers().single().balanceExact)
        }
        checkDirectory()
        assertEquals(1, posts.get())
        assertEquals(if (direct) 1 else 2, details.get())
        val beforeReplay = calls.get()
        submit().getOrThrow()
        assertEquals("Local replay must stay offline", beforeReplay, calls.get())
        checkDirectory()
    }

    @Test
    fun customerDirectoryUpdatesMetadataWithoutRestoringRedactedOrDeniedBalances() = runBlocking {
        val id = customerA.value
        val directory = """{"company_id":"${companyA.value}","generated_at":"2026-11-28T10:00:00Z","has_more":false,
            "next_cursor":null,"customers":[{"id":"$id","name":"Updated","code":"C1","is_walk_in":false},
            {"id":"${customerB.value}","name":"Other","code":"C2","is_walk_in":false}]}"""
        var detail = TransportResponse(200, emptyMap(), """{"id":"$id","currency":"ILS","balance":"180.000001"}""")
        val repo = newRepo(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse =
                if (request.path.endsWith("/customers/$id")) detail else TransportResponse(200, emptyMap(), directory)
        })
        suspend fun refresh(expected: BigDecimal?) {
            repo.refreshCustomers().getOrThrow()
            val row = repo.getCustomers().single { it.id == id }
            assertEquals("Updated", row.nameEn)
            assertEquals(expected, row.balanceExact)
            assertNull(repo.getCustomers().single { it.id == customerB.value }.balanceExact)
        }
        repo.getCustomerDetail(id).getOrThrow()
        refresh(BigDecimal("180.000001"))
        detail = TransportResponse(200, emptyMap(), """{"id":"$id","currency":"ILS","balance":null}""")
        repo.getCustomerDetail(id).getOrThrow()
        refresh(null)
        seedCustomer(repo, Customer(id, "زبون", "Customer", balanceExact = BigDecimal("220.00")))
        detail = TransportResponse(403, emptyMap(), "{}")
        assertTrue(repo.getCustomerDetail(id).isFailure)
        assertTrue(repo.getCustomers().isEmpty())
        refresh(null)
    }

    @Test
    fun completedPaymentsIgnoreADifferentPartyCompanyOrCurrencyInTheBalanceRead() = runBlocking {
        for (supplier in listOf(false, true)) {
            val party = if (supplier) supplierA.value else customerA.value
            val type = if (supplier) "supplier" else "customer"
            val form = "${type}_payment"
            for (identity in listOf(
                """"id":"${customerB.value}","currency":"ILS"""",
                """"id":"$party","company_id":"other","currency":"ILS"""",
                """"id":"$party","company_id":null,"currency":"ILS"""",
                """"id":"$party"""",
                """"id":"$party","currency":null""",
                """"id":"$party","currency":"USD"""",
                """"name":"Missing ID","currency":"ILS""""
            )) {
                var posts = 0
                val transport = object : ReadClientTransport {
                    override fun execute(request: TransportRequest): TransportResponse {
                        if (request.method == HttpMethod.POST) {
                            posts++
                            return TransportResponse(201, emptyMap(),
                                """{"id":"R-23","${type}_id":"$party","amount":"80.00","currency":"ILS","allocations":[]}""")
                        }
                        return if (request.path.endsWith("/${type}s/$party")) TransportResponse(
                            200, emptyMap(), """{$identity,"balance":"900.00","balance_owed":"900.00","advances":"20.00"}"""
                        ) else TransportResponse(404, emptyMap(), "{}")
                    }
                }
                val repo = newRepo(transport)
                val op = repo.getDraftOperationId(form)
                if (supplier) {
                    seedSupplier(repo, Supplier(party, "مورد", "Supplier", balanceOwedExact = BigDecimal("300")))
                    val payment = repo.recordSupplierPayment(party, BigDecimal("80"), "", ownerSession, op,
                        cashAccountA.value, "2026-11-28").getOrThrow()
                    assertNull(payment.refreshedBalance?.owed)
                    assertNull(payment.refreshedBalance?.advances)
                    assertNull(repo.getSuppliers().single().balanceOwedExact)
                    assertNull(repo.getSuppliers().single().advancesExact)
                } else {
                    seedCustomer(repo, Customer(party, "زبون", "Customer", balanceExact = BigDecimal("300")))
                    val payment = repo.recordCustomerPayment(party, BigDecimal("80"), "", op,
                        cashAccountA.value, "2026-11-28").getOrThrow()
                    assertNull(payment.runningBalanceExact)
                    assertNull(repo.getCustomers().single().balanceExact)
                }
                assertEquals(1, posts)
                assertNotEquals(op, repo.getDraftOperationId(form))
            }
        }
    }

    @Test
    fun delayedSupplierEditCannotPublishIntoADeniedOrNewlyAuthorizedDirectory() = runBlocking {
        for (authorizedAgain in listOf(false, true)) {
            val id = supplierA.value
            val saving = CountDownLatch(1)
            val release = CountDownLatch(1)
            val puts = AtomicInteger()
            val lists = AtomicInteger()
            val repo = newRepo(object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    if (request.method == HttpMethod.PUT && request.path.endsWith("/suppliers/$id")) {
                        puts.incrementAndGet()
                        saving.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        return TransportResponse(200, emptyMap(), """{"id":"$id","name":"Earlier edit","code":"OLD"}""")
                    }
                    if (lists.incrementAndGet() > 1) {
                        return TransportResponse(200, emptyMap(),
                            """{"company_id":"${companyA.value}","generated_at":"2026-11-28T10:00:00Z","suppliers":[{"id":"$id","name":"Updated elsewhere","code":"NEXT","currency":"ILS"}],"has_more":false,"next_cursor":null}""")
                    }
                    return TransportResponse(403, emptyMap(), """{"error":{"code":"FORBIDDEN","message":"Denied"}}""")
                }
            })
            seedSupplier(repo, Supplier(id, "مورد", "Original", balanceOwedExact = BigDecimal("100")))
            val save = async(Dispatchers.IO) { repo.saveSupplier(id, "Earlier edit", "", "", ownerSession) }
            try {
                assertTrue(saving.await(10, TimeUnit.SECONDS))
                assertTrue(repo.refreshSuppliers().isFailure)
                assertTrue(repo.getSuppliers().isEmpty())
                assertTrue(repo.supplierDirectoryAccess.value.denied)
                if (authorizedAgain) {
                    repo.refreshSuppliers().getOrThrow()
                    assertFalse(repo.supplierDirectoryAccess.value.denied)
                }
            } finally {
                release.countDown()
            }
            save.await()
            assertEquals(1, puts.get())
            assertTrue(repo.isScopeActive())
            if (authorizedAgain) {
                assertEquals("Updated elsewhere", repo.getSuppliers().single().nameEn)
                assertEquals("NEXT", repo.getSuppliers().single().code)
            } else assertTrue(repo.getSuppliers().isEmpty())
        }
    }

    @Test
    fun slowCustomerDetailCannotEraseAConfirmationAfterTheDirectoryBecomesEmpty() = runBlocking {
        val party = customerA.value
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val receipt = """{"id":"R-23","customer_id":"$party","amount":"80.00","currency":"ILS","allocations":[],"balance":"220.00"}"""
        var posts = 0
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse = when {
                request.method == HttpMethod.POST -> {
                    posts++
                    TransportResponse(201, mapOf("Idempotency-Key" to "conflict"), receipt)
                }
                request.path.endsWith("/receipts/status") && started.count == 0L -> {
                    val key = request.queryParams.getValue("idempotency_key")
                    TransportResponse(200, emptyMap(),
                        """{"status":"completed","idempotency_key":"$key","command_type":"customer_payment","result":$receipt}""")
                }
                request.path.endsWith("/customers/$party") -> {
                    val stale = reads.incrementAndGet() == 1
                    if (stale) {
                        started.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                    val amount = if (stale) "300.00" else "220.00"
                    TransportResponse(200, emptyMap(), """{"currency":"ILS","id":"$party","name":"Ali","balance":"$amount"}""")
                }
                request.path.endsWith("/customers") -> TransportResponse(200, emptyMap(),
                    """{"company_id":"${companyA.value}","generated_at":"2026-11-28T10:00:00Z","has_more":false,"next_cursor":null,"customers":[]}""")
                else -> TransportResponse(503, emptyMap(), "{}")
            }
        }
        val repo = newRepo(transport)
        val op = repo.getDraftOperationId("customer_payment")
        seedCustomer(repo, Customer(party, "علي", "Ali", balanceExact = BigDecimal("300")))
        assertTrue(repo.recordCustomerPayment(party, BigDecimal("80"), "", op, cashAccountA.value, "2026-11-28").isFailure)
        val slowRead = async(Dispatchers.IO) { repo.getCustomerDetail(party).getOrThrow() }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val result = repo.verifyPendingPayment("customer_payment", op).getOrThrow()
            assertEquals(BigDecimal("220.00"), (result as VerifiedPayment.Collection).balance)
            repo.refreshCustomers().getOrThrow()
            assertTrue(repo.getCustomers().isEmpty())
        } finally {
            release.countDown()
        }
        assertEquals(BigDecimal("220.00"), slowRead.await().balanceExact)
        assertEquals(1, posts)
    }

    @Test
    fun verifyPendingPaymentNeedsNoDirectoryEntryAndNeverPostsEvenAfterAuthoritativeNotFound() = runBlocking {
        for (supplier in listOf(true, false)) {
            val form = if (supplier) "supplier_payment" else "customer_payment"
            val field = if (supplier) "supplier_id" else "customer_id"
            val party = if (supplier) supplierA.value else customerA.value
            val store = InMemoryMerchantCommandStore()
            var posts = 0
            var lookups = 0
            var phase = "conflict"
            var originalKey = ""
            val receipt = """{"id":"R-23","$field":"$party","amount_exact":"12.340000","currency":"ILS","allocations":[]}"""
            val transport = object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    if (request.method == HttpMethod.POST) {
                        posts++
                        originalKey = request.headers.getValue("Idempotency-Key")
                        return TransportResponse(201, mapOf("IDEMPOTENCY-key" to "another"), receipt)
                    }
                    if (!request.path.endsWith("/receipts/status")) return TransportResponse(404, emptyMap(), "{}")
                    lookups++
                    val key = request.queryParams.getValue("idempotency_key")
                    check(key == originalKey)
                    return when (phase) {
                        "missing" -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                        "wrong" -> TransportResponse(200, emptyMap(), """{"status":"completed","idempotency_key":"$key","command_type":"$form","result":${receipt.replace(party, "another-party")}}""")
                        "approved" -> TransportResponse(200, emptyMap(), """{"status":"completed","idempotency_key":"$key","command_type":"$form","result":$receipt}""")
                        else -> TransportResponse(503, emptyMap(), "{}")
                    }
                }
            }
            val writer = newRepo(transport, commandStore = store)
            val operation = writer.getDraftOperationId(form)
            val payment = if (supplier) writer.recordSupplierPayment(party, BigDecimal("12.34"), "Test", ownerSession, operation, cashAccountA.value, "2026-11-28")
                else writer.recordCustomerPayment(party, BigDecimal("12.34"), "Test", operation, cashAccountA.value, "2026-11-28")
            assertTrue("A conflicting acknowledgement cannot rotate $form", payment.isFailure)
            val reader = newRepo(transport, commandStore = store)
            val automaticLookups = lookups
            assertEquals(operation, reader.getDraftOperationId(form))
            assertEquals(CommandStatus.UNKNOWN_ACK, store.findCommand(companyA.value, actorA.value, deviceA.value, originalKey)?.status)
            assertTrue(reader.verifyPendingPayment(form, "unrelated").isFailure)
            assertEquals(automaticLookups, lookups)
            phase = "missing"
            assertNull(reader.verifyPendingPayment(form, operation).getOrThrow())
            assertEquals(operation, reader.getDraftOperationId(form))
            phase = "wrong"
            assertTrue(reader.verifyPendingPayment(form, operation).isFailure)
            assertEquals(operation, reader.getDraftOperationId(form))
            phase = "approved"
            val verified = reader.verifyPendingPayment(form, operation).getOrThrow()
            if (supplier) assertEquals(party, (verified as VerifiedPayment.Disbursement).supplierId)
            else assertEquals(party, (verified as VerifiedPayment.Collection).customerId)
            assertFalse(reader.isDraftRecovering(form))
            assertNotEquals(operation, reader.getDraftOperationId(form))
            assertEquals(1, posts)
            assertEquals(automaticLookups + 3, lookups)
        }
    }

    @Test
    fun onlyProofForTheSubmittedPaymentCanCompleteOrRotateItsOperation() = runBlocking {
        for (supplier in listOf(false, true)) {
            val form = if (supplier) "supplier_payment" else "customer_payment"
            val entity = if (supplier) "vendor_payment" else "customer_payment"
            val prefix = if (supplier) "suppay" else "custpay"
            val party = if (supplier) supplierA.value else customerA.value
            val field = if (supplier) "supplier_id" else "customer_id"
            val type = if (supplier) "purchase" else "invoice"
            val target = if (supplier) targetPurA.value else targetInvA.value
            val bill = """{"target_type":"$type","target_id":"$target","allocated_amount_exact":"8.200000","amount_exact":"8.200000"}"""
            val correct = """{"id":"PAY-17","$field":"$party","amount_exact":"10.200000","currency":"ILS","is_advance":false,"allocated_amount_exact":"8.200000","unallocated_amount_exact":"2.000000","allocations":[$bill]}"""
            val broken = listOf(
                correct.replace("""{"id":""", """{"company_id":"01JCV8X9M2NQW3TYZ4R5S6789Z","id":"""),
                correct.replace("""{"target_type":""", """{"company_id":null,"target_type":"""),
                """{"id":"other"}""",
                correct.replace(""""$field":"$party",""", ""),
                correct.replace(party, "different-party"),
                correct.replace(""""currency":"ILS",""", ""),
                correct.replace("ILS", "USD"),
                correct.replace(""""amount_exact":"10.200000",""", ""),
                correct.replace("10.200000", "10.210000"),
                correct.replace("2.000000", "1.000000"),
                correct.replace("8.200000", "8.100000").replace("2.000000", "2.100000"),
                correct.replace(target, "another-bill"),
                correct.replace("$bill]", "$bill,$bill]"),
                correct.replace("$bill]", "]"),
                correct.replace("false", "true"),
                correct.replace("""{"id":""", """{"payment_id":"OTHER","id":"""),
                correct.replace("""{"id":""", """{"idempotency_key":"OTHER","id":"""),
                correct.replace("""{"id":""", """{"command_type":"expense","id":"""),
                correct.replace(""""amount_exact":"8.200000"""", """"amount_exact":"6.200000""""),
                correct.replace(""""target_type":"$type"""", """"target_type":"opening_trade_item""""),
                correct.replace(""""allocations":[$bill]""", """"allocations":null"""),
                correct.replace("""{"id":""", """{"success":false,"id":""")
            )
            for ((index, invalid) in broken.withIndex()) {
                val store = InMemoryMerchantCommandStore()
                var posts = 0
                var reads = 0
                var mode = "invalid"
                val repo = newRepo(object : ReadClientTransport {
                    override fun execute(request: TransportRequest): TransportResponse {
                        if (request.method == HttpMethod.POST) {
                            posts++
                            return TransportResponse(201, emptyMap(), invalid)
                        }
                        if (!request.path.endsWith("/receipts/status")) return TransportResponse(404, emptyMap(), "{}")
                        reads++
                        val key = request.queryParams.getValue("idempotency_key")
                        val proof = if (mode == "invalid") invalid else correct
                        val envelope = """{"status":"completed","command_type":"$form","idempotency_key":"$key","entity_type":"$entity","entity_public_id":"PAY-17","response_snapshot":$proof,"result":$proof}"""
                        val body = when (mode) {
                            "no-key" -> envelope.replace(""""idempotency_key":"$key",""", "")
                            "no-kind" -> envelope.replace(""""command_type":"$form",""", "")
                            "wrong-kind" -> envelope.replace(""""command_type":"$form"""", """"command_type":"expense"""")
                            "wrong-status" -> envelope.replace("completed", "failed")
                            "another-id" -> envelope.replace(""""entity_public_id":"PAY-17"""", """"entity_public_id":"PAY-67"""")
                            "different-results" -> envelope.replace(""""result":$proof""", """"result":{"id":"PAY-67"}""")
                            "forbidden" -> return TransportResponse(403, emptyMap(), """{"error":{"code":"FORBIDDEN","message":"permission denied"}}""")
                            else -> envelope
                        }
                        return TransportResponse(200, emptyMap(), body)
                    }
                }, commandStore = store)
                val operation = repo.getDraftOperationId(form)
                val bills = listOf(PaymentAllocationInput(type, target, BigDecimal("8.20")))
                suspend fun submit(): Result<*> = if (supplier)
                    repo.recordSupplierPayment(party, BigDecimal("10.20"), "", ownerSession, operation, cashAccountA.value, "2026-11-28", bills)
                else repo.recordCustomerPayment(party, BigDecimal("10.20"), "", operation, cashAccountA.value, "2026-11-28", bills)

                fun retained() {
                    assertEquals(1, posts)
                    assertEquals(operation, repo.getDraftOperationId(form))
                    assertTrue(repo.isDraftRecovering(form))
                    assertEquals(CommandStatus.UNKNOWN_ACK, store.findCommand(companyA.value, actorA.value, deviceA.value, "$prefix-$operation")?.status)
                }
                assertTrue("$form direct invalid $index", submit().isFailure)
                retained()
                // A restart can expose an invalid snapshot completed by a previous version.
                assertTrue(store.markCompleted(companyA.value, operation, invalid.toByteArray()))
                retained()
                assertEquals(0, reads)
                val lookups = if (index == 0) listOf("invalid", "no-key", "no-kind", "wrong-kind", "wrong-status", "another-id", "different-results", "forbidden")
                    else listOf("invalid")
                for (lookup in lookups) {
                    mode = lookup
                    val failure = submit()
                    assertTrue("$form lookup $index $lookup", failure.isFailure)
                    if (lookup == "forbidden") {
                        val message = com.example.viewmodel.paymentProblem(failure.exceptionOrNull()?.message.orEmpty(), com.example.model.AppLanguage.EN)
                        assertTrue(message, message.contains("verify", ignoreCase = true))
                        val arabic = com.example.viewmodel.paymentProblem(message, com.example.model.AppLanguage.AR)
                        assertTrue(arabic, arabic.contains("صلاحية التحقق"))
                    }
                    retained()
                }
                mode = "valid"
                submit().getOrThrow()
                assertEquals(1, posts)
                assertEquals(lookups.size + 1, reads)
                assertNotEquals(operation, repo.getDraftOperationId(form))
            }
        }
    }

    @Test
    fun malformedPresentExactFields_rejectPostAndRecovery_withoutRotatingEitherPaymentDraft() = runBlocking {
        for (supplier in listOf(false, true)) {
            for (field in listOf("amount_exact", "allocated_amount_exact", "unallocated_amount_exact", "allocation")) {
                val valid = exactPaymentSnapshotJson(
                    "01JCVPAYMALFORMED00000001", if (supplier) "supplier_id" else "customer_id",
                    if (supplier) supplierA.value else customerA.value,
                    if (supplier) "balance_owed" else "balance", if (supplier) "purchase" else "invoice",
                    if (supplier) targetPurA.value else targetInvA.value
                )
                val malformed = if (field == "allocation") valid.replace("\"amount_exact\": \"0.234567\"", "\"amount_exact\": \"invalid\"")
                    else valid.replace(Regex("\"$field\": \"[^\"]*\""), "\"$field\": \"invalid\"")
                val store = InMemoryMerchantCommandStore()
                var posts = 0
                val repo = newRepo(object : ReadClientTransport {
                    override fun execute(request: TransportRequest): TransportResponse {
                        val body = if (request.method == HttpMethod.POST) {
                            posts++
                            malformed
                        } else {
                            val key = request.queryParams["idempotency_key"]
                            """{"status":"FOUND","command_type":"${if (supplier) "supplier_payment" else "customer_payment"}","company_id":"${companyA.value}","idempotency_key":"$key","response_snapshot":$malformed}"""
                        }
                        return TransportResponse(200, mapOf("Content-Type" to "application/json"), body)
                    }
                }, baseCurrency = "USD", minorUnits = 6, commandStore = store)
                val form = if (supplier) "supplier_payment" else "customer_payment"
                val op = repo.getDraftOperationId(form)
                val links = listOf(PaymentAllocationInput(
                    if (supplier) "purchase" else "invoice", if (supplier) targetPurA.value else targetInvA.value, BigDecimal("0.234567")
                ))
                repeat(2) {
                    val result = if (supplier) repo.recordSupplierPayment(
                        supplierA.value, BigDecimal("1.234567"), "Malformed exact", ownerSession, op, cashAccountA.value, "2026-11-28", links
                    ) else repo.recordCustomerPayment(
                        customerA.value, BigDecimal("1.234567"), "Malformed exact", op, cashAccountA.value, "2026-11-28", links
                    )
                    assertTrue("$form/$field must fail before completion", result.isFailure)
                    assertEquals(op, repo.getDraftOperationId(form))
                    assertTrue(repo.isDraftRecovering(form))
                }
                assertEquals("Recovery must validate without a second POST", 1, posts)
            }
        }
    }

    private fun buildPaymentSnapshotWithExactRawTokens(
        id: String,
        supplier: Boolean,
        amountExactToken: String = "\"1.234567\"",
        allocatedExactToken: String = "\"0.234567\"",
        unallocatedExactToken: String = "\"1.000000\"",
        allocAmountExactToken: String = "\"0.234567\"",
        allocAllocatedExactToken: String = "\"0.234567\""
    ): String {
        val partyField = if (supplier) "supplier_id" else "customer_id"
        val partyId = if (supplier) supplierA.value else customerA.value
        val balanceField = if (supplier) "balance_owed" else "balance"
        val targetType = if (supplier) "purchase" else "invoice"
        val targetId = if (supplier) targetPurA.value else targetInvA.value
        return """
            {
              "id": "$id",
              "$partyField": "$partyId",
              "amount": "1.23",
              "amount_exact": $amountExactToken,
              "allocated_amount": "0.23",
              "allocated_amount_exact": $allocatedExactToken,
              "unallocated_amount": "1.00",
              "unallocated_amount_exact": $unallocatedExactToken,
              "is_advance": false,
              "posted_at": "2026-11-28",
              "currency": "USD",
              "$balanceField": "8.765433",
              "allocations": [
                {
                  "target_type": "$targetType",
                  "target_id": "$targetId",
                  "amount": "0.23",
                  "amount_exact": $allocAmountExactToken,
                  "allocated_amount": "0.23",
                  "allocated_amount_exact": $allocAllocatedExactToken
                }
              ]
            }
        """.trimIndent()
    }

    @Test
    fun malformedNullEmptyAndWrongTypeExactFields_rejectPostAndRecovery_thenHealSameKeyOnce() = runBlocking {
        val malformedTokens = listOf(
            "null" to "null",
            "empty" to "\"\"",
            "blank" to "\"   \"",
            "json_number" to "1.234567",
            "json_boolean" to "true",
            "json_object" to "{}",
            "json_array" to "[]"
        )
        val targetFields = listOf(
            "snapshot_amount_exact",
            "snapshot_allocated_amount_exact",
            "snapshot_unallocated_amount_exact",
            "alloc_amount_exact",
            "alloc_allocated_amount_exact"
        )

        for (supplier in listOf(false, true)) {
            for (field in targetFields) {
                for ((label, token) in malformedTokens) {
                    val malformed = buildPaymentSnapshotWithExactRawTokens(
                        id = "01JCVPAYMALFORMED00000002",
                        supplier = supplier,
                        amountExactToken = if (field == "snapshot_amount_exact") token else "\"1.234567\"",
                        allocatedExactToken = if (field == "snapshot_allocated_amount_exact") token else "\"0.234567\"",
                        unallocatedExactToken = if (field == "snapshot_unallocated_amount_exact") token else "\"1.000000\"",
                        allocAmountExactToken = if (field == "alloc_amount_exact") token else "\"0.234567\"",
                        allocAllocatedExactToken = if (field == "alloc_allocated_amount_exact") token else "\"0.234567\""
                    )
                    val valid = buildPaymentSnapshotWithExactRawTokens(
                        id = "01JCVPAYMALFORMED00000002",
                        supplier = supplier
                    )
                    var healStatus = false
                    var posts = 0
                    var statusLookups = 0
                    val store = InMemoryMerchantCommandStore()
                    val repo = newRepo(object : ReadClientTransport {
                        override fun execute(request: TransportRequest): TransportResponse {
                            return when {
                                request.method == HttpMethod.POST -> {
                                    posts++
                                    TransportResponse(201, mapOf("Content-Type" to "application/json"), malformed)
                                }
                                request.method == HttpMethod.GET && request.path.endsWith("/receipts/status") -> {
                                    statusLookups++
                                    val key = request.queryParams["idempotency_key"].orEmpty()
                                    val snap = if (healStatus) valid else malformed
                                    TransportResponse(
                                        200,
                                        mapOf("Content-Type" to "application/json"),
                                        """{"status":"FOUND","command_type":"${if (supplier) "supplier_payment" else "customer_payment"}","company_id":"${companyA.value}","idempotency_key":"$key","response_snapshot":$snap}"""
                                    )
                                }
                                else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                            }
                        }
                    }, baseCurrency = "USD", minorUnits = 6, commandStore = store)

                    if (supplier) {
                        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد أ", nameEn = "Sup A", balanceOwedExact = BigDecimal("10.00")))
                    } else {
                        seedCustomer(repo, Customer(id = customerA.value, nameAr = "زبون أ", nameEn = "Cust A", balanceExact = BigDecimal("10.00")))
                    }

                    val form = if (supplier) "supplier_payment" else "customer_payment"
                    val keyPrefix = if (supplier) "suppay" else "custpay"
                    val op = repo.getDraftOperationId(form)
                    val allocs = listOf(
                        PaymentAllocationInput(
                            if (supplier) "purchase" else "invoice",
                            if (supplier) targetPurA.value else targetInvA.value,
                            BigDecimal("0.234567")
                        )
                    )

                    suspend fun submit(): Result<*> = if (supplier) {
                        repo.recordSupplierPayment(
                            supplierA.value, BigDecimal("1.234567"), "Malformed $field=$label", ownerSession, op, cashAccountA.value, "2026-11-28", allocs
                        )
                    } else {
                        repo.recordCustomerPayment(
                            customerA.value, BigDecimal("1.234567"), "Malformed $field=$label", op, cashAccountA.value, "2026-11-28", allocs
                        )
                    }

                    // 1. Direct POST with malformed exact field fails before COMPLETED/rotation and retains UNKNOWN_ACK + key
                    val postRes = submit()
                    assertTrue("$form/$field/$label POST must fail", postRes.isFailure)
                    assertEquals(1, posts)
                    assertEquals(CommandStatus.UNKNOWN_ACK, store.findCommand(companyA.value, actorA.value, deviceA.value, "$keyPrefix-$op")?.status)
                    assertEquals(op, repo.getDraftOperationId(form))
                    assertTrue(repo.isDraftRecovering(form))

                    // 2. FOUND recovery with malformed exact field still fails without a second POST or rotation
                    val foundBadRes = submit()
                    assertTrue("$form/$field/$label FOUND must fail", foundBadRes.isFailure)
                    assertEquals(1, posts)
                    assertEquals(1, statusLookups)
                    assertEquals(CommandStatus.UNKNOWN_ACK, store.findCommand(companyA.value, actorA.value, deviceA.value, "$keyPrefix-$op")?.status)
                    assertEquals(op, repo.getDraftOperationId(form))
                    assertTrue(repo.isDraftRecovering(form))
                    if (supplier) {
                        assertTrue(repo.getSupplierPayments().isEmpty())
                        assertEquals(BigDecimal("10.00"), repo.getSuppliers().single().balanceOwedExact)
                    } else {
                        assertTrue(repo.getCustomerTransactions().isEmpty())
                        assertEquals(BigDecimal("10.00"), repo.getCustomers().single().balanceExact)
                    }

                    // 3. Once /receipts/status returns a valid canonical exact payload, the preserved key heals with still 1 POST and rotates once
                    healStatus = true
                    val healedRes = submit()
                    assertTrue("$form/$field/$label healed recovery must succeed: ${healedRes.exceptionOrNull()?.message}", healedRes.isSuccess)
                    assertEquals(1, posts)
                    assertEquals(2, statusLookups)
                    assertEquals(CommandStatus.COMPLETED, store.findCommand(companyA.value, actorA.value, deviceA.value, "$keyPrefix-$op")?.status)
                    assertFalse(repo.isDraftRecovering(form))
                    assertNotEquals(op, repo.getDraftOperationId(form))
                    if (supplier) {
                        val pay = repo.getSupplierPayments().single()
                        assertEquals(BigDecimal("1.234567"), pay.amountExact)
                        assertEquals(BigDecimal("0.234567"), pay.allocatedAmountExact)
                        assertEquals(BigDecimal("1.000000"), pay.unallocatedAmountExact)
                        assertEquals(BigDecimal("0.234567"), pay.allocations.single().allocatedAmountExact)
                    } else {
                        val tx = repo.getCustomerTransactions().single()
                        assertEquals(BigDecimal("1.234567"), tx.creditExact)
                        assertEquals(BigDecimal("0.234567"), tx.allocatedAmountExact)
                        assertEquals(BigDecimal("1.000000"), tx.unallocatedAmountExact)
                        assertEquals(BigDecimal("0.234567"), tx.allocations.single().allocatedAmountExact)
                    }
                }
            }
        }
    }

    @Test
    fun draftLookup_reopensMalformedCachedExactFields_withoutNetwork() = runBlocking {
        val malformedVariants = listOf(
            buildPaymentSnapshotWithExactRawTokens("01JCVPAYCACHEBAD00000001", supplier = false, amountExactToken = "null"),
            buildPaymentSnapshotWithExactRawTokens("01JCVPAYCACHEBAD00000002", supplier = false, allocatedExactToken = "\"\""),
            buildPaymentSnapshotWithExactRawTokens("01JCVPAYCACHEBAD00000003", supplier = false, unallocatedExactToken = "1.000000"),
            buildPaymentSnapshotWithExactRawTokens("01JCVPAYCACHEBAD00000004", supplier = false, allocAllocatedExactToken = "\"invalid\""),
            buildPaymentSnapshotWithExactRawTokens("01JCVPAYCACHEBAD00000005", supplier = false, allocAmountExactToken = "false")
        )
        for (supplier in listOf(false, true)) {
            for ((idx, rawSnapshot) in malformedVariants.withIndex()) {
                val malformed = if (supplier) {
                    rawSnapshot
                        .replace("\"customer_id\": \"${customerA.value}\"", "\"supplier_id\": \"${supplierA.value}\"")
                        .replace("\"balance\": \"8.765433\"", "\"balance_owed\": \"8.765433\"")
                        .replace("\"target_type\": \"invoice\"", "\"target_type\": \"purchase\"")
                        .replace("\"target_id\": \"${targetInvA.value}\"", "\"target_id\": \"${targetPurA.value}\"")
                } else rawSnapshot

                val posts = AtomicInteger(0)
                val statusCalls = AtomicInteger(0)
                val store = InMemoryMerchantCommandStore()
                val repo = newRepo(object : ReadClientTransport {
                    override fun execute(request: TransportRequest): TransportResponse {
                        return if (request.method == HttpMethod.POST) {
                            posts.incrementAndGet()
                            TransportResponse(500, emptyMap(), """{"message":"timeout"}""")
                        } else {
                            statusCalls.incrementAndGet()
                            TransportResponse(503, emptyMap(), """{"message":"unavailable"}""")
                        }
                    }
                }, baseCurrency = "USD", minorUnits = 6, commandStore = store)

                if (supplier) {
                    seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد أ", nameEn = "Sup A", balanceOwedExact = BigDecimal("10.00")))
                } else {
                    seedCustomer(repo, Customer(id = customerA.value, nameAr = "زبون أ", nameEn = "Cust A", balanceExact = BigDecimal("10.00")))
                }

                val form = if (supplier) "supplier_payment" else "customer_payment"
                val op = repo.getDraftOperationId(form)
                val allocs = listOf(
                    PaymentAllocationInput(
                        if (supplier) "purchase" else "invoice",
                        if (supplier) targetPurA.value else targetInvA.value,
                        BigDecimal("0.234567")
                    )
                )

                suspend fun invokePayment(): Result<*> = if (supplier) {
                    repo.recordSupplierPayment(
                        supplierA.value, BigDecimal("1.234567"), "Cached replay $idx", ownerSession, op, cashAccountA.value, "2026-11-28", allocs
                    )
                } else {
                    repo.recordCustomerPayment(
                        customerA.value, BigDecimal("1.234567"), "Cached replay $idx", op, cashAccountA.value, "2026-11-28", allocs
                    )
                }

                // Record real canonical command payload via repository admission (UNKNOWN_ACK), then simulate a pre-fix cached COMPLETED snapshot
                assertTrue(invokePayment().isFailure)
                assertTrue(store.markCompleted(companyA.value, op, malformed.toByteArray(StandardCharsets.UTF_8)))
                posts.set(0)
                statusCalls.set(0)

                assertEquals(op, repo.getDraftOperationId(form))
                val recovered = repo.getActiveDraftRecord(form)!!
                assertEquals(CommandStatus.UNKNOWN_ACK, recovered.status)
                assertTrue(recovered.errorMessage?.contains("Invalid canonical payment field") == true)
                assertEquals("Draft lookup must not issue POST", 0, posts.get())
                assertEquals("Draft lookup must not issue receipt status probe", 0, statusCalls.get())
                if (supplier) {
                    assertTrue(repo.getSupplierPayments().isEmpty())
                    assertEquals(BigDecimal("10.00"), repo.getSuppliers().single().balanceOwedExact)
                } else {
                    assertTrue(repo.getCustomerTransactions().isEmpty())
                    assertEquals(BigDecimal("10.00"), repo.getCustomers().single().balanceExact)
                }
            }

            // Valid cached COMPLETED replay with exact fields continues to succeed with 0 network calls
            val validPosts = AtomicInteger(0)
            val validStatusCalls = AtomicInteger(0)
            val validSnapshot = buildPaymentSnapshotWithExactRawTokens("01JCVPAYCACHEOK000000001", supplier = supplier)
            val validStore = InMemoryMerchantCommandStore()
            val validRepo = newRepo(object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    return if (request.method == HttpMethod.POST) {
                        validPosts.incrementAndGet()
                        TransportResponse(201, mapOf("Content-Type" to "application/json"), validSnapshot)
                    } else {
                        validStatusCalls.incrementAndGet()
                        TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                    }
                }
            }, baseCurrency = "USD", minorUnits = 6, commandStore = validStore)
            val validForm = if (supplier) "supplier_payment" else "customer_payment"
            val validOp = validRepo.getDraftOperationId(validForm)
            val validAllocs = listOf(
                PaymentAllocationInput(
                    if (supplier) "purchase" else "invoice",
                    if (supplier) targetPurA.value else targetInvA.value,
                    BigDecimal("0.234567")
                )
            )
            suspend fun invokeValid(): Result<*> = if (supplier) {
                validRepo.recordSupplierPayment(
                    supplierA.value, BigDecimal("1.234567"), "Valid cached replay", ownerSession, validOp, cashAccountA.value, "2026-11-28", validAllocs
                )
            } else {
                validRepo.recordCustomerPayment(
                    customerA.value, BigDecimal("1.234567"), "Valid cached replay", validOp, cashAccountA.value, "2026-11-28", validAllocs
                )
            }
            assertTrue(invokeValid().isSuccess)
            assertEquals(1, validPosts.get())
            val newer = BigDecimal("7.125673")
            if (supplier) {
                seedSupplier(validRepo, Supplier(supplierA.value, "مورد", "Supplier", balanceOwedExact = newer))
            } else {
                seedCustomer(validRepo, Customer(customerA.value, "زبون", "Customer", balanceExact = newer))
            }
            assertTrue(invokeValid().isSuccess)
            assertEquals(newer, if (supplier) validRepo.getSuppliers().single().balanceOwedExact
                else validRepo.getCustomers().single().balanceExact)
            assertEquals("Valid cached COMPLETED replay must execute 0 extra POSTs", 1, validPosts.get())
            assertEquals(0, validStatusCalls.get())
        }
    }

    @Test
    fun supplierPayment_omittedExactCompatFallback_acceptsDisplayFieldsBothDirectAndRecovery() = runBlocking {
        val compatPayload = """{"currency":"ILS","id":"01JCVSUPCOMPAT001","supplier_id":"${supplierA.value}","amount":"1.23","allocated_amount":"0.23","unallocated_amount":"1.00","balance_owed":"8.77","is_advance":false,"allocations":[{"target_type":"purchase","target_id":"${targetPurA.value}","allocated_amount":"0.23"}]}"""
        var directPosts = 0
        val directRepo = newRepo(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return if (request.method == HttpMethod.POST) {
                    directPosts++
                    TransportResponse(201, mapOf("Content-Type" to "application/json"), compatPayload)
                } else {
                    TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        })
        val allocs = listOf(PaymentAllocationInput("purchase", targetPurA.value, BigDecimal("0.23")))
        val directPay = directRepo.recordSupplierPayment(
            supplierA.value, BigDecimal("1.23"), "sup compat direct", ownerSession, directRepo.getDraftOperationId("supplier_payment"), cashAccountA.value, "2026-11-28", allocs
        ).getOrThrow()
        assertEquals(1, directPosts)
        assertEquals(BigDecimal("1.23"), directPay.amountExact)
        assertEquals(BigDecimal("0.23"), directPay.allocatedAmountExact)
        assertEquals(BigDecimal("1.00"), directPay.unallocatedAmountExact)
        assertEquals(BigDecimal("0.23"), directPay.allocations.single().allocatedAmountExact)

        var recPosts = 0
        var recStatusCalls = 0
        var balanceReads = 0
        val recRepo = newRepo(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return if (request.method == HttpMethod.POST) {
                    recPosts++
                    TransportResponse(500, emptyMap(), """{"message":"timeout"}""")
                } else if (request.path.endsWith("/suppliers/${supplierA.value}")) {
                    balanceReads++
                    TransportResponse(200, emptyMap(), """{"currency":"ILS","id":"${supplierA.value}","balance_owed":"5.27","advances":"0.02"}""")
                } else {
                    recStatusCalls++
                    if (recStatusCalls == 1) {
                        TransportResponse(503, emptyMap(), """{"message":"unavailable"}""")
                    } else {
                        val key = request.queryParams["idempotency_key"].orEmpty()
                        TransportResponse(200, mapOf("Content-Type" to "application/json"), """{"status":"FOUND","command_type":"supplier_payment","company_id":"${companyA.value}","idempotency_key":"$key","response_snapshot":$compatPayload}""")
                    }
                }
            }
        })
        val op = recRepo.getDraftOperationId("supplier_payment")
        assertTrue(recRepo.recordSupplierPayment(supplierA.value, BigDecimal("1.23"), "sup compat rec", ownerSession, op, cashAccountA.value, "2026-11-28", allocs).isFailure)
        val recPay = recRepo.recordSupplierPayment(supplierA.value, BigDecimal("1.23"), "sup compat rec", ownerSession, op, cashAccountA.value, "2026-11-28", allocs).getOrThrow()
        assertEquals(1, recPosts)
        assertEquals(2, recStatusCalls)
        assertEquals(1, balanceReads)
        assertEquals(BigDecimal("5.25"), recPay.refreshedBalance?.net)
        assertEquals(BigDecimal("1.23"), recPay.amountExact)
        assertEquals(BigDecimal("0.23"), recPay.allocatedAmountExact)
        assertEquals(BigDecimal("1.00"), recPay.unallocatedAmountExact)
        assertEquals(BigDecimal("0.23"), recPay.allocations.single().allocatedAmountExact)
    }

    @Test
    fun customerAndSupplierPayment_preferExactFieldsUnscaled_overDisplayFields_bothDirectAndDurableReplay_withCompatFallback() = runBlocking {
        val customerSnapshot = exactPaymentSnapshotJson(
            id = "01JCVPAYCUSTEXACT00000001",
            partyField = "customer_id",
            partyId = customerA.value,
            balanceField = "balance",
            targetType = "invoice",
            targetId = targetInvA.value
        )
        val supplierSnapshot = exactPaymentSnapshotJson(
            id = "01JCVPAYSUPEXACT000000001",
            partyField = "supplier_id",
            partyId = supplierA.value,
            balanceField = "balance_owed",
            targetType = "purchase",
            targetId = targetPurA.value
        )

        // 1A. Direct POST responses with display 1.23 + exact 1.234567 (synthetic six-place currency policy)
        val directTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") ->
                        TransportResponse(201, mapOf("Content-Type" to "application/json"), customerSnapshot)
                    request.method == HttpMethod.POST && request.path.endsWith("/suppliers/${supplierA.value}/payments") ->
                        TransportResponse(201, mapOf("Content-Type" to "application/json"), supplierSnapshot)
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val directRepo = newRepo(directTransport, baseCurrency = "USD", minorUnits = 6)
        seedCustomer(directRepo, Customer(id = customerA.value, nameAr = "زبون أ", nameEn = "Cust A", balanceExact = BigDecimal("10.00")))
        seedSupplier(directRepo, Supplier(id = supplierA.value, nameAr = "مورد أ", nameEn = "Sup A", balanceOwedExact = BigDecimal("10.00")))

        val custAllocInput = listOf(PaymentAllocationInput("invoice", targetInvA.value, BigDecimal("0.234567")))
        val custRes = directRepo.recordCustomerPayment(
            customerId = customerA.value,
            amount = BigDecimal("1.234567"),
            note = "exact witness",
            paymentId = "op-cust-direct-exact",
            cashAccountId = cashAccountA.value,
            paymentDate = "2026-11-28",
            allocations = custAllocInput
        )
        assertTrue(custRes.isSuccess)
        val custTx = custRes.getOrThrow()
        assertEquals(BigDecimal("1.234567"), custTx.creditExact)
        assertEquals(BigDecimal("0.234567"), custTx.allocatedAmountExact)
        assertEquals(BigDecimal("1.000000"), custTx.unallocatedAmountExact)
        assertEquals(1, custTx.allocations.size)
        assertEquals(BigDecimal("0.234567"), custTx.allocations[0].amountExact)
        assertEquals(BigDecimal("0.234567"), custTx.allocations[0].allocatedAmountExact)

        val supAllocInput = listOf(PaymentAllocationInput("purchase", targetPurA.value, BigDecimal("0.234567")))
        val supRes = directRepo.recordSupplierPayment(
            supplierId = supplierA.value,
            amount = BigDecimal("1.234567"),
            note = "exact witness",
            operator = ownerSession,
            paymentId = "op-sup-direct-exact",
            cashAccountId = cashAccountA.value,
            paymentDate = "2026-11-28",
            allocations = supAllocInput
        )
        assertTrue(supRes.isSuccess)
        val supPay = supRes.getOrThrow()
        assertEquals(BigDecimal("1.234567"), supPay.amountExact)
        assertEquals(BigDecimal("0.234567"), supPay.allocatedAmountExact)
        assertEquals(BigDecimal("1.000000"), supPay.unallocatedAmountExact)
        assertEquals(1, supPay.allocations.size)
        assertEquals(BigDecimal("0.234567"), supPay.allocations[0].amountExact)
        assertEquals(BigDecimal("0.234567"), supPay.allocations[0].allocatedAmountExact)

        // 1B. Durable replay via GET /receipts/status after UNKNOWN_ACK on initial POST
        val custPostCalls = AtomicInteger(0)
        val custStatusCalls = AtomicInteger(0)
        val replayTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") -> {
                        custPostCalls.incrementAndGet()
                        TransportResponse(500, emptyMap(), """{"message":"timeout"}""")
                    }
                    request.method == HttpMethod.GET && request.path.endsWith("/receipts/status") -> {
                        if (custStatusCalls.incrementAndGet() == 1) {
                            TransportResponse(503, emptyMap(), """{"message":"gateway unavailable"}""")
                        } else {
                            val key = request.queryParams["idempotency_key"].orEmpty()
                            TransportResponse(
                                200,
                                mapOf("Content-Type" to "application/json"),
                                """{"status":"FOUND","command_type":"customer_payment","company_id":"${companyA.value}","idempotency_key":"$key","response_snapshot":$customerSnapshot}"""
                            )
                        }
                    }
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val replayRepo = newRepo(replayTransport, baseCurrency = "USD", minorUnits = 6)
        seedCustomer(replayRepo, Customer(id = customerA.value, nameAr = "زبون أ", nameEn = "Cust A", balanceExact = BigDecimal("10.00")))

        assertTrue(
            replayRepo.recordCustomerPayment(
                customerA.value, BigDecimal("1.234567"), "replay", "op-cust-replay-1", cashAccountA.value, "2026-11-28", custAllocInput
            ).isFailure
        )
        val custReplayed = replayRepo.recordCustomerPayment(
            customerA.value, BigDecimal("1.234567"), "replay", "op-cust-replay-1", cashAccountA.value, "2026-11-28", custAllocInput
        )
        assertTrue(custReplayed.isSuccess)
        assertEquals(1, custPostCalls.get())
        val replayedCustTx = custReplayed.getOrThrow()
        assertEquals(BigDecimal("1.234567"), replayedCustTx.creditExact)
        assertEquals(BigDecimal("0.234567"), replayedCustTx.allocatedAmountExact)
        assertEquals(BigDecimal("1.000000"), replayedCustTx.unallocatedAmountExact)
        assertEquals(BigDecimal("0.234567"), replayedCustTx.allocations.single().allocatedAmountExact)

        val supPostCalls = AtomicInteger(0)
        val supStatusCalls = AtomicInteger(0)
        val supReplayTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/suppliers/${supplierA.value}/payments") -> {
                        supPostCalls.incrementAndGet()
                        TransportResponse(500, emptyMap(), """{"message":"timeout"}""")
                    }
                    request.method == HttpMethod.GET && request.path.endsWith("/receipts/status") -> {
                        if (supStatusCalls.incrementAndGet() == 1) {
                            TransportResponse(503, emptyMap(), """{"message":"gateway unavailable"}""")
                        } else {
                            val key = request.queryParams["idempotency_key"].orEmpty()
                            TransportResponse(
                                200,
                                mapOf("Content-Type" to "application/json"),
                                """{"status":"FOUND","command_type":"supplier_payment","company_id":"${companyA.value}","idempotency_key":"$key","response_snapshot":$supplierSnapshot}"""
                            )
                        }
                    }
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val supReplayRepo = newRepo(supReplayTransport, baseCurrency = "USD", minorUnits = 6)
        seedSupplier(supReplayRepo, Supplier(id = supplierA.value, nameAr = "مورد أ", nameEn = "Sup A", balanceOwedExact = BigDecimal("10.00")))
        assertTrue(
            supReplayRepo.recordSupplierPayment(
                supplierA.value, BigDecimal("1.234567"), "replay", ownerSession, "op-sup-replay-1", cashAccountA.value, "2026-11-28", supAllocInput
            ).isFailure
        )
        val supReplayed = supReplayRepo.recordSupplierPayment(
            supplierA.value, BigDecimal("1.234567"), "replay", ownerSession, "op-sup-replay-1", cashAccountA.value, "2026-11-28", supAllocInput
        )
        assertTrue(supReplayed.isSuccess)
        assertEquals(1, supPostCalls.get())
        val replayedSup = supReplayed.getOrThrow()
        assertEquals(BigDecimal("1.234567"), replayedSup.amountExact)
        assertEquals(BigDecimal("0.234567"), replayedSup.allocatedAmountExact)
        assertEquals(BigDecimal("1.000000"), replayedSup.unallocatedAmountExact)
        assertEquals(BigDecimal("0.234567"), replayedSup.allocations.single().allocatedAmountExact)

        // 1C. Display-only compat fallback when *_exact fields are omitted
        val compatTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") ->
                        TransportResponse(
                            201,
                            mapOf("Content-Type" to "application/json"),
                            """{"customer_id":"${customerA.value}","currency":"ILS","id":"01JCVPAYCOMPAT001","amount":"1.23","allocated_amount":"0.23","unallocated_amount":"1.00","balance":"8.77","allocations":[{"target_type":"invoice","target_id":"${targetInvA.value}","allocated_amount":"0.23"}]}"""
                        )
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val compatRepo = newRepo(compatTransport, baseCurrency = "ILS", minorUnits = 2)
        seedCustomer(compatRepo, Customer(id = customerA.value, nameAr = "زبون", nameEn = "Cust", balanceExact = BigDecimal("10.00")))
        val compatTx = compatRepo.recordCustomerPayment(
            customerA.value, BigDecimal("1.23"), "compat", "op-compat", cashAccountA.value, "2026-11-28", listOf(PaymentAllocationInput("invoice", targetInvA.value, BigDecimal("0.23")))
        ).getOrThrow()
        assertEquals(BigDecimal("1.23"), compatTx.creditExact)
        assertEquals(BigDecimal("0.23"), compatTx.allocatedAmountExact)
        assertEquals(BigDecimal("1.00"), compatTx.unallocatedAmountExact)
        assertEquals(BigDecimal("0.23"), compatTx.allocations.single().allocatedAmountExact)
    }

    @Test
    fun customerRefresh_balanceNullOnLatestRevision_publishesNullNeverCachedMinusPayment_andPreservesOutOfOrderGuard() = runBlocking {
        // Case A: cached 100.00, pay 20.00, POST omits balance and follow-up GET returns 200 {"balance": null} -> MUST publish null (NEVER 80.00!)
        val nullRefreshTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") ->
                        TransportResponse(
                            201,
                            mapOf("Content-Type" to "application/json"),
                            """{"customer_id":"${customerA.value}","currency":"ILS","id":"01JCVCUSTNULL01","amount":"20.00","balance":null,"posted_at":"2026-11-28"}"""
                        )
                    request.method == HttpMethod.GET && request.path.endsWith("/customers/${customerA.value}") ->
                        TransportResponse(
                            200,
                            mapOf("Content-Type" to "application/json"),
                            """{"currency":"ILS","id":"${customerA.value}","name_ar":"زبون","name_en":"Customer","balance":null,"credit_limit":"500.00"}"""
                        )
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val repoNullAfterPay = newRepo(nullRefreshTransport)
        seedCustomer(repoNullAfterPay, Customer(id = customerA.value, nameAr = "زبون", nameEn = "Customer", balanceExact = BigDecimal("100.00")))
        val tx = repoNullAfterPay.recordCustomerPayment(
            customerA.value, BigDecimal("20.00"), "pay 20", "op-null-after-pay", cashAccountA.value, "2026-11-28"
        ).getOrThrow()
        assertNull("Successful customer refresh returning balance:null must publish null runningBalanceExact, never 100-20=80", tx.runningBalanceExact)
        assertNull(
            "Cached 100 - 20 = 80 must NEVER be published when server refresh returned balance:null",
            repoNullAfterPay.getCustomers().first { it.id == customerA.value }.balanceExact
        )

        // Case B: getCustomerDetail directly returns 200 {"balance": null} on LATEST revision -> clears cached 100.00 to null
        seedCustomer(repoNullAfterPay, Customer(id = customerA.value, nameAr = "زبون", nameEn = "Customer", balanceExact = BigDecimal("100.00")))
        val detail = repoNullAfterPay.getCustomerDetail(customerA.value).getOrThrow()
        assertNull("getCustomerDetail returning balance:null must publish null", detail.balanceExact)
        assertNull("Flow cache must be null after getCustomerDetail balance:null", repoNullAfterPay.getCustomers().first { it.id == customerA.value }.balanceExact)

        // Case C: follow-up GET failure (500) clears cached 100.00 to null
        val failRefreshTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") ->
                        TransportResponse(201, emptyMap(), """{"customer_id":"${customerA.value}","currency":"ILS","id":"01JCVCUSTFAIL01","amount":"20.00","posted_at":"2026-11-28"}""")
                    request.method == HttpMethod.GET && request.path.endsWith("/customers/${customerA.value}") ->
                        TransportResponse(500, emptyMap(), """{"message":"Server error"}""")
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val repoFail = newRepo(failRefreshTransport)
        seedCustomer(repoFail, Customer(id = customerA.value, nameAr = "زبون", nameEn = "Customer", balanceExact = BigDecimal("100.00")))
        val failTx = repoFail.recordCustomerPayment(
            customerA.value, BigDecimal("20.00"), "pay fail refresh", "op-cust-fail-refresh", cashAccountA.value, "2026-11-28"
        ).getOrThrow()
        assertNull(failTx.runningBalanceExact)
        assertNull(repoFail.getCustomers().first { it.id == customerA.value }.balanceExact)

        // Case D: Out-of-order guard: slow getCustomerDetail returning balance:null after newer payment published 70.00 MUST NOT clear 70.00
        val getStarted = CountDownLatch(1)
        val payCommitted = CountDownLatch(1)
        val oooTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.GET && request.path.endsWith("/customers/${customerA.value}") -> {
                        getStarted.countDown()
                        payCommitted.await(5, TimeUnit.SECONDS)
                        TransportResponse(200, mapOf("Content-Type" to "application/json"), """{"currency":"ILS","id":"${customerA.value}","name_ar":"زبون","balance":null}""")
                    }
                    request.method == HttpMethod.POST && request.path.endsWith("/customers/${customerA.value}/payments") -> {
                        getStarted.await(5, TimeUnit.SECONDS)
                        TransportResponse(201, mapOf("Content-Type" to "application/json"), """{"customer_id":"${customerA.value}","currency":"ILS","id":"01JCVOOOCUST01","amount":"30.00","balance":"70.00","posted_at":"2026-11-28"}""")
                    }
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val oooRepo = newRepo(oooTransport)
        seedCustomer(oooRepo, Customer(id = customerA.value, nameAr = "زبون", nameEn = "Customer", balanceExact = BigDecimal("100.00")))
        val getJob = launch(Dispatchers.IO) { oooRepo.getCustomerDetail(customerA.value) }
        assertTrue(getStarted.await(5, TimeUnit.SECONDS))
        val payResult = oooRepo.recordCustomerPayment(
            customerA.value, BigDecimal("30.00"), "newer pay", "op-ooo-pay", cashAccountA.value, "2026-11-28"
        )
        assertTrue(payResult.isSuccess)
        payCommitted.countDown()
        getJob.join()
        assertEquals(
            "Out-of-order stale GET with balance:null must NOT overwrite newer committed balance 70.00",
            BigDecimal("70.00"),
            oooRepo.getCustomers().first { it.id == customerA.value }.balanceExact
        )
    }

    @Test
    fun supplierRefresh_bothNullAndPartialNullClearCounterpart_failureAndOutOfOrderRespected() = runBlocking {
        // Test via getSupplierDetail AND recordSupplierPayment for:
        // 1. Both null -> publishes both null
        // 2. Partial known owed + unknown advances -> clears advancesExact to null
        // 3. Partial unknown owed + known advances -> clears balanceOwedExact to null
        // 4. Refresh failure -> clears both to null
        // 5. Out-of-order delayed GET returning (null, null) after newer payment committed (400.00, 10.00) -> keeps (400.00, 10.00)

        var nextOwedJson = "null"
        var nextAdvJson = "null"
        var getStatus = 200
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.POST && request.path.endsWith("/suppliers/${supplierA.value}/payments") ->
                        TransportResponse(
                            201,
                            mapOf("Content-Type" to "application/json"),
                            """{"supplier_id":"${supplierA.value}","currency":"ILS","id":"01JCVSUPREFRESH${System.nanoTime()}","amount":"25.00","posted_at":"2026-11-28"}"""
                        )
                    request.method == HttpMethod.GET && request.path.endsWith("/suppliers/${supplierA.value}") ->
                        if (getStatus != 200) {
                            TransportResponse(getStatus, emptyMap(), """{"message":"Server error"}""")
                        } else {
                            TransportResponse(
                                200,
                                mapOf("Content-Type" to "application/json"),
                                """{"currency":"ILS","id":"${supplierA.value}","name_ar":"مورد","balance_owed":$nextOwedJson,"owed":$nextOwedJson,"advances":$nextAdvJson}"""
                            )
                        }
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val repo = newRepo(transport)

        // 1. Both null on getSupplierDetail
        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("200.00"), advancesExact = BigDecimal("50.00")))
        nextOwedJson = "null"
        nextAdvJson = "null"
        val detBothNull = repo.getSupplierDetail(supplierA.value).getOrThrow()
        assertNull(detBothNull.balanceOwedExact)
        assertNull(detBothNull.advancesExact)

        // 2. Partial known owed + null advances -> must CLEAR cached advancesExact
        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("200.00"), advancesExact = BigDecimal("50.00")))
        nextOwedJson = """"120.00""""
        nextAdvJson = "null"
        val detPartialOwed = repo.getSupplierDetail(supplierA.value).getOrThrow()
        assertEquals(BigDecimal("120.00"), detPartialOwed.balanceOwedExact)
        assertNull("Unknown advances must clear cached 50.00", detPartialOwed.advancesExact)

        // 3. Partial null owed + known advances -> must CLEAR cached balanceOwedExact
        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("200.00"), advancesExact = BigDecimal("50.00")))
        nextOwedJson = "null"
        nextAdvJson = """"75.00""""
        val detPartialAdv = repo.getSupplierDetail(supplierA.value).getOrThrow()
        assertNull("Unknown owed must clear cached 200.00", detPartialAdv.balanceOwedExact)
        assertEquals(BigDecimal("75.00"), detPartialAdv.advancesExact)

        // 4. recordSupplierPayment follow-up: both null
        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("200.00"), advancesExact = BigDecimal("50.00")))
        nextOwedJson = "null"
        nextAdvJson = "null"
        repo.recordSupplierPayment(
            supplierA.value, BigDecimal("25.00"), "both null", ownerSession, "op-sup-both-null", cashAccountA.value, "2026-11-28"
        ).getOrThrow()
        val supAfterBothNull = repo.getSuppliers().first { it.id == supplierA.value }
        assertNull(supAfterBothNull.balanceOwedExact)
        assertNull(supAfterBothNull.advancesExact)

        // 5. recordSupplierPayment follow-up: partial known owed + null advances -> clears advancesExact
        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("200.00"), advancesExact = BigDecimal("50.00")))
        nextOwedJson = """"175.00""""
        nextAdvJson = "null"
        repo.recordSupplierPayment(
            supplierA.value, BigDecimal("25.00"), "partial", ownerSession, "op-sup-partial-null", cashAccountA.value, "2026-11-28"
        ).getOrThrow()
        val supAfterPartial = repo.getSuppliers().first { it.id == supplierA.value }
        assertEquals(BigDecimal("175.00"), supAfterPartial.balanceOwedExact)
        assertNull(supAfterPartial.advancesExact)

        // 6. recordSupplierPayment follow-up: failure (500) -> clears both to null
        seedSupplier(repo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("200.00"), advancesExact = BigDecimal("50.00")))
        getStatus = 500
        repo.recordSupplierPayment(
            supplierA.value, BigDecimal("25.00"), "fail refresh", ownerSession, "op-sup-fail-refresh", cashAccountA.value, "2026-11-28"
        ).getOrThrow()
        val supAfterFail = repo.getSuppliers().first { it.id == supplierA.value }
        assertNull(supAfterFail.balanceOwedExact)
        assertNull(supAfterFail.advancesExact)

        // 7. Out-of-order delayed getSupplierDetail must not overwrite newer committed payment state
        val getStarted = CountDownLatch(1)
        val payCommitted = CountDownLatch(1)
        val oooTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                return when {
                    request.method == HttpMethod.GET && request.path.endsWith("/suppliers/${supplierA.value}") -> {
                        getStarted.countDown()
                        payCommitted.await(5, TimeUnit.SECONDS)
                        TransportResponse(200, mapOf("Content-Type" to "application/json"), """{"currency":"ILS","id":"${supplierA.value}","name_ar":"مورد","balance_owed":null,"advances":null}""")
                    }
                    request.method == HttpMethod.POST && request.path.endsWith("/suppliers/${supplierA.value}/payments") -> {
                        getStarted.await(5, TimeUnit.SECONDS)
                        TransportResponse(201, mapOf("Content-Type" to "application/json"), """{"supplier_id":"${supplierA.value}","currency":"ILS","id":"01JCVOOOSUP01","amount":"100.00","balance_owed":"400.00","advances":"10.00","posted_at":"2026-11-28"}""")
                    }
                    else -> TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
                }
            }
        }
        val oooRepo = newRepo(oooTransport)
        seedSupplier(oooRepo, Supplier(id = supplierA.value, nameAr = "مورد", nameEn = "Sup", balanceOwedExact = BigDecimal("500.00"), advancesExact = BigDecimal("0.00")))
        val getJob = launch(Dispatchers.IO) { oooRepo.getSupplierDetail(supplierA.value) }
        assertTrue(getStarted.await(5, TimeUnit.SECONDS))
        assertTrue(
            oooRepo.recordSupplierPayment(
                supplierA.value, BigDecimal("100.00"), "newer sup pay", ownerSession, "op-ooo-sup", cashAccountA.value, "2026-11-28"
            ).isSuccess
        )
        payCommitted.countDown()
        getJob.join()
        val finalSup = oooRepo.getSuppliers().first { it.id == supplierA.value }
        assertEquals(BigDecimal("400.00"), finalSup.balanceOwedExact)
        assertEquals(BigDecimal("10.00"), finalSup.advancesExact)
    }

    @Test
    fun formatCustomerStatementText_sharesAllCurrenciesAllEntriesOverTen_2dpDisplay_andHonestFallbackWhenMismatched() = runBlocking {
        val repo = newRepo(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse =
                TransportResponse(404, emptyMap(), """{"error":{"code":"NOT_FOUND","message":"Not found"}}""")
        }, baseCurrency = "JOD", minorUnits = 3, permissions = fullPermissions + "sales.statement.view")
        val vm = TraderViewModel(repo)
        val stateField = TraderViewModel::class.java.getDeclaredField("_uiState")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.example.viewmodel.TraderUiState>

        val jodEntries = (1..12).map { i ->
            CustomerStatementEntry(
                date = "2026-11-${String.format(java.util.Locale.US, "%02d", i)}",
                type = "sale",
                number = "INV-JOD-${1000 + i}",
                reference = null,
                description = "Item $i",
                debit = BigDecimal("10.000"),
                credit = BigDecimal.ZERO,
                balance = BigDecimal("${10 * i}.000")
            )
        }
        val usdEntries = (1..3).map { i ->
            CustomerStatementEntry(
                date = "2026-11-${String.format(java.util.Locale.US, "%02d", 12 + i)}",
                type = "sale",
                number = "INV-USD-${2000 + i}",
                reference = null,
                description = "USD Entry $i",
                debit = if (i == 1) BigDecimal("0.001") else BigDecimal("50.00"),
                credit = BigDecimal.ZERO,
                balance = BigDecimal("${50 * i}.001")
            )
        }
        val multiCurrencyStatement = LiveCustomerStatement(
            customerId = customerA.value,
            customerName = "Multi Currency Customer",
            fromDate = "2026-11-01",
            toDate = "2026-11-28",
            currencies = mapOf(
                "JOD" to CustomerStatementCurrencySummary(
                    currency = "JOD",
                    openingBalance = BigDecimal("0.000"),
                    closingBalance = BigDecimal("1234.567"),
                    totalDebits = BigDecimal("1234.567"),
                    totalCredits = BigDecimal.ZERO,
                    entries = jodEntries,
                    aging = CustomerStatementAging(BigDecimal("1234.567"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("1234.567"))
                ),
                "USD" to CustomerStatementCurrencySummary(
                    currency = "USD",
                    openingBalance = BigDecimal.ZERO,
                    closingBalance = BigDecimal("0.001"),
                    totalDebits = BigDecimal("100.001"),
                    totalCredits = BigDecimal("100.000"),
                    entries = usdEntries,
                    aging = CustomerStatementAging(BigDecimal("0.001"), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("0.001"))
                )
            )
        )

        val custA = Customer(id = customerA.value, nameAr = "زبون متعدد العملات", nameEn = "Multi Currency", phone = "0790000111", balanceExact = null, creditLimitExact = BigDecimal("500.00"))
        val custB = Customer(id = customerB.value, nameAr = "زبون آخر", nameEn = "Other Cust", phone = "0790000222", balanceExact = null, creditLimitExact = null)

        stateFlow.value = stateFlow.value.copy(
            language = AppLanguage.EN,
            currentSession = ownerSession.copy(permissions = fullPermissions + "sales.statement.view"),
            selectedCustomerStatement = multiCurrencyStatement
        )

        val sharedForA = vm.formatCustomerStatementText(custA)
        // Both currencies present with 2dp human formatting + sub-cent < 0.01 USD (no raw 1234.567 / 0.001 / ₪)
        assertTrue("Expected JOD section with 2dp 1,234.57 JOD:\n$sharedForA", sharedForA.contains("1,234.57 JOD"))
        assertTrue("Expected USD section with < 0.01 USD:\n$sharedForA", sharedForA.contains("< 0.01 USD"))
        assertFalse("Must NOT leak raw >2dp 1234.567 in human statement:\n$sharedForA", sharedForA.contains("1234.567"))
        assertFalse("Must NOT hardcode ILS symbol ₪:\n$sharedForA", sharedForA.contains("₪"))
        // All 12 JOD rows AND all 3 USD rows present (not capped at 10!)
        assertTrue("Expected first JOD entry #1001:\n$sharedForA", sharedForA.contains("INV-JOD-1001"))
        assertTrue("Expected entry #11 (#1011) past 10-row limit:\n$sharedForA", sharedForA.contains("INV-JOD-1011"))
        assertTrue("Expected entry #12 (#1012) past 10-row limit:\n$sharedForA", sharedForA.contains("INV-JOD-1012"))
        assertTrue("Expected all USD entries including INV-USD-2003:\n$sharedForA", sharedForA.contains("INV-USD-2003"))

        // Mismatched statement (selectedCustomerStatement belongs to customerA while formatting customerB)
        val sharedForB = vm.formatCustomerStatementText(custB)
        assertFalse("Mismatched statement for A must NOT leak into B's shared text:\n$sharedForB", sharedForB.contains("INV-JOD-1001"))
        assertFalse("Mismatched statement balances for A must NOT leak into B:\n$sharedForB", sharedForB.contains("1,234.57 JOD"))
        assertTrue("Expected honest unavailable / summary fallback note for B:\n$sharedForB", sharedForB.contains("Unavailable") && sharedForB.contains("Full live statement is not loaded"))
    }
}

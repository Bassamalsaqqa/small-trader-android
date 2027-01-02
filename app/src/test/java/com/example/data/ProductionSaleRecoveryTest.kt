package com.example.data

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.MoneyAmount
import com.example.data.mobile.contract.PositiveDecimalQuantity
import com.example.data.mobile.contract.v2.OnlineSaleIntentLine
import com.example.data.mobile.contract.v2.OnlineSaleIntentPayment
import com.example.data.mobile.contract.v2.OnlineSaleIntentProfile
import com.example.data.mobile.contract.PayloadDigest
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.TaxPercentage
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.merchantread.MerchantReadTokenProvider
import com.example.data.mobile.outbox.OutboxDatabase
import com.example.data.mobile.outbox.OutboxPayloadCipher
import com.example.data.mobile.outbox.OutboxRepositoryImpl
import com.example.data.mobile.outbox.OutboxStatus
import com.example.data.mobile.readclient.BootstrapTax
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import com.example.data.mobile.sync.HttpSaleSyncGateway
import com.example.model.BasketItem
import com.example.model.InvoiceRecord
import com.example.model.TraderScreen
import com.example.viewmodel.TraderUiState
import com.example.viewmodel.partialSaleReview
import com.example.viewmodel.partialExceedsLimit
import com.example.viewmodel.TraderViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProductionSaleRecoveryTest {
    private val company = id('A')
    private val actor = id('B')
    private val invoice = id('C')
    private val payment = id('D')
    private val product = id('E')
    private val unit = id('F')
    private val productUnit = id('G')
    private val inclusive = BootstrapTax(id('H'), "IN", "Included tax", TaxPercentage("17.500000"), "inclusive", false)
    private val exclusive = BootstrapTax(id('J'), "EX", "Added tax", TaxPercentage("17.500000"), "exclusive", false)
    private val device = ClientUuid.parse("550e8400-e29b-41d4-a716-446655440000")
    private val token = "1|sanctum_local_fixture_sale_recovery_token"
    private val auth = CurrentAuthScope(company, actor, device, token, 1L)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val crypto = JvmAesGcmCryptoEngine()

    @Test
    fun liveCatalogCannotSellAnUnregisteredDemoItem() = withFixture { server, file ->
        withDatabase(file) { db ->
            val repo = repository(server, outbox(db))
            try {
                val unsupported = com.example.data.OfflineDemoTraderRepository().getProducts().first()
                    .copy(id = "custom_1", productUnitId = null)
                assertTrue(runBlocking { repo.addCustomProduct(unsupported) }.isFailure)
                assertNull(repo.findProductById(unsupported.id))
                assertEquals(0, db.outboxDao().eventCount())
                assertEquals(0, server.requestCount)
            } finally {
                repo.close()
            }
        }
    }

    @Test
    fun partialRequiresConnectivityAndRefreshesCreditAfterLostReply() = withFixture { server, file ->
        withDatabase(file) { db ->
            val outbox = outbox(db)
            var online = false
            val repo = repository(server, outbox, online = { online }, grants = saleGrants + "customers.view")
            val vm = TraderViewModel(repo)
            val customerId = id('C').value
            fun detail(balance: String, exactLimit: String) = json("""
                {"id":"$customerId","name":"Layla","balance":"$balance",
                 "credit_limit":"70.00","credit_limit_exact":"$exactLimit","status":"active"}
            """.trimIndent())
            try {
                await(vm) { !it.isPaymentUnverifiedHold }
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                take(server)
                val product = repo.getProducts().single()
                vm.addProductToBasket(product, 1)
                vm.selectSaleLineTax(product.id, null)
                vm.updateCashInputText("4.00")
                server.enqueue(detail("64.00", "69.995000"))
                val customer = runBlocking { repo.getCustomerDetail(customerId).getOrThrow() }
                take(server)
                vm.assignCustomerToSale(customer)
                assertEquals(BigDecimal("69.995000"), customer.creditLimitExact)
                val initial = vm.uiState.value
                val first = requireNotNull(initial.partialSaleReview())
                assertTrue(initial.partialExceedsLimit)
                assertEquals(0, BigDecimal("0.005000").compareTo(
                    first.customer.balanceExact!! + first.due - first.customer.creditLimitExact!!
                ))
                server.enqueue(detail("64.00", "70.000000"))
                val refreshed = runBlocking { repo.getCustomerDetail(customerId).getOrThrow() }
                take(server)
                val updated = await(vm) { it.selectedCustomer?.creditLimitExact == BigDecimal("70.000000") }
                val review = requireNotNull(updated.partialSaleReview())
                assertEquals(refreshed, review.customer)
                assertEquals(first.eventId, review.eventId)
                assertFalse(updated.partialExceedsLimit)
                assertEquals(0, BigDecimal("4.00").compareTo(review.cash))
                assertEquals(0, BigDecimal("6.00").compareTo(review.due))
                vm.completePartialSale(review)
                await(vm) { !it.isSubmittingSale && it.checkoutErrorMessage != null }
                assertEquals(3, server.requestCount)
                assertNull(runBlocking { repo.restoreHeldSale().getOrThrow() })
                online = true
                server.enqueue(json(status(review.eventId)))
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                vm.completePartialSale(review)
                val held = await(vm) { it.activeReceipt?.outboxStatus == "unknown_ack" && !it.isSubmittingSale }
                assertEquals("GET", take(server).method)
                assertEquals("POST", take(server).method)
                server.enqueue(json(status(review.eventId, requireNotNull(held.activeReceipt?.salePayloadDigest))))
                vm.checkHeldSaleStatus()
                await(vm) { it.currentScreen == TraderScreen.RECEIPT }
                assertEquals("GET", take(server).method)
                val stale = repo.getCustomers().single { it.id == customerId }
                assertFalse(stale.isDetailLoaded)
                assertNull(stale.balanceExact)
                vm.startFreshSale()
                server.enqueue(detail("70.00", "70.000000"))
                vm.assignCustomerToSale(customer)
                await(vm) { it.selectedCustomer?.balanceExact == BigDecimal("70.00") }
                assertEquals("GET", take(server).method)
                vm.addProductToBasket(product, 1)
                vm.selectSaleLineTax(product.id, null)
                vm.updateCashInputText("4.00")
                val next = vm.uiState.value
                val nextReview = requireNotNull(next.partialSaleReview())
                assertTrue(next.partialExceedsLimit)
                assertEquals(customerId, nextReview.customer.id)
                assertEquals(BigDecimal("70.00"), nextReview.customer.balanceExact)
                assertEquals(BigDecimal("70.000000"), nextReview.customer.creditLimitExact)
                assertEquals(0, BigDecimal("6.00").compareTo(nextReview.due))
                assertTrue(nextReview.eventId != review.eventId)
                assertEquals(7, server.requestCount)
            } finally {
                vm.viewModelScope.cancel()
                repo.close()
            }
        }
    }

    @Test
    fun terminalRejectionReopensWithCashHoldAndRequiresDurableAcknowledgementBeforeNewEvent() =
        checkRejectionRecovery(interruptedClaim = false)

    @Test
    fun verifiedRejectionAfterRestartWaitsForTheInterruptedClaimToExpireWithoutPostingAgain() =
        checkRejectionRecovery(interruptedClaim = true)

    private fun checkRejectionRecovery(interruptedClaim: Boolean) = withFixture { server, file ->
        var now = System.currentTimeMillis()
        fun timedOutbox(db: OutboxDatabase) =
            OutboxRepositoryImpl(db, clock = { now }, payloadCipher = OutboxPayloadCipher(crypto))
        val eventId = ClientUuid.random()
        val digest = withDatabase(file) { db ->
            val repo = repository(server, timedOutbox(db), grants = saleGrants)
            try {
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                take(server)
                val item = repo.getProducts().single().copy(taxRateExact = BigDecimal.ZERO, taxRateId = null)
                val sale = InvoiceRecord(id = eventId.value, invoiceNumber = 1, timestamp = "2026-12-02T08:00:00Z",
                    items = listOf(BasketItem(item, 1)), subtotalExact = BigDecimal("10.00"), discountExact = BigDecimal.ZERO,
                    netTotalExact = BigDecimal("10.00"), cashReceivedExact = BigDecimal("20.00"), changeReturnedExact = BigDecimal("10.00"),
                    remainingDebitExact = BigDecimal.ZERO, customerNote = "", cashierNameAr = "Owner", cashierNameEn = "Owner",
                    isPaidInFull = true, clientEventId = eventId.value)
                server.enqueue(json(status(eventId.value)))
                server.enqueue(MockResponse().setResponseCode(500))
                val held = runBlocking { repo.recordSale(sale).getOrThrow() }
                take(server); take(server)
                if (interruptedClaim) {
                    val batch = timedOutbox(db).claimNextBatch(company, actor, device,
                        leaseDurationMillis = 30_000L, onlyEventId = eventId)
                    assertEquals(OutboxStatus.IN_FLIGHT, batch.records.single().status)
                }
                held.salePayloadDigest!!
            } finally { repo.close() }
        }
        withDatabase(file) { db ->
            val outbox = timedOutbox(db)
            val repo = repository(server, outbox)
            try {
                val rejection = """{"company_id":"${company.value}","client_event_id":"${eventId.value}","payload_digest":"$digest","status":"parked_conflict","official_invoice":null,"conflict":{"resolution_status":"rejected"}}"""
                if (interruptedClaim) {
                    val requests = server.requestCount
                    server.enqueue(json(rejection))
                    runBlocking { repo.checkHeldSaleStatus(eventId.value) }
                    assertEquals("GET", take(server).method)
                    val active = requireNotNull(outbox.getRecord(company, actor, device, eventId))
                    assertEquals(OutboxStatus.IN_FLIGHT, active.status)
                    assertEquals(now + 30_000L, active.deliveryState.claimExpiresAt)
                    assertEquals(requests + 1, server.requestCount)
                    now += 30_000L
                }
                val requests = server.requestCount
                server.enqueue(json(rejection))
                val rejected = runBlocking { repo.checkHeldSaleStatus(eventId.value).getOrThrow() }
                assertEquals("GET", take(server).method)
                assertEquals(requests + 1, server.requestCount)
                assertEquals("rejected", rejected.outboxStatus)
                val finalState = requireNotNull(outbox.getRecord(company, actor, device, eventId)).deliveryState
                assertNull(finalState.claimToken)
                assertNull(finalState.claimExpiresAt)
                assertEquals("rejected", repo.invoicesFlow.value.firstOrNull { it.clientEventId == eventId.value }?.outboxStatus)
                assertNull(rejected.serverInvoiceUlid)
                assertNull(rejected.serverPaymentUlid)
                assertTrue(runBlocking { repo.recordSale(rejected.copy(clientEventId = ClientUuid.random().value)) }.isFailure)
            } finally { repo.close() }
        }
        // Invalidate auth at each recovery operation's IO dispatch boundary.
        for (checkStatus in listOf(false, true)) withDatabase(file) { db ->
            var liveScope: CurrentAuthScope? = auth
            var paused = false
            val pending = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()
            val dispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
                override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                    if (paused) pending.add(block) else kotlinx.coroutines.Dispatchers.IO.dispatch(context, block)
                }
            }
            val repo = repository(server, outbox(db), scopeProvider = { liveScope }, dispatcher = dispatcher)
            val vm = TraderViewModel(repo)
            try {
                val held = await(vm) { it.activeReceipt?.outboxStatus == "rejected" && !it.isSubmittingSale }
                paused = true
                if (checkStatus) vm.checkHeldSaleStatus() else vm.acknowledgeRejectedSale()
                ShadowLooper.idleMainLooper()
                assertFalse(pending.isEmpty())
                liveScope = null
                vm.addProductToBasket(held.activeReceipt!!.items.single().product)
                assertTrue(vm.uiState.value.isScopeInvalidated)
                paused = false
                while (true) (pending.poll() ?: break).run()
                ShadowLooper.idleMainLooper()
                assertTrue(vm.uiState.value.isScopeInvalidated)
                assertNull(vm.uiState.value.activeReceipt)
                assertTrue(vm.uiState.value.basket.isEmpty())
                assertNull(vm.uiState.value.selectedCustomerId)
                assertEquals(OutboxStatus.REJECTED, outbox(db).getRecord(company, actor, device, eventId)!!.status)
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
        var acknowledgedReceipt: InvoiceRecord? = null
        withDatabase(file) { db ->
            val outbox = outbox(db)
            val repo = repository(server, outbox)
            val vm = TraderViewModel(repo)
            try {
                val restored = await(vm) { it.activeReceipt?.outboxStatus == "rejected" && !it.isSubmittingSale }
                acknowledgedReceipt = restored.activeReceipt
                assertTrue(restored.isPaymentUnverifiedHold)
                assertTrue(restored.activeReceipt!!.hasLocalTenderDetails)
                assertEquals(0, BigDecimal("20.00").compareTo(restored.activeReceipt!!.cashReceivedExact))
                val requestCount = server.requestCount
                vm.acknowledgeRejectedSale()
                val editable = await(vm) { !it.isPaymentUnverifiedHold && !it.isSubmittingSale }
                assertEquals(TraderScreen.NEW_SALE, editable.currentScreen)
                assertFalse(editable.currentSaleClientEventId == eventId.value)
                assertEquals("", editable.cashInputText)
                assertEquals(OutboxStatus.REJECTION_ACKNOWLEDGED, outbox.getRecord(company, actor, device, eventId)!!.status)
                assertEquals(requestCount, server.requestCount)
                assertFalse(repo.invoicesFlow.value.any { it.clientEventId == eventId.value })
                assertNull(runBlocking { repo.restoreHeldSale().getOrThrow() })
                assertTrue(runBlocking { repo.recordSale(restored.activeReceipt!!) }.isFailure)
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
        // New repository/connection after acknowledgement must neither restore nor reuse the retired event.
        // This exercises durable restart behavior, not a physical process-kill/Keystore acceptance claim.
        withDatabase(file) { db ->
            val outbox = outbox(db)
            val repo = repository(server, outbox)
            try {
                val requestCount = server.requestCount
                assertEquals(OutboxStatus.REJECTION_ACKNOWLEDGED, outbox.getRecord(company, actor, device, eventId)!!.status)
                assertNull(runBlocking { repo.restoreHeldSale().getOrThrow() })
                assertTrue(runBlocking { repo.recordSale(requireNotNull(acknowledgedReceipt)) }.isFailure)
                assertFalse(repo.invoicesFlow.value.any { it.clientEventId == eventId.value })
                assertEquals(requestCount, server.requestCount)
                assertEquals("20.00" to "10.00", outbox.loadLocalTender(company, actor, device, eventId, digest))
            } finally { repo.close() }
        }
    }

    @Test
    fun mixedBasketRejectsAnUnavailablePriceBeforeCaptureButAllowsConfiguredZero() = withFixture { server, file ->
        withDatabase(file) { db ->
            val repo = repository(server, outbox(db), grants = saleGrants + "customers.view")
            try {
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                take(server)
                val priced = repo.getProducts().single().copy(taxRateExact = BigDecimal.ZERO, taxRateId = null)
                val unpriced = priced.copy(priceExact = null)
                val eventId = ClientUuid.random()
                val sale = InvoiceRecord(
                    id = eventId.value, invoiceNumber = 1, timestamp = "2026-12-02T08:00:00Z",
                    items = listOf(BasketItem(priced, 1), BasketItem(unpriced, 1)),
                    subtotalExact = BigDecimal("10.00"), discountExact = BigDecimal.ZERO,
                    netTotalExact = BigDecimal("10.00"), cashReceivedExact = BigDecimal("10.00"),
                    changeReturnedExact = BigDecimal.ZERO, remainingDebitExact = BigDecimal.ZERO,
                    customerNote = "", cashierNameAr = "Owner", cashierNameEn = "Owner", isPaidInFull = true,
                    clientEventId = eventId.value
                )
                val rejected = runBlocking { repo.recordSale(sale) }
                assertTrue(rejected.isFailure)
                assertTrue(rejected.exceptionOrNull()!!.message!!.contains("sale price is not configured"))
                assertEquals(0, db.outboxDao().eventCount())
                assertEquals(1, server.requestCount)

                val explicitZero = sale.copy(items = listOf(BasketItem(priced, 1), BasketItem(priced.copy(priceExact = BigDecimal.ZERO), 1)))
                // An explicit invalid party must never post to the walk-in account.
                val invalidParty = explicitZero.copy(customerId = "unavailable", clientEventId = ClientUuid.random().value)
                assertTrue(runBlocking { repo.recordSale(invalidParty) }.isFailure)
                assertEquals(0, db.outboxDao().eventCount())
                assertEquals(1, server.requestCount)
                for (customer in listOf(null, "01JMB000000000000000000005")) {
                    val unpaid = explicitZero.copy(
                        customerId = customer, clientEventId = ClientUuid.random().value,
                        isPaidInFull = false, cashReceivedExact = BigDecimal.ZERO,
                        remainingDebitExact = explicitZero.netTotalExact
                    )
                    assertTrue(runBlocking { repo.recordSale(unpaid) }.isFailure)
                    assertEquals(0, db.outboxDao().eventCount())
                    assertEquals(1, server.requestCount)
                }
                // A page with a different walk-in must not erase a designation learned from detail.
                val walkIn = id('K').value
                server.enqueue(json("""{"id":"$walkIn","name":"Cash","is_walk_in":true,"balance":null}"""))
                assertTrue(runBlocking { repo.getCustomerDetail(walkIn).getOrThrow() }.isWalkIn)
                server.enqueue(json("""
                    {"company_id":"${company.value}","generated_at":"2026-12-01T10:00:00Z","has_more":false,
                     "next_cursor":null,"customers":[{"id":"${id('M').value}","name":"Other","code":null,"is_walk_in":true}]}
                """.trimIndent()))
                runBlocking { repo.refreshCustomers().getOrThrow() }
                assertTrue(repo.getCustomers().none { it.id == walkIn })
                server.enqueue(json(status(eventId.value)))
                server.enqueue(MockResponse().setResponseCode(500))
                for (cash in listOf(BigDecimal.ZERO, BigDecimal("4.00"))) {
                    val debt = explicitZero.copy(
                        customerId = walkIn, clientEventId = ClientUuid.random().value, isPaidInFull = false,
                        cashReceivedExact = cash, remainingDebitExact = explicitZero.netTotalExact - cash
                    )
                    val error = runBlocking { repo.recordSale(debt) }.exceptionOrNull()
                    assertTrue(error?.message.orEmpty().contains("اختر حساب الزبون"))
                    assertTrue(error?.message.orEmpty().contains("Choose the customer's own account"))
                    assertEquals(0, db.outboxDao().eventCount())
                    assertEquals(3, server.requestCount)
                }
                assertTrue(runBlocking { repo.recordSale(explicitZero) }.isSuccess)
                assertEquals(1, db.outboxDao().eventCount())
                assertEquals(5, server.requestCount)
            } finally {
                repo.close()
            }
        }
    }

    @Test
    fun normalCheckoutUsesTheVerifiedDocumentNumbersInsteadOfTheLocalCounter() {
        for (postedBeforeSubmit in listOf(false, true)) withFixture { server, file ->
            withDatabase(file) { db ->
                val outbox = outbox(db)
                val repo = repository(server, outbox, grants = saleGrants)
                val vm = TraderViewModel(repo)
                try {
                    await(vm) { !it.isPaymentUnverifiedHold }
                    server.enqueue(json(catalog(null, "10.00")))
                    runBlocking { repo.refreshProducts().getOrThrow() }
                    assertEquals("GET", take(server).method)
                    val product = repo.getProducts().single()
                    vm.addProductToBasket(product, 1)
                    vm.selectSaleLineTax(product.id, null)
                    vm.updateCashInputText("20.00")
                    val eventId = vm.uiState.value.currentSaleClientEventId
                    server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                        var submitted = false
                        override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                            if (request.method == "POST") {
                                submitted = true
                                return json("{}")
                            }
                            if (!postedBeforeSubmit && !submitted) return json(status(eventId))
                            val retained = requireNotNull(outbox.getRecord(company, actor, device, ClientUuid.parse(eventId)))
                            return json(status(eventId, retained.payloadDigest))
                        }
                    }
                    vm.completeCashSale()
                    val receipt = requireNotNull(await(vm) { it.currentScreen == TraderScreen.RECEIPT }.activeReceipt)
                    assertEquals("CONFIRMED", receipt.outboxStatus)
                    assertEquals(1041, receipt.invoiceNumber)
                    assertEquals("INV-100", receipt.serverInvoiceNumber)
                    assertEquals("REC-100", receipt.serverPaymentReceiptNumber)
                    assertTrue(vm.formatReceiptShareText(receipt).contains("INV-100"))
                    assertFalse(vm.formatReceiptShareText(receipt).contains("1041"))
                    assertEquals(if (postedBeforeSubmit) 2 else 4, server.requestCount)
                    assertEquals(1, db.outboxDao().eventCount())
                } finally {
                    vm.viewModelScope.cancel()
                    repo.close()
                }
            }
        }
    }

    @Test
    fun confirmedHistoryKeepsTenderButNeverInheritsTheCheckoutNoteAcrossRestart() = withFixture { server, file ->
        val event = ClientUuid.random().value
        val party = id('K').value
        val note = "Tariq • pickup"
        val unnamed = """
            {"company_id":"${company.value}","count":1,"has_more":false,"next_cursor":null,"invoices":[{
              "id":"${invoice.value}","invoice_number":"INV-100","status":"posted","customer_id":"$party",
              "customer_name":null,"date":"2026-11-25","created_at":"2026-11-25T08:00:00Z",
              "subtotal":"10.00","discount":"0.00","tax":"0.00","total":"10.00","paid":"10.00",
              "returned":"0.00","remaining":"0.00","total_exact":"10.000000","paid_exact":"10.000000",
              "returned_exact":"0.000000","remaining_exact":"0.000000","currency":"JOD",
              "currency_minor_units":2,"payment_status":"PAID_CASH"
            }]}
        """.trimIndent()
        fun read(repo: ProductionTraderRepository): List<InvoiceRecord> {
            server.enqueue(json(unnamed))
            val rows = runBlocking { repo.refreshInvoices().getOrThrow() }
            assertEquals("GET", take(server).method)
            return rows
        }

        val digest = withDatabase(file) { db ->
            val repo = repository(server, outbox(db), grants = saleGrants + setOf("sales.invoice.view", "customers.view"))
            try {
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                take(server)
                val item = repo.getProducts().single().copy(taxRateExact = BigDecimal.ZERO, taxRateId = null)
                val sale = InvoiceRecord(
                    id = event, invoiceNumber = 1, timestamp = "2026-11-25T08:00:00Z", clientEventId = event,
                    customerId = party, customerNote = note, cashierNameAr = "Owner", cashierNameEn = "Owner",
                    items = listOf(BasketItem(item, 1)), subtotalExact = BigDecimal.TEN, discountExact = BigDecimal.ZERO,
                    netTotalExact = BigDecimal.TEN, cashReceivedExact = BigDecimal("20.00"), changeReturnedExact = BigDecimal("10.00")
                )
                server.enqueue(json(status(event)))
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                val held = runBlocking { repo.recordSale(sale).getOrThrow() }
                assertEquals("GET", take(server).method)
                assertEquals("POST", take(server).method)
                assertEquals("unknown_ack", held.outboxStatus)
                // An unlinked server row must not consume the pending cashier evidence.
                assertEquals(held, read(repo).single { it.clientEventId == event })
                val retained = requireNotNull(held.salePayloadDigest)
                server.enqueue(json(status(event, retained)))
                val checkout = runBlocking { repo.checkHeldSaleStatus(event).getOrThrow() }
                assertEquals("GET", take(server).method)
                assertEquals("CONFIRMED", checkout.outboxStatus)
                assertEquals(note, checkout.customerNote)

                val posted = read(repo).single()
                assertEquals(invoice.value, posted.serverInvoiceUlid)
                assertEquals(event, posted.clientEventId)
                assertEquals(retained, posted.salePayloadDigest)
                assertEquals(payment.value, posted.serverPaymentUlid)
                assertEquals(party, posted.customerId)
                assertEquals(BigDecimal("10.000000"), posted.serverPaidExact)
                assertEquals(sale.items, posted.items)
                assertTrue(posted.hasLocalTenderDetails)
                assertEquals(sale.cashReceivedExact, posted.cashReceivedExact)
                assertEquals(sale.changeReturnedExact, posted.changeReturnedExact)
                assertEquals("", posted.customerNote)
                retained
            } finally { repo.close() }
        }

        withDatabase(file) { db ->
            val repo = repository(server, outbox(db), grants = setOf("sales.invoice.view"))
            try {
                val reopened = read(repo).single()
                assertEquals(event, reopened.clientEventId)
                assertEquals(digest, reopened.salePayloadDigest)
                assertEquals("", reopened.customerNote)
                assertFalse(reopened.hasLocalTenderDetails)
            } finally { repo.close() }
        }
    }

    @Test
    fun lostAcknowledgementRestoresSameSaleAndRequiresVerifiedGet() = withFixture { server, file ->
        val (eventId, digest, statusPath) = withDatabase(file) { db ->
            val outbox = outbox(db)
            val repo = repository(server, outbox, grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                await(vm) { !it.isPaymentUnverifiedHold }
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                assertEquals("GET", take(server).method)
                val item = repo.getProducts().single()
                vm.addProductToBasket(item, 1)
                assertTrue(vm.uiState.value.hasUnresolvedSaleTax)
                vm.selectSaleLineTax(item.id, null)
                vm.updateCashInputText("20.00")
                val eventId = vm.uiState.value.currentSaleClientEventId
                val statusPath = "/api/mobile/v2/companies/${company.value}/offline-events/$eventId/status"
                server.enqueue(json(status(eventId)))
                // The server receives the entire POST and drops the reply.
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                vm.completeCashSale()
                val held = await(vm) { it.isPaymentUnverifiedHold && !it.isSubmittingSale }
                assertEquals(eventId, held.activeReceipt?.clientEventId)
                assertEquals("unknown_ack", held.activeReceipt?.outboxStatus)
                val record = outbox.getRecord(company, actor, device, ClientUuid.parse(eventId))!!
                val digest = record.payloadDigest
                assertEquals(digest, held.activeReceipt?.salePayloadDigest)
                assertEquals(digest, PayloadDigest.fromBytes(record.payloadBytes).value)
                val storedBytes = db.outboxDao().getEvent(company.value, eventId)!!.payloadBytes
                assertTrue(OutboxPayloadCipher(crypto).isEncrypted(storedBytes))
                assertFalse(storedBytes.contentEquals(record.payloadBytes))
                assertEquals(statusPath, take(server).path)
                assertEquals("POST", take(server).method)
                assertEquals(1, db.outboxDao().eventCount())
                Triple(eventId, digest, statusPath)
            } finally {
                vm.viewModelScope.cancel()
                repo.close()
            }
        }

        withDatabase(file) { db ->
            val outbox = outbox(db)
            // Reopening under another actor or device neither restores nor discloses the hold.
            for (other in listOf(auth.copy(actorId = id('K')), auth.copy(deviceId = ClientUuid.random()), auth.copy(companyId = id('K')))) {
                val repo = repository(server, outbox, scope = other)
                try {
                    assertNull(runBlocking { repo.restoreHeldSale().getOrThrow() })
                } finally {
                    repo.close()
                }
            }
            // A manual offline sync must not acquire or submit this online hold, even if
            // the status endpoint would report that it has never received the event.
            MockWebServer().use { pilot ->
                pilot.start()
                pilot.enqueue(json(status(eventId)))
                pilot.enqueue(MockResponse().setResponseCode(503))
                val sync = repository(pilot, outbox)
                try {
                    val result = runBlocking { sync.syncOfflineSales().getOrThrow() }
                    assertEquals("Offline sync must leave online sales for the status check", 0, pilot.requestCount)
                    assertEquals(0, result.recordsClaimed)
                    val unchanged = requireNotNull(outbox.getRecord(company, actor, device, ClientUuid.parse(eventId)))
                    assertEquals(OutboxStatus.UNKNOWN_ACK, unchanged.status)
                    assertEquals(digest, unchanged.payloadDigest)
                } finally {
                    sync.close()
                }
            }
            val repo = repository(server, outbox)
            val vm = TraderViewModel(repo)
            try {
                val restored = await(vm) { it.isPaymentUnverifiedHold && it.activeReceipt != null }
                assertEquals(TraderScreen.CASH_PAYMENT, restored.currentScreen)
                assertEquals(eventId, restored.currentSaleClientEventId)
                assertEquals(digest, restored.activeReceipt?.salePayloadDigest)
                assertEquals(0, BigDecimal("10.00").compareTo(restored.basketNetTotalExact))
                val heldReceipt = requireNotNull(restored.activeReceipt)
                vm.setNetworkOffline(true)
                assertTrue(vm.uiState.value.isPaymentUnverifiedHold)
                assertNull(vm.uiState.value.checkoutBlock)
                assertEquals(heldReceipt, vm.uiState.value.activeReceipt)
                vm.setNetworkOffline(false)
                assertEquals(eventId, vm.uiState.value.currentSaleClientEventId)
                assertTrue(heldReceipt.hasLocalTenderDetails)
                assertEquals(0, BigDecimal("20.00").compareTo(heldReceipt.cashReceivedExact))
                assertEquals(0, BigDecimal("10.00").compareTo(heldReceipt.changeReturnedExact))
                assertEquals(eventId, repo.invoicesFlow.value.single().clientEventId)
                vm.clearBasket()
                vm.addProductToBasket(restored.basket.single().product, 2)
                vm.selectSaleLineTax(product.value, inclusive.id.value)
                vm.startFreshSale()
                vm.completeCashSale()
                assertEquals(restored.basket, vm.uiState.value.basket)
                assertEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)
                val blocked = heldReceipt.copy(clientEventId = ClientUuid.random().value)
                assertTrue(runBlocking { repo.recordSale(blocked) }.isFailure)
                assertEquals(3, server.requestCount)

                val posted = status(eventId, digest)
                val replies = listOf(
                    json(status(eventId)),
                    json(status(eventId).replace("\"unknown\"", "\"pending\"")),
                    MockResponse().setResponseCode(403),
                    MockResponse().setResponseCode(409),
                    json(posted.replace(company.value, id('K').value)),
                    json(posted.replace(actor.value, id('K').value)),
                    json(posted.replace(device.value, ClientUuid.random().value)),
                    json(posted.replace(eventId, ClientUuid.random().value)),
                    json(posted.replace(digest, "sha256:" + "0".repeat(64))),
                    json(posted.replace("\"${payment.value}\"", "null"))
                )
                for (reply in replies) {
                    server.enqueue(reply)
                    vm.checkHeldSaleStatus()
                    assertLookup(server, statusPath)
                    val afterCheck = await(vm) { !it.isSubmittingSale }
                    assertTrue(afterCheck.isPaymentUnverifiedHold)
                    assertEquals(eventId, afterCheck.currentSaleClientEventId)
                    assertNull(afterCheck.activeReceipt?.serverInvoiceUlid)
                    assertEquals(OutboxStatus.UNKNOWN_ACK, outbox.getRecord(company, actor, device, ClientUuid.parse(eventId))!!.status)
                }

                server.enqueue(json(posted))
                vm.checkHeldSaleStatus()
                assertLookup(server, statusPath)
                val receipt = await(vm) { it.currentScreen == TraderScreen.RECEIPT }.activeReceipt!!
                assertEquals(invoice.value, receipt.id)
                assertEquals(invoice.value, receipt.serverInvoiceUlid)
                assertEquals(payment.value, receipt.serverPaymentUlid)
                assertEquals(eventId, receipt.clientEventId)
                assertEquals(digest, receipt.salePayloadDigest)
                assertEquals("INV-100", receipt.serverInvoiceNumber)
                assertEquals("REC-100", receipt.serverPaymentReceiptNumber)
                assertFalse(vm.uiState.value.isPaymentUnverifiedHold)
                assertTrue(vm.uiState.value.basket.isEmpty())
                val confirmed = outbox.getRecord(company, actor, device, ClientUuid.parse(eventId))!!
                assertEquals(OutboxStatus.CONFIRMED, confirmed.status)
                assertEquals(1, confirmed.deliveryState.attemptCount)
                assertEquals(1, db.outboxDao().eventCount())
                assertEquals(4 + replies.size, server.requestCount)
            } finally {
                vm.viewModelScope.cancel()
                repo.close()
            }
        }

        withDatabase(file) { db ->
            val repo = repository(server, outbox(db))
            try {
                assertNull(runBlocking { repo.restoreHeldSale().getOrThrow() })
                server.enqueue(json(history()))
                val fromHistory = runBlocking { repo.refreshInvoices().getOrThrow().single() }
                assertEquals("GET", take(server).method)
                assertEquals(invoice.value, fromHistory.id)
                assertEquals(payment.value, fromHistory.serverPaymentUlid)
                assertEquals(eventId, fromHistory.clientEventId)
                assertEquals(digest, fromHistory.salePayloadDigest)
                assertFalse(fromHistory.hasLocalTenderDetails)
            } finally {
                repo.close()
            }
        }
    }

    @Test
    fun catalogTaxAndCashUseAuthoritativePrecision() {
        val subtotals = mapOf(0 to "1", 2 to "1.23", 3 to "1.235", 6 to "1.234567")
        val withTax = mapOf(0 to "1", 2 to "1.45", 3 to "1.451", 6 to "1.450616")
        for ((precision, subtotal) in subtotals) withFixture { server, file ->
            withDatabase(file) { db ->
                val outbox = outbox(db)
                val repo = repository(server, outbox, precision, grants = setOf("sales.invoice.create", "sales.invoice.post", "customers.view"))
                try {
                    fun load(tax: BootstrapTax?): BasketItem {
                        server.enqueue(json(catalog(tax)))
                        val result = runBlocking { repo.refreshProducts() }
                        result.getOrThrow()
                        assertEquals("GET", take(server).method)
                        return BasketItem(repo.getProducts().single(), 1)
                    }
                    val included = load(inclusive)
                    val added = load(exclusive)
                    val unassigned = load(null)
                    assertTrue(included.isTaxInclusive)
                    assertFalse(added.isTaxInclusive)
                    assertFalse(unassigned.hasResolvedTax)
                    assertEquals(0, included.lineTotalExact.compareTo(BigDecimal(subtotal)))
                    assertEquals(0, added.lineTotalExact.compareTo(BigDecimal(withTax.getValue(precision))))
                    assertTrue(included.calculateLine(precision).taxAmount.value >= BigDecimal.ZERO)

                    val noTax = unassigned.copy(taxRateExact = BigDecimal.ZERO)
                    assertEquals(0, noTax.lineTotalExact.compareTo(BigDecimal(subtotal)))
                    val eventId = ClientUuid.random()
                    val total = noTax.lineTotalExact
                    val sale = InvoiceRecord(
                        id = eventId.value, invoiceNumber = 1, timestamp = "2026-11-25T08:00:00Z",
                        items = listOf(unassigned), subtotalExact = total, discountExact = BigDecimal.ZERO, netTotalExact = total,
                        cashReceivedExact = BigDecimal.ZERO, changeReturnedExact = BigDecimal.ZERO, customerNote = "",
                        customerId = id('K').value,
                        cashierNameAr = "", cashierNameEn = "", isPaidInFull = false, remainingDebitExact = total,
                        clientEventId = eventId.value
                    )
                    assertTrue(runBlocking { repo.recordSale(sale) }.isFailure)
                    val invalidChange = if (precision == 0) BigDecimal("0.01") else BigDecimal("0.001")
                    val cashSale = sale.copy(
                        items = listOf(noTax), isPaidInFull = true, remainingDebitExact = BigDecimal.ZERO,
                        cashReceivedExact = total + invalidChange, changeReturnedExact = invalidChange
                    )
                    assertTrue(runBlocking { repo.recordSale(cashSale) }.isFailure)
                    val state = TraderUiState(
                        basket = listOf(noTax), businessInfo = repo.getBusinessInfo(), cashInputText = cashSale.cashReceivedExact.toPlainString()
                    )
                    assertTrue(state.isCashCollectionUnrepresentable)
                    assertEquals(precision >= 2, PaymentDecimalConsistency.fitsCashEntry(BigDecimal("0.01"), precision))
                    assertFalse(PaymentDecimalConsistency.fitsCashEntry(BigDecimal("0.001"), precision))
                    assertEquals(0, db.outboxDao().eventCount())
                    assertEquals(3, server.requestCount)

                    val selectedLines = listOf(included, added, noTax)
                    val grandTotal = selectedLines.fold(BigDecimal.ZERO) { sum, line -> sum + line.lineTotalExact }
                    server.enqueue(json(status(eventId.value)))
                    server.enqueue(MockResponse().setResponseCode(409))
                    server.enqueue(json(status(eventId.value)))
                    val reviewed = sale.copy(
                        items = selectedLines, subtotalExact = grandTotal, netTotalExact = grandTotal, remainingDebitExact = grandTotal
                    )
                    val held = runBlocking { repo.recordSale(reviewed).getOrThrow() }
                    assertEquals("unknown_ack", held.outboxStatus)
                    assertEquals("GET", take(server).method)
                    val post = take(server)
                    assertEquals("POST", post.method)
                    assertEquals("GET", take(server).method)
                    val record = outbox.getRecord(company, actor, device, eventId)!!
                    val json = StrictJsonParser.parseObject(String(record.payloadBytes, Charsets.UTF_8))
                    val lines = json.require("lines").asArray()
                    assertTrue(lines[0].asObject().require("tax_inclusive").asBoolean())
                    assertFalse(lines[1].asObject().require("tax_inclusive").asBoolean())
                    assertEquals("0.000000", lines[2].asObject().require("tax_rate").asString())
                    assertEquals(precision, json.require("currency_minor_units").asInt())
                    assertEquals(held.salePayloadDigest, runBlocking { repo.restoreHeldSale().getOrThrow()?.salePayloadDigest })

                    // Reclassification after a lost acknowledgement must not strand or repost this event.
                    assertEquals(sale.customerId, json.require("customer_id").asString())
                    server.enqueue(json("""{"id":"${sale.customerId}","name":"Cash","is_walk_in":true,"balance":null}"""))
                    val current = runBlocking { repo.getCustomerDetail(requireNotNull(sale.customerId)).getOrThrow() }
                    assertTrue(current.isWalkIn)
                    assertEquals("GET", take(server).method)
                    val requests = server.requestCount
                    val restored = runBlocking { repo.recordSale(reviewed).getOrThrow() }
                    assertEquals(held.salePayloadDigest, restored.salePayloadDigest)
                    assertEquals(requests, server.requestCount)
                    assertEquals(1, db.outboxDao().eventCount())
                } finally {
                    repo.close()
                }
            }
        }
    }

    @Test
    fun onlineHeldJodSale_survivesRecreateAndChangedCurrentBusinessCurrency_withoutTenderFabrication() {
        withFixture { server, file ->
            val eventId = ClientUuid.random()
            withDatabase(file) { db1 ->
                val outbox1 = outbox(db1)
                val repo1 = repository(server, outbox1, precision = 3, baseCurrency = "JOD", grants = saleGrants)
                try {
                    server.enqueue(json(catalog(inclusive, "9.830")))
                    runBlocking { repo1.refreshProducts() }.getOrThrow()
                    take(server)

                    val basketItem = BasketItem(repo1.getProducts().single(), 1)
                    val calc = basketItem.calculateLine(3)
                    val total = calc.lineTotal.value
                    assertEquals(0, BigDecimal("9.83").compareTo(total))
                    val heldSale = InvoiceRecord(
                        id = eventId.value,
                        invoiceNumber = 1,
                        timestamp = "2026-11-25T09:00:00Z",
                        items = listOf(basketItem),
                        subtotalExact = total,
                        discountExact = BigDecimal.ZERO,
                        netTotalExact = total,
                        cashReceivedExact = BigDecimal("10.00"),
                        changeReturnedExact = BigDecimal("10.00").subtract(total),
                        customerNote = "",
                        cashierNameAr = "Owner",
                        cashierNameEn = "Owner",
                        isPaidInFull = true,
                        remainingDebitExact = BigDecimal.ZERO,
                        clientEventId = eventId.value,
                        currency = "JOD",
                        currencyMinorUnits = 3,
                        taxExact = calc.taxAmount.value
                    )

                    server.enqueue(json(status(eventId.value)))
                    server.enqueue(MockResponse().setResponseCode(500))
                    val held = runBlocking { repo1.recordSale(heldSale) }.getOrThrow()
                    assertEquals("JOD", held.currency)
                    assertEquals(3, held.currencyMinorUnits)
                    assertEquals(0, total.compareTo(held.netTotalExact))
                } finally {
                    repo1.close()
                }
            }

            // Reopen durable Room DB on a changed current business currency (USD, 2 minor units)
            withDatabase(file) { db2 ->
                val outbox2 = outbox(db2)
                val repo2 = repository(server, outbox2, precision = 2, baseCurrency = "USD")
                try {
                    val restored = checkNotNull(runBlocking { repo2.restoreHeldSale() }.getOrThrow())
                    assertEquals("JOD", restored.currency)
                    assertEquals(3, restored.currencyMinorUnits)
                    assertEquals(true, restored.hasLocalTenderDetails)
                    assertTrue(restored.taxExact != null && restored.taxExact!!.signum() > 0)
                    // Current business info changed to USD, while historic held receipt remains frozen in JOD
                    assertEquals("USD", repo2.getBusinessInfo().defaultCurrency)
                } finally {
                    repo2.close()
                }
            }
        }
    }

    @Test
    fun onlineHeldJodSale_tamperedMinorUnitsColumn_usesAuthenticatedProfileWithoutCrash() {
        withFixture { server, file ->
            val eventId = ClientUuid.random()
            val (origBytes, origDigest) = withDatabase(file) { db1 ->
                val outbox1 = outbox(db1)
                val repo1 = repository(server, outbox1, precision = 3, baseCurrency = "JOD", grants = saleGrants)
                try {
                    server.enqueue(json(catalog(inclusive, "9.833")))
                    runBlocking { repo1.refreshProducts() }.getOrThrow()
                    take(server)

                    val basketItem = BasketItem(repo1.getProducts().single(), 1)
                    val calc = basketItem.calculateLine(3)
                    val total = calc.lineTotal.value
                    assertEquals(0, BigDecimal("9.833").compareTo(total))
                    val heldSale = InvoiceRecord(
                        id = eventId.value,
                        invoiceNumber = 1,
                        timestamp = "2026-11-25T09:00:00Z",
                        items = listOf(basketItem),
                        subtotalExact = total,
                        discountExact = BigDecimal.ZERO,
                        netTotalExact = total,
                        cashReceivedExact = BigDecimal.ZERO,
                        changeReturnedExact = BigDecimal.ZERO,
                        customerNote = "",
                        cashierNameAr = "Owner",
                        cashierNameEn = "Owner",
                        customerId = id('K').value,
                        isPaidInFull = false,
                        remainingDebitExact = total,
                        clientEventId = eventId.value,
                        currency = "JOD",
                        currencyMinorUnits = 3,
                        taxExact = calc.taxAmount.value
                    )

                    server.enqueue(json(status(eventId.value)))
                    server.enqueue(MockResponse().setResponseCode(500))
                    runBlocking { repo1.recordSale(heldSale) }.getOrThrow()
                    val rec = checkNotNull(outbox1.getRecord(company, actor, device, eventId))
                    rec.payloadBytes to rec.payloadDigest
                } finally {
                    repo1.close()
                }
            }

            withDatabase(file) { db2 ->
                db2.openHelper.writableDatabase.execSQL(
                    "UPDATE outbox_events SET currency_minor_units = 99 WHERE company_id = ? AND client_event_id = ?",
                    arrayOf(company.value, eventId.value)
                )
                val outbox2 = outbox(db2)
                val repo2 = repository(server, outbox2, precision = 2, baseCurrency = "USD")
                try {
                    val restored = checkNotNull(runBlocking { repo2.restoreHeldSale() }.getOrThrow())
                    assertEquals("JOD", restored.currency)
                    assertEquals(3, restored.currencyMinorUnits)
                    assertEquals(0, BigDecimal("9.833").compareTo(restored.netTotalExact))
                    assertEquals(0, BigDecimal("9.833").compareTo(restored.items.single().lineTotalExact))
                    val persisted = checkNotNull(outbox2.getRecord(company, actor, device, eventId))
                    org.junit.Assert.assertArrayEquals(origBytes, persisted.payloadBytes)
                    assertEquals(origDigest, persisted.payloadDigest)
                } finally {
                    repo2.close()
                }
            }
        }
    }

    @Test
    fun newSaleChecksModeGrantsAndExactGrandTotalBeforeCaptureWithoutBlockingRetainedIntent() =
        withFixture { server, file ->
            withDatabase(file) { db ->
                val storage = outbox(db)
                val invoiceOnly = setOf("sales.invoice.create", "sales.invoice.post")
                val loader = repository(server, storage, grants = setOf("inventory.stock.view"))
                val item = try {
                    server.enqueue(json(catalog(null, "10.00")))
                    runBlocking { loader.refreshProducts().getOrThrow() }
                    take(server)
                    loader.getProducts().single().copy(taxRateExact = BigDecimal.ZERO, taxRateId = null)
                } finally { loader.close() }

                fun sale(amounts: List<String>, cash: String): InvoiceRecord {
                    val total = amounts.sumOf { BigDecimal(it) }
                    val tender = BigDecimal(cash)
                    val event = ClientUuid.random().value
                    return InvoiceRecord(
                        id = event, invoiceNumber = 1, timestamp = "2026-12-02T08:00:00Z",
                        items = amounts.map { BasketItem(item.copy(priceExact = BigDecimal(it)), 1) },
                        subtotalExact = total, discountExact = BigDecimal.ZERO, netTotalExact = total,
                        cashReceivedExact = tender, changeReturnedExact = BigDecimal.ZERO,
                        remainingDebitExact = total - tender, customerNote = "", customerId = id('K').value,
                        cashierNameAr = "", cashierNameEn = "", isPaidInFull = tender.compareTo(total) == 0,
                        clientEventId = event
                    )
                }

                fun submit(grants: Set<String>, record: InvoiceRecord, precision: Int = 2): Result<InvoiceRecord> {
                    val repo = repository(server, storage, precision = precision, grants = grants)
                    return try { runBlocking { repo.recordSale(record) } } finally { repo.close() }
                }

                for (missing in saleGrants) {
                    val grants = saleGrants - missing + setOf("sales.invoice.view", "money.receipt.view")
                    for (cash in listOf("4", "10")) {
                        assertTrue(submit(grants, sale(listOf("10"), cash)).exceptionOrNull() is SecurityException)
                    }
                    if (missing in invoiceOnly) {
                        assertTrue(submit(grants, sale(listOf("10"), "0")).exceptionOrNull() is SecurityException)
                    }
                }
                val costly = sale(listOf("50000000000000.00"), "0")
                val line = costly.items.single()
                for ((overflow, total) in listOf(
                    line.copy(quantity = BigDecimal("2")) to BigDecimal("100000000000000"),
                    line.copy(unitPriceExact = BigDecimal("90000000000000"), taxRateId = exclusive.id.value,
                        taxRateExact = exclusive.rate.value, isTaxInclusive = false) to BigDecimal("105750000000000")
                )) {
                    assertEquals(0, total.compareTo(overflow.lineTotalExact))
                    val record = costly.copy(items = listOf(overflow), subtotalExact = total,
                        netTotalExact = total, remainingDebitExact = total)
                    val error = submit(invoiceOnly, record).exceptionOrNull()
                    assertTrue(error is IllegalArgumentException)
                    assertTrue(error?.message.orEmpty().contains("total"))
                }
                for (cash in listOf("0", "1", "100000000000000.00")) {
                    val oversized = sale(listOf("99999999999999.99", "0.01"), cash)
                    val error = submit(saleGrants, oversized).exceptionOrNull()
                    assertTrue(error is IllegalArgumentException)
                    assertTrue(error?.message.orEmpty().contains("total"))
                }
                assertEquals(0, db.outboxDao().eventCount())
                assertEquals(1, server.requestCount)

                // Unpaid execution needs neither receipt nor general invoice read grants.
                val max = sale(listOf("99999999999999.999999"), "0")
                server.enqueue(json(status(requireNotNull(max.clientEventId))))
                server.enqueue(MockResponse().setResponseCode(500))
                val held = submit(invoiceOnly, max, 6).getOrThrow()
                assertEquals("unknown_ack", held.outboxStatus)
                val retained = submit(emptySet(), max, 6).getOrThrow()
                assertEquals(held.salePayloadDigest, retained.salePayloadDigest)
                assertEquals(held.clientEventId, retained.clientEventId)
                assertEquals(1, db.outboxDao().eventCount())
                assertEquals(3, server.requestCount)
            }
        }

    @Test fun receiptExportForConfirmedCashChecksRetainedLinesAndSettlement() =
        verifyCheckoutExport(partial = false)

    @Test fun receiptExportForConfirmedPartialChecksRetainedLinesAndSettlement() =
        verifyCheckoutExport(partial = true)

    @Test fun receiptExportForConfirmedCashRejectsReallocatedPayment() =
        verifyCheckoutExport(partial = false, mixed = false)

    private fun verifyCheckoutExport(partial: Boolean, mixed: Boolean = true) = withFixture { server, file ->
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, scope = auth.copy(expiresAtEpochMs = Long.MAX_VALUE),
                grants = saleGrants + setOf("sales.invoice.view", "customers.view"))
            val vm = TraderViewModel(repo)
            try {
                await(vm) { !it.isPaymentUnverifiedHold }
                val firstPrice = if (mixed) "117.495" else "99.995"
                server.enqueue(json(catalog(if (mixed) inclusive else exclusive, firstPrice)))
                runBlocking { repo.refreshProducts().getOrThrow() }
                take(server)
                val item = repo.getProducts().single()
                vm.addProductToBasket(item, 1)
                val second = item.copy(
                    id = id('P').value, productUnitId = id('Q').value, priceExact = BigDecimal("99.995"),
                    taxRateId = exclusive.id.value, taxRateExact = exclusive.rate.value, isTaxInclusive = false
                )
                vm.addProductToBasket(second, 1)
                // Each line rounds separately. The first may include 17.50 tax, the second adds 17.50.
                assertEquals(0, BigDecimal("235.00").compareTo(vm.uiState.value.basketNetTotalExact))
                val party = if (partial) id('K').value else repo.walkInCustomerId.value
                if (partial) {
                    server.enqueue(json("""{"id":"${party}","name":"Layla","balance":"0.00","credit_limit":"700.00","status":"active"}"""))
                    vm.assignCustomerToSale(runBlocking { repo.getCustomerDetail(party).getOrThrow() })
                    take(server)
                }
                vm.updateCashInputText(if (partial) "4.00" else "250.00")
                val event = vm.uiState.value.currentSaleClientEventId
                server.enqueue(json(status(event)))
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                if (partial) vm.completePartialSale(requireNotNull(await(vm) { it.partialSaleReview() != null }.partialSaleReview()))
                else vm.completeCashSale()
                val held = await(vm) { it.activeReceipt?.outboxStatus == "unknown_ack" && !it.isSubmittingSale }
                assertEquals("GET", take(server).method)
                assertEquals("POST", take(server).method)
                val digest = requireNotNull(held.activeReceipt?.salePayloadDigest)
                server.enqueue(json(status(event, digest, grandTotal = "235.000000")))
                vm.checkHeldSaleStatus()
                val shown = await(vm) { it.currentScreen == TraderScreen.RECEIPT }
                assertEquals("GET", take(server).method)
                assertTrue(shown.isNewlyCompletedSale)
                assertNull(shown.selectedInvoiceDetail)
                val receipt = requireNotNull(shown.activeReceipt)
                assertEquals("CONFIRMED", receipt.outboxStatus)
                val paymentStatus = if (partial) "PARTIAL" else "PAID_CASH"
                val paid = if (partial) "4.00" else "235.00"
                val due = if (partial) "231.00" else "0.00"
                val subtotal = if (mixed) "217.50" else "200.00"
                val paper = com.example.ui.screens.resolveReceiptAmounts(receipt, null)
                assertEquals(0, BigDecimal("200.00").compareTo(paper.subtotalExact))
                assertEquals(0, BigDecimal("35.00").compareTo(paper.taxExact))
                val original = """
                    {"id":"${invoice.value}","company_id":"${company.value}","invoice_number":"INV-100",
                     "status":"posted","payment_status":"$paymentStatus","customer_id":"$party","customer_name":"Buyer",
                     "date":"2026-11-25","currency":"JOD","currency_minor_units":2,"subtotal":"$subtotal",
                     "discount":"0","tax":"35.00","total":"235.00","paid":"$paid","remaining":"$due",
                     "lines":[{"id":"${id('N').value}","product_id":"${product.value}","product_name":"Coffee",
                       "unit":"kg","quantity":"1","unit_price":"$firstPrice","line_total":"117.50","tax_rate":"17.5","discount":"0"},
                      {"id":"${id('R').value}","product_id":"${second.id}","product_name":"Beans","unit":"posted unit",
                       "quantity":"1","unit_price":"99.995","line_total":"117.50","tax_rate":"17.5","discount":"0"}]}
                """.trimIndent()
                assertFalse(vm.canExportDocument(shown, TraderScreen.RECEIPT))
                val initialRequests = server.requestCount
                repo.isNetworkOffline = true
                vm.retryReceiptDetail(shown)
                ShadowLooper.idleMainLooper()
                assertEquals(initialRequests, server.requestCount)
                repo.isNetworkOffline = false
                fun review(response: MockResponse): TraderUiState {
                    server.enqueue(response)
                    vm.retryReceiptDetail(vm.uiState.value)
                    val state = await(vm) { !it.isLoadingInvoiceDetail }
                    assertLookup(server, "/api/mobile/v1/companies/${company.value}/sales/invoices/${invoice.value}")
                    return state
                }
                assertNull(review(json(original.replace(product.value, id('M').value))).selectedInvoiceDetail)
                assertFalse(vm.canExportDocument(vm.uiState.value, TraderScreen.RECEIPT))
                val refreshed = review(json(original))
                val posted = requireNotNull(refreshed.selectedInvoiceDetail)
                val document = com.example.ui.screens.ReviewedReceipt(
                    receipt, posted, refreshed.businessInfo, refreshed.language, false
                )
                assertEquals("Buyer", document.customer)
                assertFalse(document.text.contains("Layla"))
                assertTrue(document.text.contains("Beans"))
                assertTrue(document.text.contains("posted unit"))
                assertEquals(0, BigDecimal("200.00").compareTo(document.amounts.subtotalExact))
                assertEquals(0, BigDecimal("35.00").compareTo(document.amounts.taxExact))
                assertTrue(vm.canExportDocument(refreshed, TraderScreen.RECEIPT))
                fun verified(body: String): Boolean {
                    server.enqueue(json(body))
                    val check = vm.viewModelScope.async { vm.verifyReceiptExport(vm.uiState.value) }
                    await(vm) { check.isCompleted }
                    assertLookup(server, "/api/mobile/v1/companies/${company.value}/sales/invoices/${invoice.value}")
                    return runBlocking { check.await() }
                }
                assertTrue(verified(original))
                assertFalse(verified(original.replace("Buyer", "Different buyer")))
                assertFalse(verified(original.replace("Beans", "Different product")))
                assertFalse(verified(original.replace("posted unit", "Different unit")))
                if (!partial) assertFalse(verified(original.replace("PAID_CASH", "PAID")))
                assertFalse(verified(original.replace(subtotal, if (mixed) "200.00" else "217.50")))
                assertFalse(verified(original.replace(party, id('T').value)))
                assertFalse(verified(original.replace("INV-100", "INV-101")))
                assertFalse(verified(original.replace("\"currency_minor_units\":2", "\"currency_minor_units\":3")))
                assertFalse(verified(original.replace("\"tax_rate\":\"17.5\"", "\"tax_rate\":\"0\"")))
                assertFalse(verified(original.replace(product.value, id('M').value)))
                assertFalse(verified(original.replace("\"quantity\":\"1\"", "\"quantity\":\"2\"")))
                assertFalse(verified(original.replace("\"unit_price\":\"$firstPrice\"", "\"unit_price\":\"9.99\"")))
                assertFalse(verified(original.replace("\"line_total\":\"117.50\"", "\"line_total\":\"9.99\"")))
                assertFalse(verified(original.replace("\"paid\":\"$paid\",\"remaining\":\"$due\"",
                    "\"paid\":\"3.00\",\"remaining\":\"232.00\"").replace(paymentStatus, "PARTIAL")))
                assertTrue(verified(original))
                val denied = review(json("{}").setResponseCode(403))
                assertTrue(denied.invoiceAccessDenied)
                assertNull(denied.selectedInvoiceDetail)
                assertFalse(vm.canExportDocument(denied, TraderScreen.RECEIPT))
                assertEquals(receipt, vm.uiState.value.activeReceipt)
                assertEquals(1, db.outboxDao().eventCount())
                val retained = requireNotNull(storage.getRecord(company, actor, device, ClientUuid.parse(event)))
                assertEquals(OutboxStatus.CONFIRMED, retained.status)
                assertEquals(digest, retained.payloadDigest)
            } finally {
                vm.viewModelScope.cancel()
                repo.close()
            }
        }
    }

    private val saleGrants = setOf("sales.invoice.create", "sales.invoice.post", "money.receipt.create", "money.receipt.allocate")

    private fun absence(event: String) = """{"company_id":"${company.value}","client_event_id":"$event","status":"unknown","payload_digest":null,"official_invoice":null,"conflict":null,"queried_at":"2026-12-02T08:00:00Z"}"""

    private fun onlineIntent() =
        OnlineSaleIntentProfile(
            actorId = actor, clientEventId = ClientUuid.random(), companyId = company, deviceId = device,
            currency = "JOD", currencyMinorUnits = 2, customerId = ServerUlid.parse("01JMB000000000000000000005"),
            warehouseId = ServerUlid.parse("01JMB000000000000000000003"),
            payment = OnlineSaleIntentPayment("full", "cash", ServerUlid.parse("01JMB000000000000000000004"),
                MoneyAmount.fromNonnegativeString("10.000000")),
            lines = listOf(OnlineSaleIntentLine(product, productUnit,
                PositiveDecimalQuantity.fromPositiveString("1.000000"),
                PositiveDecimalQuantity.fromPositiveString("1.250000"),
                MoneyAmount.fromNonnegativeString("8.000000"), null, TaxPercentage("0.000000"), false))
        )

    // Stop at the durable capture boundary, before a coordinator can send anything.
    private fun interruptedSale(file: File, tender: Boolean = true): OnlineSaleIntentProfile {
        val intent = onlineIntent()
        withDatabase(file) { db ->
            outbox(db).captureOnlineSaleIntent(company, actor, device, 2, intent,
                localTender = if (tender) "20.00" to "10.00" else null)
            assertEquals(1, db.outboxDao().eventCount())
        }
        return intent
    }

    @Test
    fun unguardedSubmissionStillParksAForbiddenEventCollision() = withFixture { server, file ->
        val intent = interruptedSale(file)
        withDatabase(file) { db ->
            val storage = outbox(db)
            val origin = "http://127.0.0.1:${server.port}"
            val coordinator = com.example.data.mobile.sync.SaleSyncCoordinatorImpl(storage,
                HttpSaleSyncGateway(OkHttpTransport(origin, allowHttpLoopback = true), origin) { token })
            server.enqueue(json(absence(intent.clientEventId.value)))
            server.enqueue(json("""{"error":{"code":"FORBIDDEN","message":"Denied"}}""").setResponseCode(403))
            val batch = coordinator.synchronizeScope(company, actor, device, batchSize = 1, onlyEventId = intent.clientEventId)
            assertEquals(1, batch.conflictCount)
            assertEquals(OutboxStatus.CONFLICT, storage.getRecord(company, actor, device, intent.clientEventId)!!.status)
            assertFalse(storage.isQueueLocked(company, actor, device))
            assertEquals(2, server.requestCount)
        }
    }

    private fun salePermissionDenied() =
        json("""{"error":{"code":"SALE_PERMISSION_DENIED","message":"Action is unauthorized."}}""").setResponseCode(403)

    @Test
    fun deniedRetryLookupReleasesClaimWithoutPosting() = verifyAmbiguousDenial(onPost = false)

    @Test
    fun ambiguousRetryPostCannotBeReopenedByAnotherAbsence() = verifyAmbiguousDenial(onPost = true)

    private fun verifyAmbiguousDenial(onPost: Boolean) = withFixture { server, file ->
        val intent = interruptedSale(file)
        val id = intent.clientEventId
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, grants = saleGrants)
            try {
                server.enqueue(json(absence(id.value)))
                val offer = checkNotNull(runBlocking { repo.checkHeldSaleForRecovery(id.value).getOrThrow() }.retry)
                if (onPost) server.enqueue(json(absence(id.value)))
                server.enqueue(json("""{"error":{"code":"FORBIDDEN","message":"Action is unauthorized."}}""").setResponseCode(403))
                val held = runBlocking { repo.retryHeldSale(offer).getOrThrow() }
                assertEquals("conflict", held.outboxStatus)
                assertNull(repo.deniedSaleRetryEventId)
                assertNull(storage.getRecord(company, actor, device, id)!!.deliveryState.claimToken)
                assertEquals("GET", take(server).method)
                if (onPost) assertEquals("GET", take(server).method)
                assertEquals(if (onPost) "POST" else "GET", take(server).method)
                assertTrue(runBlocking { repo.retryHeldSale(offer) }.isFailure)
            } finally { repo.close() }
            val renewed = repository(server, storage, scope = auth.copy(generation = 2), grants = saleGrants)
            try {
                server.enqueue(json(absence(id.value)))
                assertNull(runBlocking { renewed.checkHeldSaleForRecovery(id.value).getOrThrow() }.retry)
                assertEquals("GET", take(server).method)
                // Even a parked online event may be confirmed by a matching receipt, without replay.
                server.enqueue(json(status(id.value, intent.computePayloadDigest().value)))
                val confirmed = runBlocking { renewed.checkHeldSaleStatus(id.value).getOrThrow() }
                assertEquals("CONFIRMED", confirmed.outboxStatus)
                assertEquals("GET", take(server).method)
                assertEquals(if (onPost) 5 else 4, server.requestCount)
            } finally { renewed.close() }
        }
    }

    @Test
    fun firstAndRepeatedPostDenialsKeepOneSaleUntilExplicitAuthorizedRetry() = withFixture { server, file ->
        val intent = withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                await(vm) { !it.isPaymentUnverifiedHold }
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                assertEquals("GET", take(server).method)
                val item = repo.getProducts().single()
                vm.addProductToBasket(item, 1)
                vm.selectSaleLineTax(item.id, null)
                vm.updateCashInputText("20.00")
                val id = ClientUuid.parse(vm.uiState.value.currentSaleClientEventId)
                server.enqueue(json(absence(id.value)))
                server.enqueue(salePermissionDenied())
                vm.completeCashSale()
                val held = await(vm) { it.isPaymentUnverifiedHold && !it.isSubmittingSale }
                assertEquals("unknown_ack", held.activeReceipt?.outboxStatus)
                assertTrue(held.isSaleRetryDenied)
                assertEquals("GET", take(server).method)
                val original = storage.getRecord(company, actor, device, id)!!
                val profile = OnlineSaleIntentProfile.fromStrictJson(StrictJsonParser.parseObject(original.payloadBytes.decodeToString()))
                assertEquals(profile.toWireRequestJson(), take(server).body.readUtf8())
                server.enqueue(json(absence(id.value)))
                vm.checkHeldSaleStatus()
                assertNull(await(vm) { !it.isSubmittingSale }.heldSaleRetry)
                assertEquals("GET", take(server).method)
                assertEquals(4, server.requestCount)
                profile
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
        verifyRetryDenial(server, file, intent)
    }

    @Test
    fun deniedRetryPostRequiresRenewedGrantsAndFreshChecks() = withFixture { server, file ->
        verifyRetryDenial(server, file, interruptedSale(file))
    }

    private fun verifyRetryDenial(server: MockWebServer, file: File, intent: OnlineSaleIntentProfile) {
        val start = server.requestCount
        val id = intent.clientEventId
        val digest = intent.computePayloadDigest().value
        val path = "/api/mobile/v2/companies/${company.value}/offline-events/${id.value}/status"
        withDatabase(file) { db ->
            val storage = outbox(db)
            val original = storage.getRecord(company, actor, device, id)!!
            val tender = checkNotNull(storage.loadLocalTender(company, actor, device, id, digest))
            assertEquals(0, BigDecimal("20.00").compareTo(tender.first.toBigDecimal()))
            assertEquals(0, BigDecimal("10.00").compareTo(tender.second.toBigDecimal()))
            fun review(repo: ProductionTraderRepository): HeldSaleRetry? {
                server.enqueue(json(absence(id.value)))
                val result = runBlocking { repo.checkHeldSaleForRecovery(id.value).getOrThrow() }
                assertLookup(server, path)
                return result.retry
            }
            val repo = repository(server, storage, scope = auth.copy(generation = 2), grants = saleGrants)
            try {
                val choice = checkNotNull(review(repo))
                server.enqueue(json(absence(id.value)))
                server.enqueue(salePermissionDenied())
                runBlocking { repo.retryHeldSale(choice).getOrThrow() }
                assertLookup(server, path)
                assertEquals(intent.toWireRequestJson(), take(server).body.readUtf8())
                val retained = storage.getRecord(company, actor, device, id)!!
                assertEquals(OutboxStatus.UNKNOWN_ACK, retained.status)
                assertNull(retained.deliveryState.claimToken)
                assertNull(retained.deliveryState.claimExpiresAt)
                assertTrue(original.payloadBytes.contentEquals(retained.payloadBytes))
                assertEquals(tender, storage.loadLocalTender(company, actor, device, id, digest))
                assertFalse(storage.isQueueLocked(company, actor, device))
                assertTrue(runBlocking { repo.retryHeldSale(choice) }.isFailure)
                val origin = "http://127.0.0.1:${server.port}"
                val coordinator = com.example.data.mobile.sync.SaleSyncCoordinatorImpl(storage,
                    HttpSaleSyncGateway(OkHttpTransport(origin, allowHttpLoopback = true), origin) { token })
                coordinator.synchronizeScope(company, actor, device, batchSize = 1, onlyEventId = id)
                assertEquals(start + 3, server.requestCount)
                assertNull(review(repo)) // Own-event access cannot renew denied posting grants.
                assertEquals(start + 4, server.requestCount)
            } finally { repo.close() }

            val restricted = repository(server, storage, scope = auth.copy(generation = 3),
                grants = saleGrants - "sales.invoice.post")
            val vm = TraderViewModel(restricted)
            try {
                assertTrue(await(vm) { it.activeReceipt != null }.isSaleRetryDenied)
                server.enqueue(json(absence(id.value)))
                vm.checkHeldSaleStatus()
                val held = await(vm) { !it.isSubmittingSale }
                assertLookup(server, path)
                assertTrue(held.isSaleRetryDenied)
                assertNull(held.heldSaleRetry)
                assertTrue(held.checkoutErrorEn.orEmpty().contains("permission"))
                assertTrue(held.checkoutErrorAr.orEmpty().contains("صلاحية"))
                assertEquals(start + 5, server.requestCount)
            } finally { vm.viewModelScope.cancel(); restricted.close() }
            val renewed = repository(server, storage, scope = auth.copy(generation = 4), grants = saleGrants)
            try {
                val choice = checkNotNull(review(renewed))
                server.enqueue(json(absence(id.value)))
                server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))
                server.enqueue(json(status(id.value, digest)))
                val receipt = runBlocking { renewed.retryHeldSale(choice).getOrThrow() }
                assertLookup(server, path)
                val request = take(server)
                assertEquals("POST", request.method)
                assertEquals(intent.toWireRequestJson(), request.body.readUtf8())
                assertLookup(server, path)
                assertEquals("CONFIRMED", receipt.outboxStatus)
                assertEquals(start + 9, server.requestCount)
                assertTrue(original.payloadBytes.contentEquals(storage.getRecord(company, actor, device, id)!!.payloadBytes))
                assertEquals(1, db.outboxDao().eventCount())
            } finally { renewed.close() }
        }
    }

    @Test
    fun lockedEmptyQueueRejectsOnlineCaptureInsideRoom() = withFixture { _, file ->
        withDatabase(file) { db ->
            val storage = outbox(db)
            val intent = onlineIntent()
            storage.lockQueueOnAuthDenied(company, actor, device, "MEMBERSHIP_DENIED")
            val result = storage.captureOnlineSaleIntent(company, actor, device, 2, intent,
                requireNoOtherHeldSale = true, localTender = "20.00" to "10.00")
            assertTrue(result is com.example.data.mobile.outbox.CaptureResult.ScopeRejected)
            assertEquals(0, db.outboxDao().eventCount())
            assertTrue(storage.isQueueLocked(company, actor, device))
            assertFalse(storage.isQueueLocked(company, actor, ClientUuid.random()))
        }
    }

    @Test
    fun restoredMembershipCannotOpenPaymentOrCaptureAgainstLockedEmptyQueue() = withFixture { server, file ->
        withDatabase(file) { db -> outbox(db).lockQueueOnAuthDenied(company, actor, device, "MEMBERSHIP_DENIED") }
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, scope = auth.copy(generation = 2), grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                await(vm) { !it.isSubmittingSale }
                server.enqueue(json(catalog(null, "10.00")))
                runBlocking { repo.refreshProducts().getOrThrow() }
                take(server)
                val item = repo.getProducts().single().copy(taxRateExact = BigDecimal.ZERO, taxRateId = null)
                vm.addProductToBasket(item)
                vm.selectSaleLineTax(item.id, null)
                vm.navigateTo(TraderScreen.CASH_PAYMENT)
                val blocked = vm.uiState.value
                assertFalse(blocked.currentScreen == TraderScreen.CASH_PAYMENT)
                assertTrue(blocked.checkoutErrorEn.orEmpty().contains("manager"))
                assertTrue(blocked.checkoutErrorAr.orEmpty().contains("المدير"))
                assertNull(blocked.activeReceipt)
                assertEquals(1, blocked.basket.size)
                vm.updateCashInputText("10.00")
                vm.completeCashSale()
                assertFalse(vm.uiState.value.isSubmittingSale)
                assertEquals(blocked.basket, vm.uiState.value.basket)
                val sale = InvoiceRecord(id = blocked.currentSaleClientEventId, invoiceNumber = 1,
                    timestamp = "2026-12-02T08:00:00Z", items = listOf(BasketItem(item, 1)),
                    subtotalExact = BigDecimal("10.00"), discountExact = BigDecimal.ZERO,
                    netTotalExact = BigDecimal("10.00"), cashReceivedExact = BigDecimal("10.00"),
                    changeReturnedExact = BigDecimal.ZERO, remainingDebitExact = BigDecimal.ZERO,
                    customerNote = "", cashierNameAr = "Owner", cashierNameEn = "Owner",
                    isPaidInFull = true, clientEventId = blocked.currentSaleClientEventId)
                assertTrue(runBlocking { repo.recordSale(sale) }.isFailure)
                assertTrue(storage.isQueueLocked(company, actor, device))
                assertEquals(0, db.outboxDao().eventCount())
                assertEquals(1, server.requestCount)
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
    }

    @Test
    fun revokedMembershipDuringGuardedRetryKeepsLockedSaleAfterSignIn() = withFixture { server, file ->
        val intent = interruptedSale(file)
        val id = intent.clientEventId
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, grants = saleGrants)
            try {
                server.enqueue(json(absence(id.value)))
                val choice = runBlocking { repo.checkHeldSaleForRecovery(id.value).getOrThrow().retry!! }
                server.enqueue(json(absence(id.value)))
                server.enqueue(json("""{"error":{"code":"FORBIDDEN_TENANT_MISMATCH","message":"Denied"}}""").setResponseCode(403))
                runBlocking { repo.retryHeldSale(choice).getOrThrow() }
                assertTrue(storage.isQueueLocked(company, actor, device))
                assertEquals(OutboxStatus.AUTH_BLOCKED, storage.getRecord(company, actor, device, id)!!.status)
            } finally { repo.close() }
        }
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, scope = auth.copy(generation = 2), grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                val held = await(vm) { !it.isSubmittingSale }
                assertEquals("auth_blocked", held.activeReceipt?.outboxStatus)
                assertEquals(id.value, held.currentSaleClientEventId)
                assertNull(held.heldSaleRetry)
                vm.checkHeldSaleStatus()
                vm.startFreshSale()
                assertFalse(vm.uiState.value.isSubmittingSale)
                assertTrue(vm.uiState.value.isPaymentUnverifiedHold)
                assertEquals(3, server.requestCount)
                assertTrue(storage.isQueueLocked(company, actor, device))
                assertEquals("20.00" to "10.00", storage.loadLocalTender(company, actor, device, id, intent.computePayloadDigest().value))
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
    }

    @Test
    fun interruptedCaptureNeedsTwoVerifiedLookupsAndOneExplicitOriginalPost() = withFixture { server, file ->
        val intent = interruptedSale(file)
        val id = intent.clientEventId
        val digest = intent.computePayloadDigest().value
        val path = "/api/mobile/v2/companies/${company.value}/offline-events/${id.value}/status"
        withDatabase(file) { db ->
            val storage = outbox(db)
            val before = checkNotNull(storage.getRecord(company, actor, device, id))
            assertEquals(OutboxStatus.PENDING, before.status)
            val repo = repository(server, storage, grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                assertNull(await(vm) { it.activeReceipt != null }.heldSaleRetry)
                assertEquals(0, server.requestCount)
                server.enqueue(json(absence(id.value)))
                vm.checkHeldSaleStatus()
                val offer = checkNotNull(await(vm) { !it.isSubmittingSale }.heldSaleRetry)
                assertLookup(server, path)
                assertEquals(1, server.requestCount)
                assertEquals(before.deliveryState, storage.getRecord(company, actor, device, id)!!.deliveryState)
                server.enqueue(json(absence(id.value)))
                server.enqueue(MockResponse().setResponseCode(201).setBody("{}"))
                server.enqueue(json(status(id.value, digest)))
                vm.retryHeldSale(offer)
                vm.retryHeldSale(offer)
                val receipt = checkNotNull(await(vm) { it.currentScreen == TraderScreen.RECEIPT }.activeReceipt)
                assertLookup(server, path)
                val post = take(server)
                assertEquals("POST", post.method)
                assertEquals("/api/mobile/v2/companies/${company.value}/sales/online-cash", post.path)
                assertEquals("Bearer $token", post.getHeader("Authorization"))
                assertEquals(intent.toWireRequestJson(), post.body.readUtf8())
                assertLookup(server, path)
                vm.retryHeldSale(offer)
                assertTrue(runBlocking { repo.retryHeldSale(offer) }.isFailure)
                assertEquals(4, server.requestCount)
                assertEquals(1, db.outboxDao().eventCount())
                val after = checkNotNull(storage.getRecord(company, actor, device, id))
                assertEquals(OutboxStatus.CONFIRMED, after.status)
                assertTrue(before.payloadBytes.contentEquals(after.payloadBytes))
                assertEquals(digest, receipt.salePayloadDigest)
                assertEquals(invoice.value, receipt.serverInvoiceUlid)
                assertEquals(payment.value, receipt.serverPaymentUlid)
                assertEquals(BigDecimal("20.00"), receipt.cashReceivedExact)
                assertEquals(BigDecimal("10.00"), receipt.changeReturnedExact)
                assertEquals("20.00" to "10.00", storage.loadLocalTender(company, actor, device, id, digest))
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
    }

    @Test
    fun malformedDisabledAndMismatchedLookupsNeverPermitOrDispatchRetry() = withFixture { server, file ->
        val intent = interruptedSale(file)
        val id = intent.clientEventId.value
        val raw = absence(id)
        val digest = intent.computePayloadDigest().value
        withDatabase(file) { db ->
            val repo = repository(server, outbox(db), grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                await(vm) { it.activeReceipt != null }
                val invalid = listOf(
                    404 to raw, 503 to "{}", 200 to status(id), 200 to raw.replace(id, ClientUuid.random().value),
                    200 to raw.replace(company.value, actor.value), 200 to raw.replace("2026-12-02", "2026-02-31"),
                    200 to raw.replace("\"conflict\":null", "\"conflict\":{}"),
                    200 to raw.replace("\"payload_digest\":null", "\"payload_digest\":\"$digest\""),
                    200 to raw.replace("\"official_invoice\":null", "\"official_invoice\":{}"),
                    200 to raw.replace("\"conflict\":null,", ""),
                    200 to raw.replace("\"status\"", "\"device_id\":\"${ClientUuid.random().value}\",\"status\"")
                )
                for ((code, body) in invalid) {
                    val start = server.requestCount
                    server.enqueue(json(body).setResponseCode(code))
                    vm.checkHeldSaleStatus()
                    assertNull(await(vm) { !it.isSubmittingSale }.heldSaleRetry)
                    server.enqueue(json(raw))
                    vm.checkHeldSaleStatus()
                    val offer = checkNotNull(await(vm) { !it.isSubmittingSale }.heldSaleRetry)
                    server.enqueue(json(body).setResponseCode(code))
                    vm.retryHeldSale(offer)
                    val held = await(vm) { !it.isSubmittingSale }
                    assertTrue(held.isPaymentUnverifiedHold)
                    assertNull(held.heldSaleRetry)
                    vm.retryHeldSale(offer)
                    assertEquals(start + 3, server.requestCount)
                    repeat(3) { assertEquals("GET", take(server).method) }
                }
                server.enqueue(json(raw))
                vm.checkHeldSaleStatus()
                val offer = checkNotNull(await(vm) { !it.isSubmittingSale }.heldSaleRetry)
                server.enqueue(json(status(id, digest)))
                vm.retryHeldSale(offer)
                assertEquals(invoice.value, await(vm) { it.currentScreen == TraderScreen.RECEIPT }.activeReceipt?.serverInvoiceUlid)
                repeat(2) { assertEquals("GET", take(server).method) }
                assertEquals(3 * invalid.size + 2, server.requestCount)
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
    }

    @Test
    fun failedFirstGetAndLostRetryAckStayHeldUntilStatusResolves() = withFixture { server, file ->
        val intent = interruptedSale(file)
        val id = intent.clientEventId.value
        val digest = intent.computePayloadDigest().value
        withDatabase(file) { db ->
            val storage = outbox(db)
            val coordinator = com.example.data.mobile.sync.SaleSyncCoordinatorImpl(storage,
                HttpSaleSyncGateway(OkHttpTransport("http://127.0.0.1:${server.port}", allowHttpLoopback = true),
                    "http://127.0.0.1:${server.port}") { token })
            server.enqueue(MockResponse().setResponseCode(503))
            coordinator.synchronizeScope(company, actor, device, batchSize = 1, onlyEventId = intent.clientEventId)
            assertEquals("GET", take(server).method)
            assertEquals(OutboxStatus.UNKNOWN_ACK, storage.getRecord(company, actor, device, intent.clientEventId)!!.status)
        }
        withDatabase(file) { db ->
            val repo = repository(server, outbox(db), grants = saleGrants)
            val vm = TraderViewModel(repo)
            try {
                await(vm) { it.activeReceipt != null }
                server.enqueue(json(absence(id)))
                vm.checkHeldSaleStatus()
                val offer = checkNotNull(await(vm) { !it.isSubmittingSale }.heldSaleRetry)
                server.enqueue(json(absence(id)))
                server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                vm.retryHeldSale(offer)
                val held = await(vm) { !it.isSubmittingSale }
                assertNull(held.heldSaleRetry)
                assertEquals("unknown_ack", held.activeReceipt?.outboxStatus)
                vm.retryHeldSale(offer)
                assertEquals(4, server.requestCount)
                assertEquals(listOf("GET", "GET", "POST"), List(3) { take(server).method })
                server.enqueue(json(status(id, digest)))
                vm.checkHeldSaleStatus()
                await(vm) { it.currentScreen == TraderScreen.RECEIPT }
                assertEquals("GET", take(server).method)
                assertEquals(5, server.requestCount)
                assertEquals(1, db.outboxDao().eventCount())
            } finally { vm.viewModelScope.cancel(); repo.close() }
        }
    }

    @Test
    fun heldRetryNeedsFullLiveGrantsSameScopeTenderAndConnection() = withFixture { server, file ->
        val intent = interruptedSale(file)
        val event = intent.clientEventId.value
        withDatabase(file) { db ->
            val storage = outbox(db)
            fun check(repo: ProductionTraderRepository): HeldSaleRetry? {
                server.enqueue(json(absence(event)))
                val result = runBlocking { repo.checkHeldSaleForRecovery(event).getOrThrow() }
                assertEquals("GET", take(server).method)
                return result.retry
            }
            for (missing in saleGrants) {
                val repo = repository(server, storage, grants = saleGrants - missing)
                try { assertNull(check(repo)) } finally { repo.close() }
            }
            var live = auth
            var connected = true
            val repo = repository(server, storage, scopeProvider = { live }, grants = saleGrants, online = { connected })
            try {
                val first = checkNotNull(check(repo))
                val current = checkNotNull(check(repo))
                assertTrue(runBlocking { repo.retryHeldSale(first) }.isFailure)
                assertTrue(runBlocking { repo.retryHeldSale(HeldSaleRetry(event, first.digest)) }.isFailure)
                live = auth.copy(generation = auth.generation + 1)
                assertTrue(runBlocking { repo.retryHeldSale(current) }.isFailure)
                live = auth
                val disconnected = checkNotNull(check(repo))
                connected = false
                assertTrue(runBlocking { repo.retryHeldSale(disconnected) }.isFailure)
                assertNull(check(repo))
                connected = true
                val pilot = checkNotNull(check(repo))
                repo.isOfflineSalesCapabilityEnabled = true
                repo.isNetworkOffline = true
                assertTrue(runBlocking { repo.retryHeldSale(pilot) }.isFailure)
                assertNull(check(repo))
                assertEquals(saleGrants.size + 6, server.requestCount)
                assertEquals(OutboxStatus.PENDING, storage.getRecord(company, actor, device, intent.clientEventId)!!.status)
            } finally { repo.close() }
        }
    }

    @Test
    fun missingTenderOrQueueLockNeverAuthorizesDispatch() = withFixture { server, file ->
        val intent = interruptedSale(file, tender = false)
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, grants = saleGrants)
            try {
                server.enqueue(json(absence(intent.clientEventId.value)))
                val lookup = runBlocking { repo.checkHeldSaleForRecovery(intent.clientEventId.value).getOrThrow() }
                assertFalse(lookup.invoice.hasLocalTenderDetails)
                assertNull(lookup.retry)
                storage.lockQueueOnAuthDenied(company, actor, device, "AUTH_DENIED")
                assertNull(runBlocking { repo.checkHeldSaleForRecovery(intent.clientEventId.value).getOrThrow() }.retry)
                assertEquals(1, server.requestCount)
                assertEquals("GET", take(server).method)
                assertEquals(1, db.outboxDao().eventCount())
            } finally { repo.close() }
        }
    }

    @Test
    fun retryStopsWhenConnectivityDropsDuringTheSecondLookup() = verifyInterruptedRetry(replaceScope = false)

    @Test
    fun retryStopsWhenScopeChangesDuringTheSecondLookup() = verifyInterruptedRetry(replaceScope = true)

    private fun verifyInterruptedRetry(replaceScope: Boolean) = withFixture { server, file ->
        val intent = interruptedSale(file)
        withDatabase(file) { db ->
            val storage = outbox(db)
            val repo = repository(server, storage, grants = saleGrants,
                scopeProvider = { if (replaceScope && server.requestCount >= 2) auth.copy(generation = 2L) else auth },
                online = { replaceScope || server.requestCount < 2 })
            try {
                repeat(2) { server.enqueue(json(absence(intent.clientEventId.value))) }
                val offer = checkNotNull(runBlocking { repo.checkHeldSaleForRecovery(intent.clientEventId.value).getOrThrow() }.retry)
                runBlocking { repo.retryHeldSale(offer) }
                assertEquals(2, server.requestCount)
                repeat(2) { assertEquals("GET", take(server).method) }
                assertEquals(OutboxStatus.UNKNOWN_ACK, storage.getRecord(company, actor, device, intent.clientEventId)!!.status)
                assertTrue(runBlocking { repo.retryHeldSale(offer) }.isFailure)
            } finally { repo.close() }
        }
    }

    @Test
    fun activeClaimCannotBeStolenAndExpiredRetryHonorsFreshRejection() = withFixture { server, file ->
        val intent = interruptedSale(file)
        val event = intent.clientEventId
        val digest = intent.computePayloadDigest().value
        var now = System.currentTimeMillis()
        withDatabase(file) { db ->
            val storage = OutboxRepositoryImpl(db, clock = { now }, payloadCipher = OutboxPayloadCipher(crypto))
            val repo = repository(server, storage, grants = saleGrants)
            repo.clock = { now }
            try {
                fun checkStatus(): HeldSaleRetry? {
                    server.enqueue(json(absence(event.value)))
                    return runBlocking { repo.checkHeldSaleForRecovery(event.value).getOrThrow() }.retry
                }
                val stale = checkNotNull(checkStatus())
                val active = storage.claimNextBatch(company, actor, device, leaseDurationMillis = 30_000L, onlyEventId = event)
                assertTrue(runBlocking { repo.retryHeldSale(stale) }.isFailure)
                assertNull(checkStatus())
                assertEquals(active.claimToken, storage.getRecord(company, actor, device, event)!!.deliveryState.claimToken)
                now += 30_001L
                val expired = checkNotNull(checkStatus())
                server.enqueue(json("""{"company_id":"${company.value}","client_event_id":"${event.value}","payload_digest":"$digest","status":"parked_conflict","official_invoice":null,"conflict":{"resolution_status":"rejected"}}"""))
                val rejected = runBlocking { repo.retryHeldSale(expired).getOrThrow() }
                assertEquals("rejected", rejected.outboxStatus)
                assertNull(checkStatus())
                assertTrue(runBlocking { repo.retryHeldSale(expired) }.isFailure)
                assertEquals(OutboxStatus.REJECTED, storage.getRecord(company, actor, device, event)!!.status)
                assertEquals(5, server.requestCount)
                repeat(5) { assertEquals("GET", take(server).method) }
                assertEquals("20.00" to "10.00", storage.loadLocalTender(company, actor, device, event, digest))
            } finally { repo.close() }
        }
    }

    private fun repository(
        server: MockWebServer,
        outbox: OutboxRepositoryImpl,
        precision: Int = 2,
        scope: CurrentAuthScope = auth,
        baseCurrency: String = "JOD",
        scopeProvider: () -> CurrentAuthScope? = { scope },
        dispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
        online: () -> Boolean = { true },
        grants: Set<String> = setOf("customers.view")
    ): ProductionTraderRepository {
        val origin = "http://127.0.0.1:${server.port}"
        val transport = OkHttpTransport(origin, allowHttpLoopback = true, readTimeoutMs = 1500, callTimeoutMs = 3000)
        return ProductionTraderRepository.forTesting(
            apiClient = MobileMerchantApiClient(transport, origin) { scope.token },
            companyId = scope.companyId, actorId = scope.actorId, deviceId = scope.deviceId,
            authScopeProvider = scopeProvider,
            ioDispatcher = dispatcher,
            merchantReadClient = MerchantReadClient(transport, origin, allowHttpLoopback = true,
                tokenProvider = MerchantReadTokenProvider { _, _ -> scope.token }),
            baseCurrency = baseCurrency, currencyMinorUnits = precision, outboxRepository = outbox,
            saleSyncGateway = HttpSaleSyncGateway(transport, origin) { scope.token },
            permissions = grants,
            bootstrapTaxes = listOf(inclusive, exclusive), partialPaymentOnline = online
        )
    }

    private fun withFixture(body: (MockWebServer, File) -> Unit) {
        val dbFile = File(context.filesDir, "sale-recovery-${ClientUuid.random().value}.db")
        MockWebServer().use { server ->
            server.start()
            try {
                body(server, dbFile)
            } finally {
                context.deleteDatabase(dbFile.absolutePath)
            }
        }
    }

    private fun <T> withDatabase(file: File, body: (OutboxDatabase) -> T): T {
        val db = OutboxDatabase.buildDatabase(context, file.absolutePath, allowMainThreadQueries = true)
        return try {
            body(db)
        } finally {
            db.close()
        }
    }
    private fun outbox(db: OutboxDatabase) = OutboxRepositoryImpl(db, payloadCipher = OutboxPayloadCipher(crypto))
    private fun id(suffix: Char) = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789$suffix")
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun take(server: MockWebServer) = checkNotNull(server.takeRequest(4, TimeUnit.SECONDS))

    private fun assertLookup(server: MockWebServer, statusPath: String) {
        val request = take(server)
        assertEquals("GET", request.method)
        assertEquals(statusPath, request.path)
        assertEquals("Bearer $token", request.getHeader("Authorization"))
    }

    private fun await(vm: TraderViewModel, ready: (TraderUiState) -> Boolean): TraderUiState {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        do {
            ShadowLooper.idleMainLooper()
            val state = vm.uiState.value
            if (ready(state)) return state
            Thread.sleep(5)
        } while (System.nanoTime() < deadline)
        error("Checkout state did not settle")
    }

    private fun status(eventId: String, digest: String? = null, grandTotal: String = "10.000000"): String {
        val official = if (digest == null) "null" else """
            {"invoice_id":"${invoice.value}","payment_id":"${payment.value}","grand_total":"$grandTotal",
             "invoice_number":"INV-100","payment_receipt_number":"REC-100","posted_at":"2026-11-25T08:00:00Z"}
        """.trimIndent()
        return """
            {"company_id":"${company.value}","actor_id":"${actor.value}","device_id":"${device.value}",
             "client_event_id":"$eventId","status":"${if (digest == null) "unknown" else "posted"}",
             "payload_digest":${digest?.let { "\"$it\"" } ?: "null"},"official_invoice":$official}
        """.trimIndent()
    }

    private fun catalog(tax: BootstrapTax?, price: String = "1.234567") = """
        {"company_id":"${company.value}","catalog_snapshot_version":"1","generated_at":"2026-11-25T08:00:00Z",
         "has_more":false,"next_cursor":null,"products":[{
           "id":"${product.value}","sku":"A","barcode":null,"name":"Coffee","unit_price":"$price",
           "tax_rate_id":${tax?.let { "\"${it.id.value}\"" } ?: "null"},"tax_rate":${tax?.let { "\"${it.rate.value}\"" } ?: "null"},
           "is_tracked":true,"available_quantity":"100.000000","base_unit":{"id":"${unit.value}","code":"kg","name":"kg"},
           "default_unit":{"product_unit_id":"${productUnit.value}","unit_id":"${unit.value}",
                           "conversion_to_base":"1.000000","sale_price":"$price"},"units":[]
         }]}
    """.trimIndent()

    private fun history() = """
        {"company_id":"${company.value}","count":1,"has_more":false,"next_cursor":null,"invoices":[{
          "id":"${invoice.value}","invoice_number":"INV-100","status":"posted",
          "customer_id":"01JMB000000000000000000005","customer_name":"Walk-in","date":"2026-11-25",
          "subtotal":"10.00","discount":"0.00","tax":"0.00","total":"10.00","paid":"10.00","remaining":"0.00",
          "currency":"JOD","currency_minor_units":2,"payment_status":"PAID_CASH","created_at":"2026-11-25T08:00:00Z"
        }]}
    """.trimIndent()

    @Test
    fun displayMetadata_survivesReopen_andRejectsRelabelledCiphertext() {
        withFixture { _, file ->
            val eventId = ClientUuid.random()
            val digest = "sha256:" + "1".repeat(64)
            val hint = com.example.data.mobile.outbox.HeldSaleLineDisplayMetadata(
                product.value, productUnit.value, "شاي", "Tea", "صندوق", "BOX"
            )
            withDatabase(file) { db ->
                outbox(db).saveHeldSaleDisplayMetadata(company, actor, device, eventId, digest, listOf(hint))
            }
            withDatabase(file) { db ->
                val repository = outbox(db)
                assertEquals(listOf(hint), repository.loadHeldSaleDisplayMetadata(company, actor, device, eventId, digest))
                // Rewrite each indexed binding so the SELECT succeeds. AEAD must still reject the blob.
                val bindings = listOf(
                    Triple("company_id", company.value, id('Z').value),
                    Triple("actor_id", actor.value, id('Y').value),
                    Triple("device_id", device.value, ClientUuid.random().value),
                    Triple("client_event_id", eventId.value, ClientUuid.random().value),
                    Triple("payload_digest", digest, "sha256:" + "2".repeat(64))
                )
                bindings.forEach { (column, original, changed) ->
                    db.openHelper.writableDatabase.execSQL("UPDATE outbox_display_metadata SET $column = ?", arrayOf(changed))
                    assertTrue(repository.loadHeldSaleDisplayMetadata(
                        ServerUlid.parse(if (column == "company_id") changed else company.value),
                        ServerUlid.parse(if (column == "actor_id") changed else actor.value),
                        ClientUuid.parse(if (column == "device_id") changed else device.value),
                        ClientUuid.parse(if (column == "client_event_id") changed else eventId.value),
                        if (column == "payload_digest") changed else digest
                    ).isEmpty())
                    db.openHelper.writableDatabase.execSQL("UPDATE outbox_display_metadata SET $column = ?", arrayOf(original))
                    assertEquals(listOf(hint), repository.loadHeldSaleDisplayMetadata(company, actor, device, eventId, digest))
                }
            }
        }
    }

    @Test
    fun coldHeldSaleRecovery_preservesSelectedPackagingLabel_neverGuessesCatalogDefaultByProductId() {
        val pieceUnitId = id('W')
        val pieceProductUnitId = id('P')
        val boxUnitId = id('B')
        val boxProductUnitId = id('X')

        fun boxDefaultCatalog(): String = """
            {"company_id":"${company.value}","catalog_snapshot_version":"1","generated_at":"2026-11-25T08:00:00Z",
             "has_more":false,"next_cursor":null,"products":[{
               "id":"${product.value}","sku":"TEA-1","barcode":"625100000001","name":"Tea",
               "unit_price":"10.000000","tax_rate_id":null,"tax_rate":null,
               "is_tracked":true,"available_quantity":"50.000000",
               "base_unit":{"id":"${pieceUnitId.value}","code":"pc","name":"قطعة"},
               "default_unit":{"product_unit_id":"${boxProductUnitId.value}","unit_id":"${boxUnitId.value}",
                               "conversion_to_base":"6.000000","sale_price":"60.000000"},
               "units":[
                 {"product_unit_id":"${pieceProductUnitId.value}","unit_id":"${pieceUnitId.value}","code":"pc","name":"قطعة",
                  "conversion_to_base":"1.000000","is_base":true,"is_default_sale":false,"sale_price":"10.000000"},
                 {"product_unit_id":"${boxProductUnitId.value}","unit_id":"${boxUnitId.value}","code":"box","name":"صندوق",
                  "conversion_to_base":"6.000000","is_base":false,"is_default_sale":true,"sale_price":"60.000000"}
               ]
             }]}
        """.trimIndent()

        fun pieceDefaultCatalog(): String = """
            {"company_id":"${company.value}","catalog_snapshot_version":"2","generated_at":"2026-11-25T09:00:00Z",
             "has_more":false,"next_cursor":null,"products":[{
               "id":"${product.value}","sku":"TEA-1","barcode":"625100000001","name":"Tea",
               "unit_price":"12.000000","tax_rate_id":null,"tax_rate":null,
               "is_tracked":true,"available_quantity":"50.000000",
               "base_unit":{"id":"${pieceUnitId.value}","code":"pc","name":"قطعة"},
               "default_unit":{"product_unit_id":"${pieceProductUnitId.value}","unit_id":"${pieceUnitId.value}",
                               "conversion_to_base":"1.000000","sale_price":"12.000000"},
               "units":[
                 {"product_unit_id":"${pieceProductUnitId.value}","unit_id":"${pieceUnitId.value}","code":"pc","name":"قطعة",
                  "conversion_to_base":"1.000000","is_base":true,"is_default_sale":true,"sale_price":"12.000000"}
               ]
             }]}
        """.trimIndent()

        withFixture { server, file ->
            val eventId = ClientUuid.random()
            val statusPath = "/api/mobile/v2/companies/${company.value}/offline-events/${eventId.value}/status"
            val savedDigest = withDatabase(file) { db ->
                val outbox = outbox(db)
                val repo = repository(server, outbox, precision = 2, baseCurrency = "ILS", grants = saleGrants)
                try {
                    server.enqueue(json(boxDefaultCatalog()))
                    runBlocking { repo.refreshProducts().getOrThrow() }
                    take(server)

                    val boxProduct = repo.getProducts().single()
                    assertEquals(boxProductUnitId.value, boxProduct.productUnitId)
                    assertEquals("صندوق", boxProduct.unitAr)
                    assertEquals("box", boxProduct.unitEn)

                    val boxItem = BasketItem(boxProduct.copy(taxRateExact = BigDecimal.ZERO), BigDecimal.ONE)
                    val sale = InvoiceRecord(
                        id = eventId.value,
                        invoiceNumber = 1,
                        timestamp = "2026-11-25T08:00:00Z",
                        items = listOf(boxItem),
                        subtotalExact = BigDecimal("60.00"),
                        discountExact = BigDecimal.ZERO,
                        netTotalExact = BigDecimal("60.00"),
                        cashReceivedExact = BigDecimal("60.00"),
                        changeReturnedExact = BigDecimal.ZERO,
                        customerNote = "",
                        cashierNameAr = "Owner",
                        cashierNameEn = "Owner",
                        isPaidInFull = true,
                        remainingDebitExact = BigDecimal.ZERO,
                        clientEventId = eventId.value,
                        currency = "ILS",
                        currencyMinorUnits = 2,
                        taxExact = BigDecimal.ZERO
                    )
                    server.enqueue(json(status(eventId.value)))
                    server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
                    val held = runBlocking { repo.recordSale(sale) }.getOrThrow()
                    assertEquals(statusPath, take(server).path)
                    assertEquals("POST", take(server).method)
                    held.salePayloadDigest!!
                } finally {
                    repo.close()
                }
            }

            // Reopen with empty catalog -> preserves scoped retained Box label
            withDatabase(file) { db ->
                val outbox = outbox(db)
                val repoCold = repository(server, outbox, precision = 2, baseCurrency = "ILS")
                try {
                    val coldRestored = checkNotNull(runBlocking { repoCold.restoreHeldSale() }.getOrThrow())
                    val lineProduct = coldRestored.items.single().product
                    assertEquals(boxProductUnitId.value, lineProduct.productUnitId)
                    assertEquals("صندوق", lineProduct.unitAr)
                    assertEquals("box", lineProduct.unitEn)
                } finally {
                    repoCold.close()
                }

                // Fresh repo where catalog default already changed to Piece BEFORE restore -> STILL recovers Box label
                val repoMismatched = repository(server, outbox, precision = 2, baseCurrency = "ILS")
                try {
                    server.enqueue(json(pieceDefaultCatalog()))
                    runBlocking { repoMismatched.refreshProducts().getOrThrow() }
                    take(server)
                    val warmMismatched = checkNotNull(runBlocking { repoMismatched.restoreHeldSale() }.getOrThrow())
                    assertEquals("صندوق", warmMismatched.items.single().product.unitAr)
                    assertEquals("box", warmMismatched.items.single().product.unitEn)
                } finally {
                    repoMismatched.close()
                }

                // Tampering digest on display metadata fails closed -> honest unknown label, never Piece
                db.openHelper.writableDatabase.execSQL(
                    "UPDATE outbox_display_metadata SET payload_digest = ? WHERE company_id = ? AND client_event_id = ?",
                    arrayOf("sha256:" + "0".repeat(64), company.value, eventId.value)
                )
                val repoTampered = repository(server, outbox, precision = 2, baseCurrency = "ILS")
                try {
                    server.enqueue(json(pieceDefaultCatalog()))
                    runBlocking { repoTampered.refreshProducts().getOrThrow() }
                    take(server)
                    val tamperedHintRestored = checkNotNull(runBlocking { repoTampered.restoreHeldSale() }.getOrThrow())
                    val tamperedProd = tamperedHintRestored.items.single().product
                    assertEquals(boxProductUnitId.value, tamperedProd.productUnitId)
                    assertFalse(tamperedProd.unitAr == "قطعة")
                    assertFalse(tamperedProd.unitEn == "pc")
                    assertTrue(tamperedProd.unitEn.contains("Unknown unit"))
                    assertTrue(tamperedProd.unitEn.contains(boxProductUnitId.value.takeLast(6)))
                    assertEquals(savedDigest, tamperedHintRestored.salePayloadDigest)
                } finally {
                    repoTampered.close()
                }

                // Removing display metadata row also refuses to guess Piece from current catalog
                db.openHelper.writableDatabase.execSQL(
                    "DELETE FROM outbox_display_metadata WHERE company_id = ? AND client_event_id = ?",
                    arrayOf(company.value, eventId.value)
                )
                val repoUnhinted = repository(server, outbox, precision = 2, baseCurrency = "ILS")
                try {
                    server.enqueue(json(pieceDefaultCatalog()))
                    runBlocking { repoUnhinted.refreshProducts().getOrThrow() }
                    take(server)
                    val unhintedRestored = checkNotNull(runBlocking { repoUnhinted.restoreHeldSale() }.getOrThrow())
                    val unhintedProd = unhintedRestored.items.single().product
                    assertEquals(boxProductUnitId.value, unhintedProd.productUnitId)
                    assertFalse(unhintedProd.unitAr == "صندوق")
                    assertFalse(unhintedProd.unitAr == "قطعة")
                    assertFalse(unhintedProd.unitEn == "pc")
                    assertTrue(unhintedProd.unitEn.contains("Unknown unit"))
                    assertTrue(unhintedProd.unitEn.contains(boxProductUnitId.value.takeLast(6)))
                } finally {
                    repoUnhinted.close()
                }
            }
        }
    }
}

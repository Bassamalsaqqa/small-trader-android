package com.example.data

import android.content.Context
import android.os.Looper
import android.util.AtomicFile
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.contract.*
import com.example.data.mobile.contract.v2.*
import com.example.data.mobile.merchantread.MerchantReadAdapter
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.data.mobile.merchantread.MerchantReadTokenProvider
import com.example.data.mobile.merchantread.ShiftCloseResponse
import com.example.data.mobile.offline.RestrictedOfflineBootstrapStore
import com.example.data.mobile.offline.RestrictedOfflineWorkspace
import com.example.data.mobile.offline.SqliteOfflineLeaseStore
import com.example.data.mobile.offline.authorizesCapture
import com.example.data.mobile.outbox.*
import com.example.data.mobile.readclient.*
import com.example.data.mobile.readclient.http.HttpTransportException
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.data.mobile.session.*
import com.example.data.mobile.sync.HttpSaleSyncGateway
import com.example.data.mobile.sync.SyncDiagnostics
import com.example.data.mobile.sync.SyncStatusOutcome
import com.example.model.*
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.TraderViewModelFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.SecretKey

/** Real loopback Laravel only. No MockWebServer, canned ACKs, or synthetic bearer sessions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PairedProductionSaleTest {
    private fun assertUnavailableEventStatus(response: TransportResponse, company: ServerUlid, event: ClientUuid) {
        assertEquals(200, response.statusCode)
        val body = StrictJsonParser.parseObject(response.body)
        assertEquals(company.value, body.require("company_id").asString())
        assertEquals(event.value, body.require("client_event_id").asString())
        assertEquals("unknown", body.require("status").asString())
        for (key in listOf("payload_digest", "official_invoice", "conflict")) {
            assertTrue("Unavailable event must carry no $key proof", body.require(key) is StrictJsonNull)
        }
    }

    private data class RecordedHttpExchange(
        val method: HttpMethod,
        val path: String,
        val statusCode: Int,
        val body: String
    )

    private suspend fun qualifyProductCreation(
        repo: ProductionTraderRepository,
        posts: List<Pair<TransportRequest, TransportResponse>>,
        transport: ReadClientTransport,
        evidence: File
    ) {
        val input = CatalogCreation(
            nameAr = "صنف تجربة", nameEn = "Paired catalog creation", barcode = "000417279",
            unitId = repo.bootstrapUnits.single { it.code == "piece" }.id,
            price = BigDecimal("12.35"), cost = null
        )
        assertNull(repo.pendingCatalogCreation())
        assertTrue(runCatching { repo.createCatalogProduct(input) }.isFailure)
        val (sent, committed) = posts.single()
        assertEquals(201, committed.statusCode)
        assertNull(sent.headers["X-Product-Create-Recovery"])
        assertEquals(input.bytes().decodeToString(), sent.body)
        val key = requireNotNull(sent.headers["Idempotency-Key"])
        val snapshot = input.validateReceipt(StrictJsonParser.parseObject(committed.body))
        val restored = requireNotNull(repo.pendingCatalogCreation())
        assertArrayEquals(input.bytes(), restored.bytes())
        val changed = restored.copy(price = BigDecimal("12.36"))
        assertTrue(runCatching { repo.createCatalogProduct(changed) }.isFailure)
        assertEquals(1, posts.size)

        val created = repo.createCatalogProduct(restored)
        assertEquals(2, posts.size)
        val (retry, replay) = posts.last()
        assertEquals(200, replay.statusCode)
        assertEquals("v1", retry.headers["X-Product-Create-Recovery"])
        assertEquals(key, retry.headers["Idempotency-Key"])
        assertEquals(sent.body, retry.body)
        assertEquals("true", replay.headers.entries.single { it.key.equals("X-Idempotent-Replay", true) }.value)
        assertEquals(snapshot, StrictJsonParser.parseObject(replay.body))
        assertEquals(snapshot.require("id").asString(), created.id.value)
        assertNull(repo.pendingCatalogCreation())
        val conflict = transport.execute(sent.copy(body = changed.bytes().decodeToString()))
        assertEquals(409, conflict.statusCode)
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", StrictJsonParser.parseObject(conflict.body)
            .require("error").asObject().require("code").asString())

        // Reuse the live barcode with a new command. Lose both the validation reply
        // and the first recovery proof, then replay the same rejection from Account.
        val duplicate = input.copy(nameEn = "Paired duplicate barcode")
        assertTrue(runCatching { repo.createCatalogProduct(duplicate) }.isFailure)
        val (original, invalid) = posts.last()
        assertEquals(422, invalid.statusCode)
        assertEquals("VALIDATION_FAILED", StrictJsonParser.parseObject(invalid.body)
            .require("error").asObject().require("code").asString())
        assertNull(original.headers["X-Product-Create-Recovery"])
        val rejectedKey = original.headers.getValue("Idempotency-Key")
        assertEquals(duplicate.bytes().decodeToString(), original.body)
        val rejected = checkNotNull(repo.pendingCatalogCreation())
        assertEquals(duplicate.copy(pendingKey = rejectedKey), rejected)
        assertTrue(runCatching { repo.createCatalogProduct(rejected) }.isFailure)
        assertEquals(rejected, repo.pendingCatalogCreation())
        assertTrue(runCatching { repo.createCatalogProduct(rejected) }.exceptionOrNull() is MobileMerchantApiClient.ProductCreationRejected)
        assertNull(repo.pendingCatalogCreation())
        for ((request, response) in posts.takeLast(2)) {
            assertEquals(original.body, request.body)
            assertEquals(original.headers["Idempotency-Key"], request.headers["Idempotency-Key"])
            assertEquals("v1", request.headers["X-Product-Create-Recovery"])
            assertEquals(422, response.statusCode)
            assertEquals("PRODUCT_CREATE_REJECTED", StrictJsonParser.parseObject(response.body)
                .require("error").asObject().require("code").asString())
        }
        assertEquals("true", posts.last().second.headers.entries.single { it.key.equals("X-Idempotent-Replay", true) }.value)
        assertTrue(runCatching { repo.createCatalogProduct(rejected) }.isFailure)
        assertEquals(6, posts.size)

        val correction = rejected.copy(barcode = "000417280", pendingKey = null)
        val corrected = repo.createCatalogProduct(correction)
        assertEquals(listOf(201, 200, 409, 422, 422, 422, 201), posts.map { it.second.statusCode })
        val (resubmitted, accepted) = posts.last()
        val correctedKey = resubmitted.headers.getValue("Idempotency-Key")
        assertEquals(3, setOf(key, rejectedKey, correctedKey).size)
        assertNull(resubmitted.headers["X-Product-Create-Recovery"])
        assertEquals(correction.bytes().decodeToString(), resubmitted.body)
        val receipt = correction.validateReceipt(StrictJsonParser.parseObject(accepted.body))
        assertEquals(corrected.id.value, receipt.require("id").asString())
        assertNotEquals(created.id, corrected.id)
        assertNull(repo.pendingCatalogCreation())

        // Match the actual Android keys and product IDs to the three durable Account receipts.
        evidence.writeText(CanonicalJsonSerializer.serialize(mapOf(
            "actor" to repo.actorId.value, "original_key" to key, "rejected_key" to rejectedKey,
            "corrected_key" to correctedKey, "original_id" to created.id.value, "corrected_id" to corrected.id.value
        )))
        Files.setPosixFilePermissions(evidence.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
    }

    private suspend fun qualifyReviewedCashCount(
        context: Context,
        company: ServerUlid,
        posts: List<Pair<TransportRequest, TransportResponse>>,
        evidence: File,
        openSession: suspend (File) -> Pair<OutboxDatabase, ProductionTraderRepository>
    ) {
        val file = File(context.filesDir, "paired-count-${ClientUuid.random().value}.db")
        suspend fun <T> withRepo(block: suspend (ProductionTraderRepository) -> T): T {
            val (db, repo) = openSession(file)
            try {
                return block(repo)
            } finally {
                repo.close()
                db.close()
            }
        }

        val form = "shift_close"
        val first = BigDecimal("12.50")
        val second = BigDecimal("13.75")
        val notes = "Synthetic reviewed count"
        try {
            val (summary, pending) = withRepo { repo ->
                val report = checkNotNull(repo.refreshShiftSummary().getOrThrow())
                assertEquals(company, report.companyId)
                assertEquals(repo.approvedCashAccount.id, report.approvedCashAccountId)
                assertEquals("ILS", report.currency)
                assertEquals(2, report.currencyMinorUnits)
                val id = repo.getDraftOperationId(form)
                val reviewed = MerchantReadAdapter.toLiveShiftSummary(report)
                val lost = repo.closeShift(first, notes, commandId = id, reviewedShift = reviewed)
                assertTrue(lost.exceptionOrNull() is HttpTransportException)
                assertEquals(1, posts.size)
                val record = checkNotNull(repo.getActiveDraftRecord(form))
                assertEquals("shift.close", record.commandType)
                assertEquals(CommandStatus.UNKNOWN_ACK, record.status)
                assertEquals(id, record.commandId)
                assertEquals("shiftclose-$id", record.idempotencyKey)
                report to record
            }
            val fields = mapOf(
                "cash_account_id" to requireNotNull(summary.approvedCashAccountId).value,
                "shift_date" to summary.shiftDate, "currency" to summary.currency,
                "currency_minor_units" to summary.currencyMinorUnits, "notes" to notes
            )
            fun receipt(index: Int, key: String, mode: String, count: BigDecimal): ShiftCloseResponse {
                val (request, response) = posts[index]
                assertEquals("/api/mobile/v1/companies/${company.value}/reports/shift-close", request.path)
                assertEquals(key, request.headers["Idempotency-Key"])
                val wire = fields + mapOf("shift_review" to mode, "reviewed_cash" to count.toPlainString())
                assertEquals(CanonicalJsonSerializer.serialize(wire), request.body)
                assertEquals(200, response.statusCode)
                val json = StrictJsonParser.parseObject(response.body)
                assertEquals(StrictJsonBoolean(true), json["success"])
                assertEquals(StrictJsonBoolean(true), json["observation_recorded"])
                assertEquals(StrictJsonBoolean(false), json["is_shift_closed"])
                assertEquals(json.require("id"), json.require("shift_closure_id"))
                val result = ShiftCloseResponse.fromStrictJson(json)
                assertEquals(summary.currency, result.currency)
                assertEquals(summary.currencyMinorUnits, result.currencyMinorUnits)
                assertEquals(summary.shiftDate, result.shiftDate)
                assertEquals(summary.expectedCash, result.expectedCash)
                assertEquals(count, result.countedCash)
                return result
            }

            // Same file and session crypto, new Room database, command store and repository.
            withRepo { repo ->
                val restored = checkNotNull(repo.getActiveDraftRecord(form))
                assertTrue(repo.isDraftRecovering(form))
                assertEquals(pending, restored)
                assertEquals(pending.commandId, repo.getDraftOperationId(form))
                val intent = fields + mapOf("reviewed_shift" to true, "counted_cash" to first.toPlainString())
                val bytes = CanonicalJsonSerializer.serializeToUtf8Bytes(intent)
                assertArrayEquals(bytes, repo.commandStore.decryptPayload(restored))
                assertEquals(StrictJsonParser.parseObject(bytes.decodeToString()), repo.getActiveDraftPayload(form))
                assertEquals(CanonicalJsonSerializer.computeDigest(intent).value, pending.payloadDigest)
                assertTrue(repo.closeShift(second, notes, commandId = pending.commandId, reviewedShift = null).isFailure)
                assertEquals(1, posts.size)

                val recovered = repo.closeShift(first, notes, commandId = pending.commandId, reviewedShift = null).getOrThrow()
                assertEquals(2, posts.size)
                assertEquals(receipt(0, pending.idempotencyKey, "submit_v1", first), recovered)
                assertEquals(receipt(1, pending.idempotencyKey, "verify_v1", first), recovered)
                assertEquals(recovered, repo.getLatestCompletedShiftClose())
                assertEquals(summary, repo.shiftSummaryFlow.value)
                assertFalse(repo.isDraftRecovering(form))

                val next = repo.getDraftOperationId(form)
                assertNotEquals(pending.commandId, next)
                val key = "shiftclose-$next"
                val recorded = repo.closeShift(second, notes, commandId = next).getOrThrow()
                assertEquals(3, posts.size)
                assertEquals(receipt(2, key, "submit_v1", second), recorded)
                assertNotEquals(recovered.id, recorded.id)
                assertEquals(summary, repo.shiftSummaryFlow.value)
                assertFalse(repo.isDraftRecovering(form))
                for (completed in listOf(pending.idempotencyKey, key)) {
                    val row = repo.commandStore.findCommand(company.value, repo.actorId.value, repo.deviceId.value, completed)
                    assertEquals(CommandStatus.COMPLETED, row?.status)
                }

                evidence.writeText(CanonicalJsonSerializer.serialize(mapOf(
                    "company" to company.value, "actor" to repo.actorId.value, "device" to repo.deviceId.value,
                    "cash_account" to requireNotNull(summary.approvedCashAccountId).value, "shift_date" to summary.shiftDate,
                    "expected_cash" to requireNotNull(summary.expectedCash).toPlainString(),
                    "first_key" to pending.idempotencyKey, "first_id" to recovered.id.value,
                    "second_key" to key, "second_id" to recorded.id.value
                )))
                Files.setPosixFilePermissions(evidence.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
            }
        } finally {
            context.deleteDatabase(file.absolutePath)
        }
    }

    private fun qualifyCatalogReplay(
        transport: ReadClientTransport, origin: String, company: ServerUlid, productId: String, token: String
    ) {
        val client = MobileMerchantApiClient(transport, origin) { token }
        fun read(expected: String): String {
            val detail = client.getProduct(company, ServerUlid.parse(productId)).getOrThrow()
            assertEquals(productId, detail.require("id").asString())
            assertEquals(expected, detail.require("name_en").asString())
            assertEquals("اختبار", detail.require("name_ar").asString())
            assertEquals("2.123456", detail.require("purchase_cost").asString())
            assertEquals("10.000000", detail.require("sale_price").asString())
            return detail.require("base_unit").asObject().require("id").asString()
        }

        val original = "Synthetic online reject stock"
        val unit = read(original)
        fun rename(previous: String, value: String, key: String = java.util.UUID.randomUUID().toString()) =
            TransportRequest(
                method = HttpMethod.PUT,
                path = "/api/mobile/v1/companies/${company.value}/products/$productId",
                baseOrigin = origin,
                headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer $token", "Idempotency-Key" to key),
                body = """{"catalog_edit":{"unit_id":"$unit","name_en":{"previous":"$previous","value":"$value"}}}"""
            )

        fun saved(response: TransportResponse): StrictJsonObject {
            assertEquals(200, response.statusCode)
            val result = StrictJsonParser.parseObject(response.body)
            assertEquals(productId, result.require("id").asString())
            assertEquals(StrictJsonBoolean(true), result.require("catalog_saved"))
            return result
        }

        val key = java.util.UUID.randomUUID().toString()
        val first = rename(original, "First rename", key)
        var committed: StrictJsonObject? = null
        val losingTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                committed = saved(transport.execute(request))
                throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Dropped catalog ACK")
            }
        }
        val lost = runCatching { losingTransport.execute(first) }.exceptionOrNull()
        assertEquals(HttpTransportException.CATEGORY_NETWORK_IO, (lost as? HttpTransportException)?.category)
        read("First rename")
        saved(transport.execute(rename("First rename", "Latest rename")))
        assertEquals(checkNotNull(committed), saved(transport.execute(first)))
        read("Latest rename")
        val conflict = transport.execute(rename("Latest rename", "Unexpected rename", key))
        assertEquals(409, conflict.statusCode)
        assertEquals("IDEMPOTENCY_KEY_CONFLICT", StrictJsonParser.parseObject(conflict.body)
            .require("error").asObject().require("code").asString())
        read("Latest rename")
        saved(transport.execute(rename("Latest rename", original)))
        read(original)
    }

    private suspend fun qualifyPartialCash(
        repo: ProductionTraderRepository, sale: InvoiceRecord, company: ServerUlid, cash: ServerUlid,
        exchanges: List<RecordedHttpExchange>, upstream: ReadClientTransport,
        retainedRequest: () -> TransportRequest, reopen: suspend () -> ProductionTraderRepository
    ) {
        val start = exchanges.size
        val event = requireNotNull(sale.clientEventId)
        val customer = requireNotNull(sale.customerId)
        val firstSale = repo.loadCustomerDetail(customer).getOrThrow()
        assertTrue(firstSale.isDetailLoaded)
        assertEquals(0, BigDecimal.ZERO.compareTo(requireNotNull(firstSale.balanceExact)))
        assertEquals(0, BigDecimal("8.134567").compareTo(requireNotNull(firstSale.creditLimitExact)))
        fun checkAmounts(receipt: InvoiceRecord) {
            assertEquals(event, receipt.clientEventId)
            assertEquals(customer, receipt.customerId)
            assertFalse(receipt.isPaidInFull)
            assertEquals(0, BigDecimal("12.50").compareTo(receipt.netTotalExact))
            assertEquals(0, BigDecimal("4.37").compareTo(receipt.cashReceivedExact))
            assertEquals(0, BigDecimal("8.13").compareTo(receipt.remainingDebitExact))
            assertEquals(0, receipt.changeReturnedExact.signum())
        }
        val held = repo.recordSale(sale).getOrThrow()
        checkAmounts(held)
        assertEquals("unknown_ack", held.outboxStatus)
        assertNull(held.serverInvoiceUlid)
        assertNull(held.serverPaymentUlid)
        val sent = retainedRequest()
        val path = "/api/mobile/v2/companies/${company.value}"
        assertEquals("$path/sales/online-cash", sent.path)
        val body = StrictJsonParser.parseObject(requireNotNull(sent.body))
        assertEquals(event, body.require("client_event_id").asString())
        assertEquals(customer, body.require("customer_id").asString())
        val payment = body.require("payment").asObject()
        assertEquals("partial", payment.require("settlement_mode").asString())
        assertEquals("cash", payment.require("payment_method").asString())
        assertEquals(cash.value, payment.require("cash_account_id").asString())
        assertEquals("4.370000", payment.require("amount").asString())

        val restarted = reopen()
        val restored = requireNotNull(restarted.restoreHeldSale().getOrThrow())
        checkAmounts(restored)
        val digest = requireNotNull(held.salePayloadDigest)
        assertEquals(digest, restored.salePayloadDigest)
        assertEquals("unknown_ack", restored.outboxStatus)
        val recoveryStart = exchanges.size
        val confirmed = restarted.checkHeldSaleStatus(event).getOrThrow()
        checkAmounts(confirmed)
        assertEquals(digest, confirmed.salePayloadDigest)
        assertEquals("CONFIRMED", confirmed.outboxStatus)
        val invoiceId = requireNotNull(confirmed.serverInvoiceUlid)
        val paymentId = requireNotNull(confirmed.serverPaymentUlid)
        assertNotEquals(invoiceId, paymentId)
        assertNull(restarted.restoreHeldSale().getOrThrow())
        val calls = exchanges.drop(start)
        val committed = calls.single { it.method == HttpMethod.POST && it.path == sent.path }
        assertEquals(201, committed.statusCode)
        // The initial send probes for an existing event before posting. Recovery must only query it.
        val statusPath = "$path/offline-events/$event/status"
        val initial = exchanges.subList(start, recoveryStart)
        val probe = initial.single { it.method == HttpMethod.GET && it.path == statusPath }
        assertEquals(200, probe.statusCode)
        assertTrue(initial.indexOf(probe) < initial.indexOf(committed))
        val recovery = exchanges.drop(recoveryStart)
        assertTrue(recovery.none { it.method == HttpMethod.POST })
        assertEquals(200, recovery.single { it.method == HttpMethod.GET && it.path == statusPath }.statusCode)
        val ack = StrictJsonParser.parseObject(committed.body)
        assertEquals(event, ack.require("client_event_id").asString())
        assertEquals("posted", ack.require("status").asString())
        assertEquals(invoiceId, ack.require("invoice_id").asString())
        assertEquals(paymentId, ack.require("payment_id").asString())
        assertEquals(0, BigDecimal("12.50").compareTo(BigDecimal(ack.require("grand_total").asString())))
        assertEquals(0, BigDecimal("4.37").compareTo(BigDecimal(ack.require("amount_paid").asString())))
        val replay = upstream.execute(sent)
        assertEquals(200, replay.statusCode)
        assertEquals(ack, StrictJsonParser.parseObject(replay.body))

        val history = restarted.refreshInvoices().getOrThrow()
        assertEquals(3, history.size)
        val receipt = history.single { it.serverInvoiceUlid == invoiceId }
        checkAmounts(receipt)
        assertEquals(paymentId, receipt.serverPaymentUlid)
        assertEquals("PARTIAL", receipt.serverPaymentStatus)
        assertEquals(0, BigDecimal("4.37").compareTo(requireNotNull(receipt.serverPaidExact)))
        assertEquals(0, BigDecimal("4.37").compareTo(receipt.settledPaidExact))
        val detail = restarted.getSalesInvoiceDetail(invoiceId).getOrThrow()
        assertEquals(invoiceId, detail.id.value)
        assertEquals(customer, detail.customerId.value)
        assertEquals("posted", detail.status)
        assertEquals("PARTIAL", detail.paymentStatus)
        assertEquals(0, detail.total.compareTo(confirmed.netTotalExact))
        assertEquals(0, detail.paid.compareTo(confirmed.cashReceivedExact))
        assertEquals(0, detail.remaining.compareTo(confirmed.remainingDebitExact))
        val updated = restarted.loadCustomerDetail(customer).getOrThrow()
        assertEquals(0, BigDecimal("8.13").compareTo(requireNotNull(updated.balanceExact)))
        assertEquals(0, BigDecimal("8.134567").compareTo(requireNotNull(updated.creditLimitExact)))
    }

    private suspend fun qualifyPartialReceipt(
        repo: ProductionTraderRepository, product: String, company: ServerUlid, foreign: ServerUlid,
        upstream: ReadClientTransport, posts: List<Pair<TransportRequest, TransportResponse>>, evidence: File
    ) {
        val bill = repo.getPurchaseBills().single { it.lines.singleOrNull()?.productId == product }
        val line = bill.lines.single()
        val path = "/api/mobile/v1/companies/${company.value}/purchases/${bill.id}/grn"
        val op = java.util.UUID.randomUUID().toString()
        val next = java.util.UUID.randomUUID().toString()
        fun checkDetail(received: String, remaining: String, complete: Boolean) {
            val current = repo.getPurchaseBills().single { it.id == bill.id }
            assertEquals(complete, current.isReceived)
            assertEquals(0, BigDecimal("100").compareTo(current.totalExact))
            assertEquals(0, BigDecimal("25").compareTo(current.paidExact))
            val item = current.lines.single()
            assertEquals(line.id, item.id)
            assertEquals(0, BigDecimal(received).compareTo(item.receivedQuantityExact))
            assertEquals(0, BigDecimal(remaining).compareTo(item.pendingQuantityExact))
        }
        assertTrue(repo.submitReceipt(bill.id, product, BigDecimal("0.375"), "first delivery", op, line.id).isFailure)
        val (sent, response) = posts.single()
        assertEquals(path, sent.path)
        assertEquals(201, response.statusCode)
        assertEquals("grn-$op", sent.headers["Idempotency-Key"])
        val original = StrictJsonParser.parseObject(checkNotNull(sent.body))
        val item = original.require("lines").asArray().elements.single().asObject()
        assertEquals(line.id, item.require("purchase_line_id").asString())
        assertEquals("0.375000", item.require("quantity").asString())
        val pending = checkNotNull(repo.receiptHistory(bill.id, line.id).pending)
        assertEquals(op, pending.operation)
        assertEquals("first delivery", pending.note)
        assertEquals(pending.note, original.require("notes").asString())
        assertEquals(pending.date, original.require("receipt_date").asString())
        assertEquals(pending.warehouse, original.require("destination_warehouse_id").asString())
        assertEquals(BigDecimal("0.375000"), pending.quantity)
        fun status() = repo.commandStore.findCommand(company.value, repo.actorId.value, repo.deviceId.value, "grn-$op")?.status
        assertEquals(CommandStatus.UNKNOWN_ACK, status())
        assertTrue(repo.submitReceipt(bill.id, product, pending.quantity, "changed", op, line.id, recovering = true).isFailure)
        assertTrue(repo.submitReceipt(bill.id, product, BigDecimal("0.625"), "second delivery", next, line.id).isFailure)
        assertEquals(1, posts.size)

        val first = repo.submitReceipt(bill.id, product, pending.quantity, pending.note, pending.operation,
            line.id, recovering = true).getOrThrow()
        assertEquals(2, posts.size)
        val (retry, replay) = posts.last()
        assertEquals(path, retry.path)
        assertEquals(sent.body, retry.body)
        assertEquals(sent.headers["Idempotency-Key"], retry.headers["Idempotency-Key"])
        assertEquals(200, replay.statusCode)
        assertEquals("true", replay.headers.entries.single { it.key.equals("X-Idempotent-Replay", true) }.value)
        val snapshot = StrictJsonParser.parseObject(response.body)
        assertEquals(snapshot, StrictJsonParser.parseObject(replay.body))
        assertEquals(first.id, snapshot.require("id").asString())
        assertEquals("partial", snapshot.require("overall_receiving_status").asString())
        assertEquals("0.625000", snapshot.require("lines").asArray()[0].asObject().require("remaining_quantity").asString())
        assertEquals(0, BigDecimal("0.375").compareTo(first.deltaExact))
        assertEquals(CommandStatus.COMPLETED, status())
        checkDetail("0.375", "0.625", false)
        // Compare Android's actual refreshed stock with the independent DB observation in verify.php.
        evidence.writeText(checkNotNull(first.resultingStockExact).toPlainString())
        Files.setPosixFilePermissions(evidence.toPath(), setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE))
        val denied = upstream.execute(TransportRequest(HttpMethod.POST, path.replace(company.value, foreign.value),
            sent.baseOrigin, headers = sent.headers, body = sent.body))
        assertEquals(403, denied.statusCode)
        assertFalse(denied.body.contains(first.id))

        suspend fun receiveRest(reviewed: Set<String>) = repo.submitReceipt(bill.id, product,
            BigDecimal("0.625"), "second delivery", next, line.id, reviewedReceipts = reviewed)
        assertTrue(receiveRest(emptySet()).isFailure)
        assertEquals(2, posts.size)
        val history = repo.receiptHistory(bill.id, line.id)
        assertNull(history.pending)
        assertEquals(setOf(first.id), history.completed.keys)
        val reviewed = history.completed.getValue(first.id)
        assertEquals(pending, reviewed)
        val second = receiveRest(setOf(reviewed.operation)).getOrThrow()
        assertEquals(3, posts.size)
        assertEquals(path, posts.last().first.path)
        assertEquals("grn-$next", posts.last().first.headers["Idempotency-Key"])
        assertEquals(201, posts.last().second.statusCode)
        assertNotEquals(first.id, second.id)
        assertEquals(0, BigDecimal("0.625").compareTo(second.deltaExact))
        assertEquals(0, BigDecimal("2").compareTo(checkNotNull(second.resultingStockExact)))
        assertEquals(setOf(first.id, second.id), repo.receiptHistory(bill.id, line.id).completed.keys)
        checkDetail("1", "0", true)
    }

    private suspend fun qualifyLegacyPurchase(
        transport: ReadClientTransport, origin: String, company: ServerUlid,
        fixture: StrictJsonObject, repo: ProductionTraderRepository,
        exchanges: List<RecordedHttpExchange>, cashAccount: ServerUlid?, token: () -> String
    ) {
        val store = repo.commandStore
        val start = exchanges.size
        val key = "purch-${java.util.UUID.randomUUID()}"
        val paid = cashAccount != null
        val product = fixture.require(if (paid) "paid_purchase_product" else "purchase_product").asString()
        val amount = BigDecimal(if (paid) "25.000000" else "0.000000")
        // ec26974f persisted only these UTF-8 bytes and the original key.
        val retained = """[{"product_id":"$product","quantity":"1.000000","unit_cost_ils":"100.000000"}]""".toByteArray()
        val op = repo.getDraftOperationId("purchase")
        val digest = "sha256:" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(retained).joinToString("") { "%02x".format(it) }
        store.recordPendingCommand(company.value, op, repo.actorId.value, repo.deviceId.value, "purchase.bill",
            key, digest, retained)
        assertTrue(store.markSubmitted(company.value, op))
        var committed: StrictJsonObject? = null
        val losingTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                check(request.method == HttpMethod.POST && request.path.endsWith("/purchases"))
                val sent = StrictJsonParser.parseObject(checkNotNull(request.body))
                assertEquals(key, request.headers["Idempotency-Key"])
                assertEquals(amount.toPlainString(), sent.require("paid_now").asString())
                assertEquals(cashAccount?.value, sent.optionalString("account_id"))
                val response = transport.execute(request)
                assertEquals(201, response.statusCode)
                committed = StrictJsonParser.parseObject(response.body)
                throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Dropped purchase ACK")
            }
        }
        val lost = MobileMerchantApiClient(losingTransport, origin, token).createPurchase(
            company, ServerUlid.parse(fixture.require("purchase_vendor").asString()),
            retained.decodeToString(), paidNow = amount, accountId = cashAccount, idempotencyKey = key
        )
        assertTrue(lost.isFailure)
        assertTrue(store.markUnknownAck(company.value, op, "Dropped purchase ACK"))
        assertTrue(repo.needsPurchaseRecovery())
        val receipt = checkNotNull(committed)
        assertEquals("100.00", receipt.require("total_ils").asString())

        val pending = checkNotNull(store.findCommand(company.value, repo.actorId.value, repo.deviceId.value, key))
        assertEquals(op, pending.commandId)
        assertEquals(key, pending.idempotencyKey)
        assertArrayEquals(retained, store.decryptPayload(pending))
        val bill = repo.recoverPurchase(op).getOrThrow()
        assertEquals(receipt.require("id").asString(), bill.id)
        assertEquals(receipt.require("bill_number").asString(), bill.billNumber)
        assertEquals(fixture.require("purchase_vendor").asString(), bill.supplierId)
        assertEquals(fixture.require("currency").asString(), bill.currency)
        assertEquals(2, bill.currencyMinorUnits)
        assertEquals(0, BigDecimal("100.00").compareTo(bill.totalExact))
        assertEquals(0, amount.compareTo(bill.paidExact))
        val line = bill.lines.single()
        assertEquals(product, line.productId)
        assertEquals(0, BigDecimal.ONE.compareTo(line.quantityExact))
        assertEquals(0, line.receivedQuantityExact.signum())
        assertEquals(0, BigDecimal("100.000000").compareTo(requireNotNull(line.unitCostExact)))
        assertEquals(CommandStatus.COMPLETED,
            store.findCommand(company.value, repo.actorId.value, repo.deviceId.value, key)?.status)
        assertTrue(repo.needsPurchaseRecovery())
        assertNotEquals(op, repo.rotateDraftOperationId("purchase"))
        assertFalse(repo.needsPurchaseRecovery())

        val calls = exchanges.drop(start)
        val path = "/api/mobile/v1/companies/${company.value}/purchases"
        assertEquals(1, calls.count { it.method == HttpMethod.POST && it.path == path })
        val lookup = calls.single { it.method == HttpMethod.POST && it.path == "$path/recovery" }
        assertEquals(receipt, StrictJsonParser.parseObject(lookup.body))
        val detail = calls.single { it.method == HttpMethod.GET && it.path == "$path/${bill.id}" }
        assertEquals(200, detail.statusCode)
        val remaining = StrictJsonParser.parseObject(detail.body).require("remaining_exact").asString()
        assertEquals(0, BigDecimal(if (paid) "75" else "100").compareTo(BigDecimal(remaining)))
    }

    private fun privateJson(path: String): StrictJsonObject {
        val file = File(path)
        require(!Files.isSymbolicLink(file.toPath()))
        require(Files.getPosixFilePermissions(file.toPath()).all {
            it == PosixFilePermission.OWNER_READ || it == PosixFilePermission.OWNER_WRITE
        }) { "Handoff must be owner private" }
        return StrictJsonParser.parseObject(file.readText())
    }

    private fun StrictJsonObject.optionalString(key: String): String? {
        val elem = properties[key] ?: return null
        return if (elem is StrictJsonNull) null else elem.asString()
    }

    private fun <T> requireSuccess(result: ReadClientResult<T>): T {
        check(result is ReadClientResult.Success) { "Authoritative HTTP operation failed: $result" }
        return result.value
    }

    private fun redactExchangeBody(body: String): String {
        val redactedToken = body.replace(
            Regex("""("(?:token|access_token|refresh_token|password|secret|authorization|bearer|nonce|private_key)"\s*:\s*)"[^"]*""""),
            """$1"[REDACTED]""""
        )
        return if (redactedToken.length > 2048) redactedToken.take(2048) + "...(truncated)" else redactedToken
    }

    private fun loginRealStaff(
        client: SmallTraderReadClient,
        device: ClientUuid,
        email: String,
        password: String
    ): AuthLoginSuccessResponse {
        val challenge = requireSuccess(client.authChallenge(AuthChallengeRequest(device, "paired-test", "android")))
        val login = requireSuccess(
            client.authLogin(
                AuthLoginRequest(
                    challengeId = challenge.challengeId,
                    nonce = challenge.nonce,
                    deviceId = device,
                    deviceName = "Synthetic paired client",
                    email = email,
                    password = password
                )
            )
        )
        check(login is AuthLoginResult.Success) { "Fixture requires ordinary named staff login" }
        return login.response
    }

    private fun invoiceFor(
        items: List<BasketItem>,
        minorUnits: Int,
        timestamp: String = Instant.now().toString(),
        cashReceivedExact: BigDecimal? = null,
        changeReturnedExact: BigDecimal = BigDecimal.ZERO
    ): InvoiceRecord {
        val total = items.fold(BigDecimal.ZERO) { sum, item ->
            sum.add(item.calculateLine(minorUnits).lineTotal.value)
        }
        val tendered = cashReceivedExact ?: total
        val event = ClientUuid.random().value
        return InvoiceRecord(
            id = event,
            clientEventId = event,
            invoiceNumber = 0,
            timestamp = timestamp,
            items = items,
            subtotalExact = total,
            discountExact = BigDecimal.ZERO,
            netTotalExact = total,
            cashReceivedExact = tendered,
            changeReturnedExact = changeReturnedExact,
            customerNote = "",
            cashierNameAr = "",
            cashierNameEn = "",
            isPaidInFull = true,
            remainingDebitExact = BigDecimal.ZERO
        )
    }

    @Test
    fun realLoginOnlineOfflineTaxPrecisionRestrictedAndNegativePaths() = runBlocking {
        val path = System.getenv("SMALL_TRADER_FINANCIAL_PILOT_HANDOFF")
        assumeTrue("NOT RUN: owned paired financial slot has not been assigned", !path.isNullOrBlank())
        val handoff = privateJson(requireNotNull(path))
        val rawExpectedBackend = System.getenv("PAIRED_BACKEND_SHA")
        val expectedBackend = requireNotNull(rawExpectedBackend) { "Explicit backend SHA required" }
        require(Regex("^[0-9a-f]{40}$").matches(expectedBackend)) {
            "PAIRED_BACKEND_SHA must be an explicit 40-character lowercase git commit SHA"
        }
        require(handoff.require("backend").asString() == expectedBackend)
        require(handoff.require("expires").asInt().toLong() > System.currentTimeMillis() / 1000)
        val origin = handoff.require("origin").asString()
        require(origin == "http://127.0.0.1:18400")
        val credentials = privateJson(handoff.require("credentials").asString())
        val device = ClientUuid.parse(handoff.require("device").asString())
        val secondDevice = ClientUuid.parse(handoff.require("second_device").asString())
        val otherDevice = ClientUuid.parse(handoff.require("other_device").asString())
        val revokedDevice = ClientUuid.parse(handoff.require("revoked_device").asString())
        val managerDevice = ClientUuid.parse(handoff.require("manager_device").asString())
        val foreignCompany = ServerUlid.parse(handoff.require("foreign_company").asString())

        val productPosts = CopyOnWriteArrayList<Pair<TransportRequest, TransportResponse>>()
        val grnPosts = CopyOnWriteArrayList<Pair<TransportRequest, TransportResponse>>()
        val shiftClosePosts = CopyOnWriteArrayList<Pair<TransportRequest, TransportResponse>>()
        val upstream = OkHttpTransport(origin, allowHttpLoopback = true)
        var dropOnlineCommitReply = false
        var dropOnlineRequestBeforeServer = false
        var dropOfflineCommitReply = false
        var retainedOnlineCommit: TransportRequest? = null
        var retainedOfflineCommit: TransportRequest? = null
        val observedExchanges = CopyOnWriteArrayList<RecordedHttpExchange>()
        val allExchanges = CopyOnWriteArrayList<RecordedHttpExchange>()
        var bodyCompleted = false

        fun assertDecimal6(expected6dp: String, actual: String) {
            assertEquals(0, BigDecimal(expected6dp).compareTo(BigDecimal(actual)))
            assertEquals(expected6dp, BigDecimal(actual).setScale(6, RoundingMode.UNNECESSARY).toPlainString())
        }

        fun assertOnlineWireTotals(clientEventId: String, expectedTotal6dp: String) {
            val match = observedExchanges.last { ex ->
                ex.method == HttpMethod.POST &&
                    ex.path.endsWith("/sales/online-cash") &&
                    ex.statusCode in 200..201 &&
                    runCatching { StrictJsonParser.parseObject(ex.body).optionalString("client_event_id") }.getOrNull() == clientEventId
            }
            val obj = StrictJsonParser.parseObject(match.body)
            assertEquals("posted", obj.require("status").asString())
            assertDecimal6(expectedTotal6dp, obj.require("grand_total").asString())
            assertDecimal6(expectedTotal6dp, obj.require("amount_paid").asString())
            assertDecimal6("0.000000", obj.require("change_returned").asString())
        }

        fun assertOfflineWireTotal(clientEventId: String, expectedTotal6dp: String) {
            val match = observedExchanges.last { ex ->
                ex.method == HttpMethod.POST &&
                    ex.path.endsWith("/offline-events") &&
                    ex.statusCode == 200 &&
                    runCatching { StrictJsonParser.parseObject(ex.body).optionalString("client_event_id") }.getOrNull() == clientEventId
            }
            val obj = StrictJsonParser.parseObject(match.body)
            assertEquals("posted", obj.require("status").asString())
            assertDecimal6(expectedTotal6dp, obj.require("outcome").asObject().require("grand_total").asString())
        }

        fun executeRawRecorded(request: TransportRequest): TransportResponse {
            val response = upstream.execute(request)
            allExchanges.add(RecordedHttpExchange(request.method, request.path, response.statusCode, response.body))
            return response
        }

        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                if (request.method == HttpMethod.POST && request.path.endsWith("/sales/online-cash") && dropOnlineRequestBeforeServer) {
                    dropOnlineRequestBeforeServer = false
                    throw HttpTransportException(HttpTransportException.CATEGORY_TIMEOUT, "Qualifier simulated pre-delivery timeout")
                }
                val response = upstream.execute(request)
                val exchange = RecordedHttpExchange(request.method, request.path, response.statusCode, response.body)
                observedExchanges.add(exchange)
                allExchanges.add(exchange)
                if (request.method == HttpMethod.POST && request.path.endsWith("/products")) {
                    productPosts.add(request to response)
                    if (productPosts.size == 1 && response.statusCode == 201) {
                        throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Dropped committed product reply")
                    }
                    if (response.statusCode == 422 && productPosts.count { it.second.statusCode == 422 } <= 2) {
                        throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Dropped product rejection")
                    }
                }
                if (request.method == HttpMethod.POST && request.path.endsWith("/grn")) {
                    grnPosts.add(request to response)
                    if (grnPosts.size == 1 && response.statusCode == 201) {
                        throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Dropped committed GRN ACK")
                    }
                }
                if (request.method == HttpMethod.GET && request.path.endsWith("/reports/shift-summary")) {
                    assertEquals("v1", request.headers["X-Shift-Review"])
                    assertEquals(200, response.statusCode)
                }
                if (request.method == HttpMethod.POST && request.path.endsWith("/reports/shift-close")) {
                    shiftClosePosts.add(request to response)
                    if (shiftClosePosts.size == 1 && response.statusCode == 200) {
                        throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Dropped committed shift count reply")
                    }
                }
                if (request.method == HttpMethod.POST && request.path.endsWith("/sales/online-cash")) {
                    retainedOnlineCommit = request
                    if (dropOnlineCommitReply && response.statusCode in 200..201) {
                        dropOnlineCommitReply = false
                        // Qualifier fault: Laravel has replied after commit, but the client loses its reply.
                        throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Qualifier dropped online committed reply")
                    }
                }
                if (request.method == HttpMethod.POST && request.path.endsWith("/offline-events")) {
                    if (response.statusCode in 200..201) {
                        retainedOfflineCommit = request
                    }
                    if (dropOfflineCommitReply && response.statusCode in 200..201) {
                        dropOfflineCommitReply = false
                        // Qualifier fault: Laravel committed offline intake, client drops reply before recording ACK.
                        throw HttpTransportException(HttpTransportException.CATEGORY_NETWORK_IO, "Qualifier dropped offline committed reply")
                    }
                }
                return response
            }
        }

        val client = SmallTraderReadClient(transport, origin, allowHttpLoopback = true)
        val primaryLogin = loginRealStaff(
            client,
            device,
            credentials.require("email").asString(),
            credentials.require("password").asString()
        )
        val primaryToken = primaryLogin.token
        val context = ApplicationProvider.getApplicationContext<Context>()
        val crypto = JvmAesGcmCryptoEngine()

        // Production restricted entry must remain OFF unless explicitly enabled at build time.
        assertFalse(BuildConfig.OFFLINE_OWNER_PILOT)
        assertNull(RestrictedOfflineWorkspace.open(context, origin))

        var ilsCompany: ServerUlid? = null
        var ilsOnlineEventId: ClientUuid? = null
        var ilsOnlineRejectedEventId: ClientUuid? = null
        var ilsOnlineRejectProductId: ServerUlid? = null
        var ilsLeaseId: ClientUuid? = null
        var ilsProductId: ServerUlid? = null
        var ilsProductUnitId: ServerUlid? = null
        var ilsWarehouseId: ServerUlid? = null
        var ilsCashAccountId: ServerUlid? = null
        var ilsWalkInCustomerId: ServerUlid? = null
        var ilsCatalogVersion: String? = null
        var ilsExclusiveTaxId: ServerUlid? = null
        var ilsMinorUnits: Int = 2
        var ilsOffline1Id: String? = null

        suspend fun openScopedSessionRepo(
            login: AuthLoginSuccessResponse,
            scopedDevice: ClientUuid,
            targetCompany: ServerUlid,
            prefix: String = "paired",
            roomFile: File? = null
        ): Triple<File, OutboxDatabase, Pair<OutboxRepositoryImpl, ProductionTraderRepository>> {
            val bootstrap = requireSuccess(client.getBootstrap(login.token, targetCompany))
            if (roomFile != null) assertTrue("reports.financial.view" in bootstrap.staff.permissions)
            val dbFile = roomFile ?: File(context.filesDir, "$prefix-${ClientUuid.random().value}.db")
            val db = OutboxDatabase.buildDatabase(context, dbFile.absolutePath, allowMainThreadQueries = true)
            val authScope = CurrentAuthScope(targetCompany, login.actor.id, scopedDevice, login.token, 1L)
            val leaseStore = SqliteOfflineLeaseStore(crypto, bootIdentity = { "paired-jvm-boot" }) {
                db.openHelper.writableDatabase
            }
            val outbox = OutboxRepositoryImpl(
                database = db,
                payloadCipher = OutboxPayloadCipher(crypto),
                requireLeaseAuthorization = true,
                leaseAuthority = { l, e -> leaseStore.authorizesCapture(l, e) }
            )
            val repo = ProductionTraderRepository.fromReadReady(
                readReady = StaffAuthState.ReadReady(
                    session = StaffSessionRecord(
                        token = login.token,
                        actorUlid = login.actor.id,
                        deviceUuid = scopedDevice,
                        passwordEpoch = login.actor.passwordEpoch,
                        expiresAt = login.expiresAt,
                        selectedCompanyId = targetCompany,
                        roleLabel = bootstrap.staff.role,
                        actorName = bootstrap.staff.name,
                        actorEmail = login.actor.email,
                        createdAt = Instant.now().toString()
                    ),
                    bootstrap = bootstrap
                ),
                outboxRepository = outbox,
                transport = transport,
                baseOrigin = origin,
                commandStore = if (roomFile == null) InMemoryMerchantCommandStore() else RoomMerchantCommandStore(db, crypto),
                authScopeProvider = { authScope },
                merchantReadClient = MerchantReadClient(
                    transport = transport,
                    baseOrigin = origin,
                    allowHttpLoopback = true,
                    tokenProvider = MerchantReadTokenProvider { reqCompany, _ ->
                        if (reqCompany == targetCompany) login.token else null
                    }
                ),
                offlineLeaseStore = leaseStore
            ).also { it.isOfflineSalesCapabilityEnabled = true }
            return Triple(dbFile, db, outbox to repo)
        }

        try {
            // Separate coroutine methods preserve ordered fixtures without one oversized state machine.
            suspend fun runFixtureScenarios() {
                val fixtures = handoff.require("fixtures").asArray()
                assertEquals(3, fixtures.size)

                for (index in 0 until fixtures.size) {
                    val fixture = fixtures[index].asObject()
                    val key = fixture.require("key").asString()
                    val company = ServerUlid.parse(fixture.require("company").asString())
                    val bootstrap = requireSuccess(client.getBootstrap(primaryToken, company))
                    assertEquals(fixture.require("currency").asString(), bootstrap.baseCurrency)

                    val auth = CurrentAuthScope(company, primaryLogin.actor.id, device, primaryToken, 1L)
                    val readyState = StaffAuthState.ReadReady(
                        session = StaffSessionRecord(
                            token = primaryToken,
                            actorUlid = primaryLogin.actor.id,
                            deviceUuid = device,
                            passwordEpoch = primaryLogin.actor.passwordEpoch,
                            expiresAt = primaryLogin.expiresAt,
                            selectedCompanyId = company,
                            roleLabel = bootstrap.staff.role,
                            actorName = bootstrap.staff.name,
                            actorEmail = primaryLogin.actor.email,
                            createdAt = Instant.now().toString()
                        ),
                        bootstrap = bootstrap
                    )
                    val file = File(context.filesDir, "paired-$key-${ClientUuid.random().value}.db")
                    fun open() = OutboxDatabase.buildDatabase(context, file.absolutePath, allowMainThreadQueries = true)
                    var db = open()

                    suspend fun buildRepository(
                        requireLeaseAuth: Boolean = true,
                        baseOrigin: String = origin,
                        allowHttpLoopback: Boolean = true
                    ): ProductionTraderRepository {
                        val lease = SqliteOfflineLeaseStore(crypto, bootIdentity = { "paired-jvm-boot" }) {
                            db.openHelper.writableDatabase
                        }
                        val outbox = OutboxRepositoryImpl(
                            database = db,
                            payloadCipher = OutboxPayloadCipher(crypto),
                            requireLeaseAuthorization = requireLeaseAuth,
                            leaseAuthority = { l, e -> lease.authorizesCapture(l, e) }
                        )
                        return ProductionTraderRepository.fromReadReady(
                            readReady = readyState,
                            outboxRepository = outbox,
                            transport = transport,
                            baseOrigin = baseOrigin,
                            commandStore = InMemoryMerchantCommandStore(),
                            authScopeProvider = { auth },
                            allowHttpLoopback = allowHttpLoopback,
                            offlineLeaseStore = lease
                        ).also { it.isOfflineSalesCapabilityEnabled = true }
                    }

                    // Exercise the same merchant client construction as the authenticated app.
                    if (index == 0) {
                        assertTrue(runCatching { buildRepository(allowHttpLoopback = false) }
                            .exceptionOrNull() is IllegalArgumentException)
                        assertTrue(runCatching { buildRepository(baseOrigin = "http://example.invalid") }
                            .exceptionOrNull() is IllegalArgumentException)
                    }
                    var repo = buildRepository()
                    try {
                        val cmu = repo.currencyMinorUnits
                        if (bootstrap.baseCurrency == "JOD") assertEquals(3, cmu) else assertEquals(2, cmu)

                        repo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                        val products = repo.getProducts()
                        val product = products.single { it.id == fixture.require("product").asString() }
                        val taxMode = fixture.require("offline_tax_mode").asString()

                        when (key) {
                            "ils_exclusive" -> {
                                ilsCompany = company
                                ilsMinorUnits = cmu
                                ilsProductId = ServerUlid.parse(product.id)
                                ilsProductUnitId = ServerUlid.parse(requireNotNull(product.productUnitId))
                                ilsWarehouseId = bootstrap.defaultWarehouse.id
                                ilsCashAccountId = bootstrap.approvedCashAccount.id
                                ilsWalkInCustomerId = bootstrap.walkInCustomerId
                                ilsCatalogVersion = bootstrap.catalogSnapshotVersion

                                val exclTaxId = ServerUlid.parse(requireNotNull(fixture.optionalString("tax_exclusive")))
                                val inclTaxId = ServerUlid.parse(requireNotNull(fixture.optionalString("tax_inclusive")))
                                ilsExclusiveTaxId = exclTaxId
                                val exclTax = bootstrap.taxes.single { it.id == exclTaxId }
                                val inclTax = bootstrap.taxes.single { it.id == inclTaxId }
                                assertEquals("exclusive", exclTax.calculation)
                                assertEquals("inclusive", inclTax.calculation)

                                // 1) Online ILS exclusive tax + fractional qty + post-commit reply drop + status recovery + replay + 409
                                val onlineExclItem = BasketItem(
                                    product = product,
                                    quantity = BigDecimal("1.5"),
                                    unitPriceExact = BigDecimal("10.00"),
                                    taxRateId = exclTax.id.value,
                                    taxRateExact = exclTax.rate.value,
                                    isTaxInclusive = false
                                )
                                dropOnlineCommitReply = true
                                val held = repo.recordSale(invoiceFor(listOf(onlineExclItem), cmu)).getOrThrow()
                                assertEquals("unknown_ack", held.outboxStatus)
                                assertNull(held.serverInvoiceUlid)
                                val online1 = repo.checkHeldSaleStatus(requireNotNull(held.clientEventId)).getOrThrow()
                                val invUlid = requireNotNull(online1.serverInvoiceUlid)
                                val payUlid = requireNotNull(online1.serverPaymentUlid)
                                assertNotEquals(invUlid, payUlid)
                                ilsOnlineEventId = ClientUuid.parse(requireNotNull(online1.clientEventId))

                                // Idempotent status check yields identical server IDs
                                val recheck = repo.checkHeldSaleStatus(requireNotNull(online1.clientEventId)).getOrThrow()
                                assertEquals(invUlid, recheck.serverInvoiceUlid)
                                assertEquals(payUlid, recheck.serverPaymentUlid)

                                // Same-event HTTP replay returns 200 with identical IDs; changed payload returns 409
                                val origOnline = requireNotNull(retainedOnlineCommit)
                                val replayResp = upstream.execute(origOnline)
                                assertEquals(200, replayResp.statusCode)
                                val replayObj = StrictJsonParser.parseObject(replayResp.body)
                                assertEquals(invUlid, replayObj.require("invoice_id").asString())
                                assertEquals(payUlid, replayObj.require("payment_id").asString())
                                assertDecimal6("17.400000", replayObj.require("grand_total").asString())
                                assertDecimal6("17.400000", replayObj.require("amount_paid").asString())
                                assertDecimal6("0.000000", replayObj.require("change_returned").asString())
                                assertOnlineWireTotals(ilsOnlineEventId.value, "17.400000")
                                val origOnlineBody = requireNotNull(origOnline.body)
                                val changedOnlineBody = origOnlineBody.replace("10.000000", "11.000000")
                                check(changedOnlineBody != origOnlineBody) { "Expected retained online price lexeme" }
                                assertEquals(409, upstream.execute(origOnline.copy(body = changedOnlineBody)).statusCode)

                                // 2) Online ILS inclusive tax + fractional qty
                                val onlineInclItem = BasketItem(
                                    product = product,
                                    quantity = BigDecimal("1.25"),
                                    unitPriceExact = BigDecimal("10.00"),
                                    taxRateId = inclTax.id.value,
                                    taxRateExact = inclTax.rate.value,
                                    isTaxInclusive = true
                                )
                                val online2 = repo.recordSale(invoiceFor(listOf(onlineInclItem), cmu)).getOrThrow()
                                assertEquals("CONFIRMED", online2.outboxStatus)
                                assertNotNull(online2.serverInvoiceUlid)
                                assertNotNull(online2.serverPaymentUlid)
                                assertFalse(online2.serverInvoiceNumber.isNullOrBlank())
                                assertFalse(online2.serverPaymentReceiptNumber.isNullOrBlank())
                                assertOnlineWireTotals(requireNotNull(online2.clientEventId), "12.500000")

                                // 3) Online ILS noTax + fractional qty
                                val onlineNoTaxItem = BasketItem(
                                    product = product,
                                    quantity = BigDecimal("0.75"),
                                    unitPriceExact = BigDecimal("10.00"),
                                    taxRateId = null,
                                    taxRateExact = BigDecimal.ZERO,
                                    isTaxInclusive = false
                                )
                                val online3 = repo.recordSale(invoiceFor(listOf(onlineNoTaxItem), cmu)).getOrThrow()
                                assertEquals("CONFIRMED", online3.outboxStatus)
                                assertNotNull(online3.serverInvoiceUlid)
                                assertOnlineWireTotals(requireNotNull(online3.clientEventId), "7.500000")

                                // 4) Offline lease + RestrictedOfflineWorkspace test-injected Keystore/boot/device gate (no fake auth!)
                                // Online sales mutated inventory_balances and advanced CatalogSnapshot; refresh catalog before lease request.
                                repo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                                val lease = repo.acquireOfflineSaleLease().getOrThrow()
                                ilsLeaseId = lease.leaseId
                                assertEquals(exclTax.id, lease.taxRateId)
                                assertEquals("exclusive", lease.taxCalculation)

                                val restrictedDir = File(context.filesDir, "paired-restricted-${ClientUuid.random().value}").apply { mkdirs() }
                                try {
                                    val backendKey: SecretKey = requireNotNull(crypto.secretKey)
                                    val testKeystoreCrypto = AndroidKeyStoreCryptoEngine(
                                        keyAlias = "paired_restricted_test_key",
                                        backend = object : KeyStoreBackend {
                                            override fun getKey(alias: String): SecretKey = backendKey
                                            override fun generateKey(alias: String): SecretKey = backendKey
                                        }
                                    )
                                    val identityFile = File(restrictedDir, "identity.json").apply {
                                        writeText("""{"device_id":"${device.value}"}""")
                                    }
                                    val sessionFile = File(restrictedDir, "session.bin")
                                    val bootstrapFile = File(restrictedDir, "bootstrap.bin")
                                    val sessionStore = DefaultSecureStaffSessionStore(
                                        sessionFile = sessionFile,
                                        installationStore = InstallationIdentityStore(identityFile),
                                        cryptoEngine = testKeystoreCrypto,
                                        packageName = context.packageName
                                    )
                                    sessionStore.saveSession(readyState.session)
                                    val leaseStore = SqliteOfflineLeaseStore(crypto, bootIdentity = { "paired-jvm-boot" }) {
                                        db.openHelper.writableDatabase
                                    }
                                    val bootstrapStore = RestrictedOfflineBootstrapStore(
                                        file = AtomicFile(bootstrapFile),
                                        crypto = testKeystoreCrypto,
                                        sessions = sessionStore
                                    )
                                    bootstrapStore.save(repo, lease, leaseStore)
                                    repo.close(); db.close()

                                    db = open()
                                    val restrictedLeases = SqliteOfflineLeaseStore(crypto, bootIdentity = { "paired-jvm-boot" }) {
                                        db.openHelper.writableDatabase
                                    }
                                    val workspace = RestrictedOfflineWorkspace.compose(
                                        db = db,
                                        leases = restrictedLeases,
                                        bootstraps = bootstrapStore,
                                        baseOrigin = origin,
                                        ownerPilotEnabled = true,
                                        payloadCipher = OutboxPayloadCipher(crypto),
                                        commandStore = RoomMerchantCommandStore(db, testKeystoreCrypto)
                                    )!!
                                    try {
                                        withTimeout(5000) {
                                            while (workspace.products.value.isEmpty()) delay(10)
                                        }
                                        val restrictedProduct = workspace.products.value.single { it.id == product.id }
                                        val restrictedLine = BasketItem(
                                            product = restrictedProduct,
                                            quantity = BigDecimal("1.5"),
                                            unitPriceExact = requireNotNull(restrictedProduct.priceExact),
                                            taxRateId = lease.taxRateId?.value,
                                            taxRateExact = lease.taxRate?.value ?: BigDecimal.ZERO,
                                            isTaxInclusive = lease.taxCalculation == "inclusive"
                                        )
                                        val restrictedCaptured = workspace.capture(
                                            invoiceFor(listOf(restrictedLine), cmu, lease.issuedAt)
                                        ).getOrThrow()
                                        assertEquals("pending", restrictedCaptured.outboxStatus)
                                        assertNotNull(restrictedCaptured.localReceiptNumber)
                                        assertEquals(1, workspace.pending().count)
                                        ilsOffline1Id = requireNotNull(restrictedCaptured.clientEventId)
                                    } finally {
                                        workspace.close()
                                    }
                                } finally {
                                    restrictedDir.deleteRecursively()
                                }

                                // 5) Reopen repository offline, capture 2nd offline sale, recreate DB/repo, reconnect & sync (with offline reply drop)
                                db = open()
                                repo = buildRepository()
                                repo.isNetworkOffline = true
                                val offlineLine2 = BasketItem(
                                    product = product,
                                    quantity = BigDecimal("2.25"),
                                    unitPriceExact = BigDecimal("10.00"),
                                    taxRateId = exclTax.id.value,
                                    taxRateExact = exclTax.rate.value,
                                    isTaxInclusive = false
                                )
                                val offline2 = repo.recordSale(invoiceFor(listOf(offlineLine2), cmu)).getOrThrow()
                                assertEquals("pending", offline2.outboxStatus)
                                assertEquals(2, repo.getPendingOfflineSalesCount())

                                // Repository recreation across restart
                                repo.close(); db.close()
                                db = open()
                                repo = buildRepository()
                                assertEquals(2, repo.getPendingOfflineSalesCount())

                                // Reconnect: drop first POST /offline-events reply -> timeout -> second sync recovers via status & confirms both
                                repo.isNetworkOffline = false
                                dropOfflineCommitReply = true
                                val sync1 = repo.syncOfflineSales().getOrThrow()
                                assertEquals(0, sync1.confirmedCount)
                                assertEquals(1, sync1.timeoutCount)
                                assertTrue(sync1.stoppedEarly)

                                val sync2 = repo.syncOfflineSales().getOrThrow()
                                assertEquals(2, sync2.confirmedCount)
                                val delivered = listOf(ilsOffline1Id, offline2.clientEventId).map { eventId ->
                                    repo.getInvoices().single { it.clientEventId == eventId }
                                }
                                assertTrue(delivered.all { !it.serverInvoiceNumber.isNullOrBlank() })
                                assertEquals(2, delivered.map { it.serverInvoiceNumber }.distinct().size)
                                assertEquals(0, repo.getPendingOfflineSalesCount())
                                assertOfflineWireTotal(requireNotNull(ilsOffline1Id), "17.400000")
                                assertOfflineWireTotal(requireNotNull(offline2.clientEventId), "26.100000")

                                // Offline same-event replay (200 same IDs) and changed-payload 409 (zero extra)
                                val origOffline = requireNotNull(retainedOfflineCommit)
                                val offReplay = upstream.execute(origOffline)
                                assertEquals(200, offReplay.statusCode)
                                val offReplayObj = StrictJsonParser.parseObject(offReplay.body)
                                val offOutcome = offReplayObj.require("outcome").asObject()
                                val offRootObj = StrictJsonParser.parseObject(requireNotNull(origOffline.body))
                                val origEventObj = offRootObj.require("event").asObject()
                                val origFirstLine = origEventObj.require("lines").asArray()[0].asObject()
                                val mutatedPrice = MoneyAmount("11.000000")
                                val mutatedCalc = SalesLineCalculator.calculate(
                                    quantity = PositiveDecimalQuantity.fromPositiveString(origFirstLine.require("quantity").asString()),
                                    unitPrice = mutatedPrice,
                                    taxPercentage = TaxPercentage.fromString(origFirstLine.require("tax_rate").asString()),
                                    taxInclusive = (origFirstLine.require("tax_inclusive") as StrictJsonBoolean).value,
                                    minorUnits = cmu
                                )
                                val mutatedLine = StrictJsonObject(
                                    origFirstLine.properties.toMutableMap().apply {
                                        put("unit_price", StrictJsonString(mutatedPrice.toPlainString()))
                                        put("tax_amount", StrictJsonString(mutatedCalc.taxAmount.toPlainString()))
                                        put("line_total", StrictJsonString(mutatedCalc.lineTotal.toPlainString()))
                                    }
                                )
                                val origPaymentObj = origEventObj.require("payment").asObject()
                                val mutatedPayment = StrictJsonObject(
                                    origPaymentObj.properties.toMutableMap().apply {
                                        put("amount_tendered", StrictJsonString(mutatedCalc.lineTotal.toPlainString()))
                                        put("amount_settled", StrictJsonString(mutatedCalc.lineTotal.toPlainString()))
                                        put("change_returned", StrictJsonString("0.000000"))
                                    }
                                )
                                val mutatedEvent = StrictJsonObject(
                                    origEventObj.properties.toMutableMap().apply {
                                        put("lines", StrictJsonArray(listOf(mutatedLine)))
                                        put("payment", mutatedPayment)
                                    }
                                )
                                val mutatedDigest = PayloadDigest.fromBytes(
                                    CanonicalJsonSerializer.serialize(mutatedEvent).toByteArray(StandardCharsets.UTF_8)
                                )
                                val changedOffReq = StrictJsonObject(
                                    offRootObj.properties.toMutableMap().apply {
                                        put("event", mutatedEvent)
                                        put("payload_digest", StrictJsonString(mutatedDigest.value))
                                    }
                                )
                                val offConflict = upstream.execute(
                                    origOffline.copy(body = CanonicalJsonSerializer.serialize(changedOffReq))
                                )
                                assertEquals(409, offConflict.statusCode)
                                assertEquals(
                                    offOutcome.require("invoice_id").asString(),
                                    StrictJsonParser.parseObject(upstream.execute(origOffline).body)
                                        .require("outcome").asObject().require("invoice_id").asString()
                                )

                                // 6) Stock conflict (STOCK_UNAVAILABLE): capture offline qty 2.5 > 1.0 server stock -> sync -> held with original bytes & reason
                                val lowStockId = requireNotNull(fixture.optionalString("low_stock_product"))
                                val lowStockProduct = products.single { it.id == lowStockId }
                                repo.isNetworkOffline = true
                                val stockConflictLine = BasketItem(
                                    product = lowStockProduct,
                                    quantity = BigDecimal("2.5"),
                                    unitPriceExact = BigDecimal("10.00"),
                                    taxRateId = exclTax.id.value,
                                    taxRateExact = exclTax.rate.value,
                                    isTaxInclusive = false
                                )
                                val stockCaptured = repo.recordSale(invoiceFor(listOf(stockConflictLine), cmu)).getOrThrow()
                                val stockEventId = ClientUuid.parse(requireNotNull(stockCaptured.clientEventId))
                                val outbox = OutboxRepositoryImpl(db, payloadCipher = OutboxPayloadCipher(crypto))
                                val stockOriginalRecord = requireNotNull(outbox.getRecord(company, auth.actorId, device, stockEventId))

                                repo.isNetworkOffline = false
                                observedExchanges.clear()
                                val stockSync = repo.syncOfflineSales().getOrThrow()
                                assertEquals(0, stockSync.confirmedCount)
                                assertEquals(1, stockSync.conflictCount)
                                val stockAfter = requireNotNull(outbox.getRecord(company, auth.actorId, device, stockEventId))
                                assertEquals(OutboxStatus.CONFLICT, stockAfter.status)
                                assertEquals(SyncDiagnostics.BUSINESS_CONFLICT, stockAfter.deliveryState.errorMessage)
                                assertEquals(stockOriginalRecord.payloadDigest, stockAfter.payloadDigest)
                                assertArrayEquals(stockOriginalRecord.payloadBytes, stockAfter.payloadBytes)
                                assertTrue(repo.getRejectedCashSales().any { it.clientEventId == stockEventId.value })
                                assertTrue(
                                    observedExchanges.any {
                                        it.method == HttpMethod.POST &&
                                            it.path.endsWith("/offline-events") &&
                                            it.statusCode == 409 &&
                                            it.body.contains("STOCK_UNAVAILABLE")
                                    }
                                )

                                // 7) Stale tax conflict (STALE_TAX): offline event with non-lease tax_rate_id -> sync -> held with original bytes & reason
                                val staleTaxLineCalc = SalesLineCalculator.calculate(
                                    quantity = PositiveDecimalQuantity("1.500000"),
                                    unitPrice = MoneyAmount("10.000000"),
                                    taxPercentage = inclTax.rate,
                                    taxInclusive = true,
                                    minorUnits = cmu
                                )
                                val staleTaxEventId = ClientUuid.random()
                                val staleTaxEvent = OfflineSaleEventV2(
                                    clientEventId = staleTaxEventId,
                                    eventVersion = 2,
                                    companyId = company,
                                    actorId = auth.actorId,
                                    deviceId = device,
                                    deviceLeaseId = lease.leaseId,
                                    capturedAt = lease.issuedAt,
                                    customerId = bootstrap.walkInCustomerId,
                                    currency = lease.currency,
                                    warehouseId = lease.warehouseId,
                                    cashAccountId = lease.cashAccountId,
                                    catalogSnapshotVersion = lease.catalogSnapshotVersion,
                                    localReceiptNumber = "LOCAL-STALE-TAX",
                                    lines = listOf(
                                        OfflineSaleLineV2(
                                            productId = ServerUlid.parse(product.id),
                                            productUnitId = ServerUlid.parse(requireNotNull(product.productUnitId)),
                                            unitId = ServerUlid.parse(requireNotNull(product.productUnitId)),
                                            conversionToBase = PositiveDecimalQuantity("1.000000"),
                                            quantity = PositiveDecimalQuantity("1.500000"),
                                            unitPrice = MoneyAmount("10.000000"),
                                            taxRateId = inclTax.id,
                                            taxRate = inclTax.rate,
                                            taxInclusive = true,
                                            taxAmount = staleTaxLineCalc.taxAmount,
                                            lineTotal = staleTaxLineCalc.lineTotal
                                        )
                                    ),
                                    payment = OfflineSalePaymentV2(
                                        mode = "full",
                                        paymentMethod = "cash",
                                        cashAccountId = lease.cashAccountId,
                                        amountTendered = staleTaxLineCalc.lineTotal,
                                        amountSettled = staleTaxLineCalc.lineTotal,
                                        changeReturned = MoneyAmount("0.000000")
                                    )
                                )
                                val unguardedOutbox = OutboxRepositoryImpl(
                                    database = db,
                                    payloadCipher = OutboxPayloadCipher(crypto),
                                    requireLeaseAuthorization = false
                                )
                                assertTrue(unguardedOutbox.captureLeaseSale(lease, staleTaxEvent) {} is CaptureResult.Created)
                                val staleOriginalRecord = requireNotNull(outbox.getRecord(company, auth.actorId, device, staleTaxEventId))

                                observedExchanges.clear()
                                val staleSync = repo.syncOfflineSales().getOrThrow()
                                assertEquals(0, staleSync.confirmedCount)
                                assertEquals(1, staleSync.conflictCount)
                                val staleAfter = requireNotNull(outbox.getRecord(company, auth.actorId, device, staleTaxEventId))
                                assertEquals(OutboxStatus.CONFLICT, staleAfter.status)
                                assertEquals(SyncDiagnostics.BUSINESS_CONFLICT, staleAfter.deliveryState.errorMessage)
                                assertEquals(staleOriginalRecord.payloadDigest, staleAfter.payloadDigest)
                                assertArrayEquals(staleOriginalRecord.payloadBytes, staleAfter.payloadBytes)
                                assertEquals(2, repo.getRejectedCashSales().size)
                                assertTrue(
                                    observedExchanges.any {
                                        it.method == HttpMethod.POST &&
                                            it.path.endsWith("/offline-events") &&
                                            it.statusCode == 409 &&
                                            it.body.contains("STALE_TAX")
                                    }
                                )

                                // Keep terminal-rejection coverage in its own coroutine below the JVM method-size limit.
                                suspend fun runOnlineRejectionScenarios() {
                                    // 8) Online cash definitive terminal rejection, state repair + replay, altered-digest, restart recovery & unknown tender semantics
                                    val onlineRejectId = requireNotNull(fixture.optionalString("online_reject_product"))
                                    ilsOnlineRejectProductId = ServerUlid.parse(onlineRejectId)
                                    val onlineRejectProduct = products.single { it.id == onlineRejectId }

                                    // 8a. Online sale qty 2.0 > 1.0 stock with over-tender (50.00 / change 26.80) -> definitive rejection
                                    val rejLine = BasketItem(
                                        product = onlineRejectProduct,
                                        quantity = BigDecimal("2.0"),
                                        unitPriceExact = BigDecimal("10.00"),
                                        taxRateId = exclTax.id.value,
                                        taxRateExact = exclTax.rate.value,
                                        isTaxInclusive = false
                                    )
                                    val rejInvoice = invoiceFor(
                                        items = listOf(rejLine),
                                        minorUnits = cmu,
                                        cashReceivedExact = BigDecimal("50.00"),
                                        changeReturnedExact = BigDecimal("26.80")
                                    )
                                    val rejEventId = ClientUuid.parse(requireNotNull(rejInvoice.clientEventId))
                                    ilsOnlineRejectedEventId = rejEventId
                                    observedExchanges.clear()
                                    val rejResult = repo.recordSale(rejInvoice).getOrThrow()
                                    assertEquals("rejected", rejResult.outboxStatus)
                                    assertNull(rejResult.serverInvoiceUlid)
                                    assertNull(rejResult.serverPaymentUlid)
                                    assertTrue(rejResult.hasLocalTenderDetails)
                                    assertEquals(0, BigDecimal("50.00").compareTo(rejResult.cashReceivedExact))
                                    assertEquals(0, BigDecimal("26.80").compareTo(rejResult.changeReturnedExact))
                                    assertTrue(
                                        observedExchanges.any {
                                            it.method == HttpMethod.POST &&
                                                it.path.endsWith("/sales/online-cash") &&
                                                it.statusCode == 409 &&
                                                it.body.contains("CONFLICT")
                                        }
                                    )
                                    assertTrue(
                                        observedExchanges.any {
                                            it.method == HttpMethod.GET &&
                                                it.path.endsWith("/offline-events/${rejEventId.value}/status") &&
                                                it.statusCode == 200 &&
                                                it.body.contains("parked_conflict") &&
                                                it.body.contains("INSUFFICIENT_STOCK") &&
                                                it.body.contains("rejected")
                                        }
                                    )
                                    val rejRecord = requireNotNull(outbox.getRecord(company, auth.actorId, device, rejEventId))
                                    assertEquals(OutboxStatus.REJECTED, rejRecord.status)
                                    assertNull(rejRecord.deliveryState.invoiceUlid)
                                    assertNull(rejRecord.deliveryState.paymentUlid)
                                    assertEquals("50.00" to "26.80", outbox.loadLocalTender(company, auth.actorId, device, rejEventId, rejRecord.payloadDigest))
                                    val origRejPost = requireNotNull(retainedOnlineCommit)

                                    // New event is blocked while terminal rejection is unacknowledged
                                    val blockedNewWhileHeld = repo.recordSale(
                                        invoiceFor(
                                            listOf(BasketItem(product, BigDecimal("1.0"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                                            cmu
                                        )
                                    )
                                    assertTrue(blockedNewWhileHeld.isFailure)

                                    // Altered payload on same client_event_id is rejected locally without mutating retained bytes
                                    val alteredLocal = repo.recordSale(
                                        invoiceFor(
                                            listOf(BasketItem(onlineRejectProduct, BigDecimal("1.0"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                                            cmu
                                        ).copy(id = rejEventId.value, clientEventId = rejEventId.value)
                                    )
                                    assertTrue(alteredLocal.isFailure)
                                    assertEquals(rejRecord.payloadDigest, outbox.getRecord(company, auth.actorId, device, rejEventId)!!.payloadDigest)

                                    // Restart while rejected restores hold + over-tender cash details
                                    repo.close(); db.close()
                                    db = open(); repo = buildRepository()
                                    val rejOutboxRestarted = OutboxRepositoryImpl(db, payloadCipher = OutboxPayloadCipher(crypto))
                                    val restoredRej = requireNotNull(repo.restoreHeldSale().getOrThrow())
                                    assertEquals(rejEventId.value, restoredRej.clientEventId)
                                    assertEquals("rejected", restoredRej.outboxStatus)
                                    assertNull(restoredRej.serverInvoiceUlid)
                                    assertNull(restoredRej.serverPaymentUlid)
                                    assertTrue(restoredRej.hasLocalTenderDetails)
                                    assertEquals(0, BigDecimal("50.00").compareTo(restoredRej.cashReceivedExact))
                                    assertEquals(0, BigDecimal("26.80").compareTo(restoredRej.changeReturnedExact))

                                    // 8b. State repair via Manager HTTP stock adjustment (+5.0 -> 6.0 stock), exact replay stays rejected
                                    val managerLogin = loginRealStaff(
                                        client,
                                        managerDevice,
                                        credentials.require("manager_email").asString(),
                                        credentials.require("manager_password").asString()
                                    )
                                    val (mgrDbFile, mgrDb, mgrPair) = openScopedSessionRepo(
                                        managerLogin,
                                        managerDevice,
                                        company,
                                        "paired-mgr-repair"
                                    )
                                    val (_, mgrRepo) = mgrPair
                                    try {
                                        qualifyCatalogReplay(transport, origin, company, onlineRejectId, managerLogin.token)
                                        val dir = requireNotNull(File(path).parentFile)
                                        qualifyProductCreation(mgrRepo, productPosts, transport, File(dir, "product-android.json"))
                                        for (account in listOf(null, bootstrap.approvedCashAccount.id)) {
                                            qualifyLegacyPurchase(transport, origin, company, fixture, mgrRepo, allExchanges, account) { managerLogin.token }
                                        }
                                        qualifyPartialReceipt(mgrRepo, fixture.require("paid_purchase_product").asString(),
                                            company, foreignCompany, upstream, grnPosts,
                                            File(dir, "grn-android-stock"))
                                        // Exercise the same on-demand reads as the live expense screen.
                                        val utilities = mgrRepo.loadExpenseCategories().getOrThrow().single { it.code == "PAIR-UTIL" }
                                        mgrRepo.refreshExpenses().getOrThrow()
                                        assertTrue(mgrRepo.getExpenses().isEmpty())
                                        val mgrSession = UserSession(
                                            id = managerLogin.actor.id.value,
                                            name = mgrRepo.actorName,
                                            username = managerLogin.actor.email,
                                            role = UserRole.MANAGER,
                                            branchNameAr = "الفرع الرئيسي",
                                            branchNameEn = "Main Branch",
                                            isDemoSession = false,
                                            deviceSessionName = managerDevice.value
                                        )
                                        mgrRepo.refreshProducts().getOrThrow()
                                        val product = requireNotNull(mgrRepo.findProductById(onlineRejectId))
                                        val price = requireNotNull(product.priceExact)
                                        val changed = price + BigDecimal("1.25")
                                        mgrRepo.updateProductPrice(product, changed, mgrSession).getOrThrow()
                                        val stale = MobileMerchantApiClient(transport, origin) { managerLogin.token }
                                            .changeSalePrice(company, ServerUlid.parse(onlineRejectId),
                                                ServerUlid.parse(requireNotNull(product.productUnitId)), price, (price + BigDecimal.ONE).setScale(2, RoundingMode.UNNECESSARY))
                                        assertEquals(409, (stale.exceptionOrNull() as? HttpTransportException)?.httpStatusCode)
                                        mgrRepo.refreshProducts().getOrThrow()
                                        assertEquals(0, changed.compareTo(requireNotNull(mgrRepo.findProductById(onlineRejectId)?.priceExact)))
                                        // Other sale vectors use the original catalog price.
                                        mgrRepo.updateProductPrice(requireNotNull(mgrRepo.findProductById(onlineRejectId)), price, mgrSession).getOrThrow()

                                        val expense = mgrRepo.recordExpense("Water bill", ExpenseCategory.OTHER,
                                            BigDecimal("4.25"), mgrSession, utilities.id, ClientUuid.random().value).getOrThrow()
                                        suspend fun checkHistory(reversed: Boolean) {
                                            mgrRepo.refreshExpenses().getOrThrow()
                                            val row = mgrRepo.getExpenses().single()
                                            assertEquals(expense.id, row.id)
                                            assertEquals("Water bill", row.titleEn)
                                            assertEquals(0, row.amountExact.compareTo(BigDecimal("4.25")))
                                            assertEquals("ILS", row.currency)
                                            assertFalse(row.voucherNumber.isNullOrBlank())
                                            assertEquals(expense.voucherNumber, row.voucherNumber)
                                            assertEquals("Water", row.categoryLabel(AppLanguage.EN))
                                            assertEquals("مياه", row.categoryLabel(AppLanguage.AR))
                                            assertEquals(reversed, row.reversed)
                                        }
                                        checkHistory(false)
                                        check(File(dir, "reverse.request").createNewFile())
                                        withTimeout(30000) {
                                            while (!File(dir, "reverse.done").exists()) delay(50)
                                        }
                                        checkHistory(true)
                                        val adjMovement = mgrRepo.adjustProductStockExact(
                                            productId = onlineRejectId,
                                            deltaExact = BigDecimal("5.000000"),
                                            reason = "Paired state repair after terminal rejection",
                                            operator = mgrSession
                                        ).getOrThrow()
                                        assertEquals(0, BigDecimal("5.000000").compareTo(adjMovement.deltaExact))
                                        assertEquals(0, BigDecimal("6.000000").compareTo(requireNotNull(adjMovement.resultingStockExact)))
                                        qualifyReviewedCashCount(context, company, shiftClosePosts, File(dir, "shift-count-android.json")) { file ->
                                            val (_, db, pair) = openScopedSessionRepo(managerLogin, managerDevice, company, roomFile = file)
                                            db to pair.second
                                        }
                                    } finally {
                                        mgrRepo.close()
                                        mgrDb.close()
                                        context.deleteDatabase(mgrDbFile.absolutePath)
                                        requireSuccess(client.authLogout(managerLogin.token, AuthLogoutRequest(managerDevice)))
                                    }

                                    // Exact HTTP replay after restock remains 409 CONFLICT; status lookup remains rejected with null IDs
                                    val exactReplayAfterRepair = upstream.execute(origRejPost)
                                    assertEquals(409, exactReplayAfterRepair.statusCode)
                                    val recheckedAfterRepair = repo.checkHeldSaleStatus(rejEventId.value).getOrThrow()
                                    assertEquals("rejected", recheckedAfterRepair.outboxStatus)
                                    assertNull(recheckedAfterRepair.serverInvoiceUlid)
                                    assertNull(recheckedAfterRepair.serverPaymentUlid)

                                    // Altered-digest HTTP replay returns 409 CONFLICT without altering server status/digest
                                    val origRejIntent = OnlineSaleIntentProfile.fromStrictJson(
                                        StrictJsonParser.parseObject(String(rejRecord.payloadBytes, StandardCharsets.UTF_8))
                                    )
                                    val alteredIntent = origRejIntent.copy(
                                        lines = listOf(origRejIntent.lines.single().copy(quantity = PositiveDecimalQuantity("1.000000"))),
                                        payment = origRejIntent.payment.copy(amount = MoneyAmount("11.600000"))
                                    )
                                    val alteredReplayHttp = upstream.execute(origRejPost.copy(body = alteredIntent.toWireRequestJson()))
                                    assertEquals(409, alteredReplayHttp.statusCode)
                                    val statusAfterAltered = upstream.execute(
                                        TransportRequest(
                                            method = HttpMethod.GET,
                                            path = "/api/mobile/v2/companies/${company.value}/offline-events/${rejEventId.value}/status",
                                            baseOrigin = origin,
                                            headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer $primaryToken")
                                        )
                                    )
                                    assertEquals(200, statusAfterAltered.statusCode)
                                    val statusAfterObj = StrictJsonParser.parseObject(statusAfterAltered.body)
                                    assertEquals("parked_conflict", statusAfterObj.require("status").asString())
                                    assertEquals(rejRecord.payloadDigest, statusAfterObj.require("payload_digest").asString())
                                    assertTrue(statusAfterObj.require("official_invoice") is StrictJsonNull)

                                    // Altered-digest local record vs server response in checkHeldSaleStatus preserves UNKNOWN_ACK hold
                                    val (altDbFile, altDb, altPair) = openScopedSessionRepo(
                                        primaryLogin,
                                        device,
                                        company,
                                        "paired-alt-digest"
                                    )
                                    val (altOutbox, altRepo) = altPair
                                    try {
                                        assertTrue(
                                            altOutbox.captureOnlineSaleIntent(
                                                companyId = company,
                                                actorId = auth.actorId,
                                                deviceId = device,
                                                currencyMinorUnits = cmu,
                                                profile = alteredIntent
                                            ) is CaptureResult.Created
                                        )
                                        val altClaim = altOutbox.claimNextBatch(company, auth.actorId, device, 1, 30_000L, rejEventId)
                                        assertTrue(altOutbox.recordTimeout(company, auth.actorId, device, rejEventId, altClaim.claimToken, SyncDiagnostics.TRANSIENT_TIMEOUT))
                                        val altChecked = altRepo.checkHeldSaleStatus(rejEventId.value).getOrThrow()
                                        assertEquals("unknown_ack", altChecked.outboxStatus)
                                        assertNull(altChecked.serverInvoiceUlid)
                                        assertEquals(rejEventId.value, altRepo.restoreHeldSale().getOrThrow()?.clientEventId)
                                    } finally {
                                        altRepo.close()
                                        altDb.close()
                                        context.deleteDatabase(altDbFile.absolutePath)
                                    }

                                    // 8c. Local acknowledgement executes zero HTTP requests, then intentional corrected new event succeeds
                                    val httpBeforeAck = allExchanges.size
                                    repo.acknowledgeRejectedSale(rejEventId.value).getOrThrow()
                                    assertEquals(httpBeforeAck, allExchanges.size)
                                    assertEquals(OutboxStatus.REJECTION_ACKNOWLEDGED, rejOutboxRestarted.getRecord(company, auth.actorId, device, rejEventId)!!.status)
                                    assertNull(repo.restoreHeldSale().getOrThrow())
                                    assertFalse(repo.invoicesFlow.value.any { it.clientEventId == rejEventId.value })
                                    assertTrue(repo.recordSale(restoredRej).isFailure)

                                    repo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                                    val refreshedOnlineRejectProduct = repo.getProducts().single { it.id == onlineRejectId }
                                    val corrInvoice = invoiceFor(
                                        items = listOf(
                                            BasketItem(
                                                product = refreshedOnlineRejectProduct,
                                                quantity = BigDecimal("2.0"),
                                                unitPriceExact = BigDecimal("10.00"),
                                                taxRateId = exclTax.id.value,
                                                taxRateExact = exclTax.rate.value,
                                                isTaxInclusive = false
                                            )
                                        ),
                                        minorUnits = cmu,
                                        cashReceivedExact = BigDecimal("50.00"),
                                        changeReturnedExact = BigDecimal("26.80")
                                    )
                                    val corrPosted = repo.recordSale(corrInvoice).getOrThrow()
                                    assertEquals("CONFIRMED", corrPosted.outboxStatus)
                                    assertNotNull(corrPosted.serverInvoiceUlid)
                                    assertNotNull(corrPosted.serverPaymentUlid)
                                    assertNotEquals(corrPosted.serverInvoiceUlid, corrPosted.serverPaymentUlid)
                                    assertTrue(corrPosted.hasLocalTenderDetails)
                                    assertEquals(0, BigDecimal("50.00").compareTo(corrPosted.cashReceivedExact))
                                    assertEquals(0, BigDecimal("26.80").compareTo(corrPosted.changeReturnedExact))
                                    assertOnlineWireTotals(requireNotNull(corrPosted.clientEventId), "23.200000")

                                    // 8d. Pre-upgrade CONFLICT online intent (missing localTender) -> restart -> GET status-only -> REJECTED with unknown tender/change + corrupt local_cash fail-closed
                                    val oldConfEventId = ClientUuid.random()
                                    val oldConfProfile = OnlineSaleIntentProfile(
                                        actorId = auth.actorId,
                                        clientEventId = oldConfEventId,
                                        companyId = company,
                                        currency = bootstrap.baseCurrency,
                                        currencyMinorUnits = cmu,
                                        customerId = bootstrap.walkInCustomerId,
                                        deviceId = device,
                                        lines = listOf(
                                            OnlineSaleIntentLine(
                                                productId = ServerUlid.parse(onlineRejectId),
                                                productUnitId = ServerUlid.parse(requireNotNull(onlineRejectProduct.productUnitId)),
                                                conversionToBase = PositiveDecimalQuantity("1.000000"),
                                                quantity = PositiveDecimalQuantity("10.000000"),
                                                unitPrice = MoneyAmount("10.000000"),
                                                taxRateId = exclTax.id,
                                                taxRate = exclTax.rate,
                                                taxInclusive = false
                                            )
                                        ),
                                        payment = OnlineSaleIntentPayment("full", "cash", bootstrap.approvedCashAccount.id, MoneyAmount("116.000000")),
                                        warehouseId = bootstrap.defaultWarehouse.id
                                    )
                                    val activeOutbox = OutboxRepositoryImpl(db, payloadCipher = OutboxPayloadCipher(crypto))
                                    assertTrue(
                                        activeOutbox.captureOnlineSaleIntent(
                                            companyId = company,
                                            actorId = auth.actorId,
                                            deviceId = device,
                                            currencyMinorUnits = cmu,
                                            profile = oldConfProfile,
                                            localTender = null
                                        ) is CaptureResult.Created
                                    )
                                    val oldClaim = activeOutbox.claimNextBatch(company, auth.actorId, device, 1, 30_000L, oldConfEventId)
                                    assertTrue(activeOutbox.markClaimConflict(company, auth.actorId, device, oldConfEventId, oldClaim.claimToken, SyncDiagnostics.BUSINESS_CONFLICT))
                                    val oldConfPost = upstream.execute(
                                        TransportRequest(
                                            method = HttpMethod.POST,
                                            path = "/api/mobile/v2/companies/${company.value}/sales/online-cash",
                                            baseOrigin = origin,
                                            headers = mapOf(
                                                "Accept" to "application/json",
                                                "Content-Type" to "application/json; charset=utf-8",
                                                "Authorization" to "Bearer $primaryToken"
                                            ),
                                            body = oldConfProfile.toWireRequestJson()
                                        )
                                    )
                                    assertEquals(409, oldConfPost.statusCode)

                                    // Restart DB/repo -> restores old CONFLICT without HTTP and with unknown local tender
                                    repo.close(); db.close()
                                    db = open(); repo = buildRepository()
                                    val httpBeforeOldRestore = allExchanges.size
                                    val restoredOldConf = requireNotNull(repo.restoreHeldSale().getOrThrow())
                                    assertEquals(httpBeforeOldRestore, allExchanges.size)
                                    assertEquals(oldConfEventId.value, restoredOldConf.clientEventId)
                                    assertEquals("conflict", restoredOldConf.outboxStatus)
                                    assertFalse(restoredOldConf.hasLocalTenderDetails)
                                    assertNull(restoredOldConf.serverInvoiceUlid)
                                    assertNull(restoredOldConf.serverPaymentUlid)
                                    assertTrue(repo.recordSale(invoiceFor(listOf(BasketItem(product, BigDecimal("1.0"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)), cmu)).isFailure)

                                    // Status check reconciles old CONFLICT via GET /status ONLY (zero POST) -> REJECTED with hasLocalTenderDetails = false
                                    observedExchanges.clear()
                                    val reconciledOld = repo.checkHeldSaleStatus(oldConfEventId.value).getOrThrow()
                                    assertEquals(1, observedExchanges.count { it.method == HttpMethod.GET && it.path.endsWith("/offline-events/${oldConfEventId.value}/status") })
                                    assertTrue(observedExchanges.none { it.method == HttpMethod.POST })
                                    assertEquals("rejected", reconciledOld.outboxStatus)
                                    assertFalse(reconciledOld.hasLocalTenderDetails)
                                    assertNull(reconciledOld.serverInvoiceUlid)
                                    assertNull(reconciledOld.serverPaymentUlid)

                                    // Corrupted outbox_local_cash ciphertext fails closed to hasLocalTenderDetails = false across restart
                                    db.openHelper.writableDatabase.execSQL(
                                        "INSERT INTO outbox_local_cash (company_id, actor_id, device_id, client_event_id, payload_digest, encrypted_payload) VALUES (?, ?, ?, ?, ?, ?)",
                                        arrayOf<Any>(company.value, auth.actorId.value, device.value, oldConfEventId.value, oldConfProfile.computePayloadDigest().value, byteArrayOf(0x01, 0x02, 0x03))
                                    )
                                    repo.close(); db.close()
                                    db = open(); repo = buildRepository()
                                    val restoredCorrupt = requireNotNull(repo.restoreHeldSale().getOrThrow())
                                    assertEquals("rejected", restoredCorrupt.outboxStatus)
                                    assertFalse(restoredCorrupt.hasLocalTenderDetails)

                                    val httpBeforeOldAck = allExchanges.size
                                    repo.acknowledgeRejectedSale(oldConfEventId.value).getOrThrow()
                                    assertEquals(httpBeforeOldAck, allExchanges.size)
                                    assertNull(repo.restoreHeldSale().getOrThrow())

                                    // Offline conflicts remain untouched in CONFLICT alongside acknowledged online rejections; server history excludes rejected entries
                                    val outboxEnd = OutboxRepositoryImpl(db, payloadCipher = OutboxPayloadCipher(crypto))
                                    assertEquals(OutboxStatus.CONFLICT, outboxEnd.getRecord(company, auth.actorId, device, stockEventId)!!.status)
                                    assertEquals(OutboxStatus.CONFLICT, outboxEnd.getRecord(company, auth.actorId, device, staleTaxEventId)!!.status)
                                    assertEquals(2, repo.getRejectedCashSales().size)
                                    val serverHistory = repo.refreshInvoices().getOrThrow()
                                    assertEquals(6, serverHistory.size)
                                    assertFalse(serverHistory.any { it.clientEventId == rejEventId.value || it.clientEventId == oldConfEventId.value })
                                }
                                runOnlineRejectionScenarios()

                                // Draft #33 paired follow-up: save draft -> canonical stock reduction -> real recovery -> checkout blocked -> reduce qty -> post once
                                suspend fun runDraftShortageRecoveryScenario() {
                                    suspend fun pumpMainUntil(timeoutMs: Long = 15_000L, predicate: () -> Boolean) {
                                        withTimeout(timeoutMs) {
                                            while (!predicate()) {
                                                shadowOf(Looper.getMainLooper()).idle()
                                                delay(10)
                                            }
                                            shadowOf(Looper.getMainLooper()).idle()
                                        }
                                    }

                                    val draftProductId = requireNotNull(fixture.optionalString("online_reject_product"))
                                    repo.prepareOfflineCatalog(2, 30) {}.getOrThrow()

                                    val vmStore = ViewModelStore()
                                    val vm = ViewModelProvider(vmStore, TraderViewModelFactory(repo))[TraderViewModel::class.java]
                                    try {
                                        pumpMainUntil { !vm.uiState.value.isSubmittingSale && !vm.uiState.value.isPaymentUnverifiedHold }
                                        vm.setLanguage(AppLanguage.EN)

                                        val draftProd = vm.uiState.value.products.single { it.id == draftProductId }
                                        assertEquals(0, BigDecimal("4.000000").compareTo(draftProd.stockCountExact))

                                        vm.addProductToBasket(draftProd, BigDecimal("3"))
                                        val draftLine = vm.uiState.value.basket.single()
                                        vm.selectBasketLineTax(draftLine.lineId, exclTax.id.value)
                                        assertTrue(vm.saveCurrentBasketAsDraft("Paired draft shortage recovery"))
                                        val savedDraft = vm.uiState.value.savedDrafts.single()
                                        assertTrue(vm.uiState.value.basket.isEmpty())

                                        // Lower stock via canonical synthetic manager adjustment (4.000000 - 2.250000 = 1.750000)
                                        val mgrLogin = loginRealStaff(
                                            client,
                                            managerDevice,
                                            credentials.require("manager_email").asString(),
                                            credentials.require("manager_password").asString()
                                        )
                                        val (mgrDbFile, mgrDb, mgrPair) = openScopedSessionRepo(
                                            mgrLogin,
                                            managerDevice,
                                            company,
                                            "paired-mgr-draft-reduce"
                                        )
                                        val (_, mgrRepo) = mgrPair
                                        try {
                                            val mgrSession = UserSession(
                                                id = mgrLogin.actor.id.value,
                                                name = mgrRepo.actorName,
                                                username = mgrLogin.actor.email,
                                                role = UserRole.MANAGER,
                                                branchNameAr = "الفرع الرئيسي",
                                                branchNameEn = "Main Branch",
                                                isDemoSession = false,
                                                deviceSessionName = managerDevice.value
                                            )
                                            val decMovement = mgrRepo.adjustProductStockExact(
                                                productId = draftProductId,
                                                deltaExact = BigDecimal("-2.250000"),
                                                reason = "Paired draft shortage stock reduction",
                                                operator = mgrSession
                                            ).getOrThrow()
                                            assertEquals(0, BigDecimal("-2.250000").compareTo(decMovement.deltaExact))
                                            assertEquals(0, BigDecimal("1.750000").compareTo(requireNotNull(decMovement.resultingStockExact)))
                                        } finally {
                                            mgrRepo.close()
                                            mgrDb.close()
                                            context.deleteDatabase(mgrDbFile.absolutePath)
                                            requireSuccess(client.authLogout(mgrLogin.token, AuthLogoutRequest(managerDevice)))
                                        }

                                        // Resume using real recovery (HTTP lookup confirms lowered 1.750000 stock)
                                        observedExchanges.clear()
                                        vm.resumeSaleDraftAsync(savedDraft.id, allowInsufficientStock = true).getOrThrow()
                                        assertTrue(
                                            observedExchanges.any {
                                                it.method == HttpMethod.GET &&
                                                    it.path.endsWith("/products") &&
                                                    it.statusCode == 200
                                            }
                                        )
                                        val resumedState = vm.uiState.value
                                        assertEquals(savedDraft.id, resumedState.activeRecoveryDraftId)
                                        assertTrue(resumedState.isRecoveryStockCheckActive)
                                        assertTrue(resumedState.hasInsufficientBasketStock)
                                        assertEquals(listOf(savedDraft), resumedState.savedDrafts)
                                        val resumedLine = resumedState.basket.single()
                                        assertEquals(0, BigDecimal("3").compareTo(resumedLine.quantity))
                                        assertEquals(
                                            0,
                                            BigDecimal("1.750000").compareTo(resumedState.scopedAvailabilityFor(resumedLine.product).availableQuantityExact)
                                        )

                                        // Confirm checkout blocked while shortage persists
                                        vm.navigateTo(TraderScreen.INVOICE_REVIEW)
                                        vm.navigateTo(TraderScreen.CASH_PAYMENT)
                                        assertEquals(TraderScreen.INVOICE_REVIEW, vm.uiState.value.currentScreen)
                                        val postsBeforeBlocked = observedExchanges.count {
                                            it.method == HttpMethod.POST && it.path.endsWith("/sales/online-cash")
                                        }
                                        vm.updateCashInputText("50.00")
                                        vm.completeCashSale(asCreditDebt = false)
                                        assertEquals(
                                            postsBeforeBlocked,
                                            observedExchanges.count { it.method == HttpMethod.POST && it.path.endsWith("/sales/online-cash") }
                                        )
                                        assertTrue(vm.uiState.value.checkoutErrorEn.orEmpty().contains("Insufficient stock"))
                                        assertEquals(listOf(savedDraft), vm.uiState.value.savedDrafts)

                                        // Reduce quantity below available 1.750000 -> 1.25 -> unblock checkout -> post once
                                        assertTrue(vm.updateBasketLineQuantity(resumedLine.lineId, BigDecimal("1.25")))
                                        assertFalse(vm.uiState.value.hasInsufficientBasketStock)
                                        assertEquals(0, BigDecimal("1.25").compareTo(vm.uiState.value.basket.single().quantity))
                                        vm.navigateTo(TraderScreen.CASH_PAYMENT)
                                        assertEquals(TraderScreen.CASH_PAYMENT, vm.uiState.value.currentScreen)

                                        vm.updateCashInputText("14.50")
                                        observedExchanges.clear()
                                        vm.completeCashSale(asCreditDebt = false)
                                        pumpMainUntil {
                                            !vm.uiState.value.isSubmittingSale && vm.uiState.value.currentScreen == TraderScreen.RECEIPT
                                        }
                                        assertEquals(
                                            1,
                                            observedExchanges.count { it.method == HttpMethod.POST && it.path.endsWith("/sales/online-cash") }
                                        )

                                        val postedReceipt = requireNotNull(vm.uiState.value.activeReceipt)
                                        assertEquals("CONFIRMED", postedReceipt.outboxStatus)
                                        val postedInvoiceId = requireNotNull(postedReceipt.serverInvoiceUlid)
                                        val postedPaymentId = requireNotNull(postedReceipt.serverPaymentUlid)
                                        assertNotEquals(postedInvoiceId, postedPaymentId)
                                        assertEquals(1, postedReceipt.items.size)
                                        assertEquals(0, BigDecimal("1.25").compareTo(postedReceipt.items.single().quantity))
                                        assertOnlineWireTotals(requireNotNull(postedReceipt.clientEventId), "14.500000")
                                        assertTrue(vm.uiState.value.savedDrafts.none { it.id == savedDraft.id })
                                        assertNull(vm.uiState.value.activeRecoveryDraftId)
                                        assertFalse(vm.uiState.value.isRecoveryStockCheckActive)

                                        // Verify matching invoice line at reduced quantity, payment, stock movement, and remaining balance (0.500000)
                                        val invDetail = repo.getSalesInvoiceDetail(postedInvoiceId).getOrThrow()
                                        assertEquals("posted", invDetail.status)
                                        assertEquals("PAID_CASH", invDetail.paymentStatus)
                                        assertEquals(1, invDetail.lines.size)
                                        val invLine = invDetail.lines.single()
                                        assertEquals(ServerUlid.parse(draftProductId), invLine.productId)
                                        assertEquals(0, BigDecimal("1.250000").compareTo(invLine.quantity))
                                        assertEquals(0, BigDecimal("14.50").compareTo(invDetail.total))
                                        assertEquals(0, BigDecimal("14.50").compareTo(invDetail.paid))
                                        assertEquals(0, BigDecimal.ZERO.compareTo(invDetail.remaining))
                                        assertEquals(7, repo.refreshInvoices().getOrThrow().size)
                                    } finally {
                                        vmStore.clear()
                                    }
                                }
                                runDraftShortageRecoveryScenario()
                            }

                            "jod_inclusive" -> {
                                val exclTax = bootstrap.taxes.single {
                                    it.id == ServerUlid.parse(requireNotNull(fixture.optionalString("tax_exclusive")))
                                }
                                val inclTax = bootstrap.taxes.single {
                                    it.id == ServerUlid.parse(requireNotNull(fixture.optionalString("tax_inclusive")))
                                }
                                // Online JOD: inclusive (1.375), exclusive (1.125), noTax (0.375)
                                val jodOnline1 = repo.recordSale(
                                    invoiceFor(
                                        listOf(BasketItem(product, BigDecimal("1.375"), BigDecimal("10.00"), inclTax.id.value, inclTax.rate.value, true)),
                                        cmu
                                    )
                                ).getOrThrow()
                                val jodOnline2 = repo.recordSale(
                                    invoiceFor(
                                        listOf(BasketItem(product, BigDecimal("1.125"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                                        cmu
                                    )
                                ).getOrThrow()
                                val jodOnline3 = repo.recordSale(
                                    invoiceFor(
                                        listOf(BasketItem(product, BigDecimal("0.375"), BigDecimal("10.00"), null, BigDecimal.ZERO, false)),
                                        cmu
                                    )
                                ).getOrThrow()
                                assertEquals("CONFIRMED", jodOnline1.outboxStatus)
                                assertEquals("CONFIRMED", jodOnline2.outboxStatus)
                                assertEquals("CONFIRMED", jodOnline3.outboxStatus)
                                assertOnlineWireTotals(requireNotNull(jodOnline1.clientEventId), "13.750000")
                                assertOnlineWireTotals(requireNotNull(jodOnline2.clientEventId), "13.050000")
                                assertOnlineWireTotals(requireNotNull(jodOnline3.clientEventId), "3.750000")

                                // Offline JOD inclusive + fractional quantities (multiple + repo recreation + reconnect)
                                // Online sales mutated inventory_balances and advanced CatalogSnapshot; refresh catalog before lease request.
                                repo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                                val lease = repo.acquireOfflineSaleLease().getOrThrow()
                                assertEquals(3, lease.currencyMinorUnits)
                                assertEquals(inclTax.id, lease.taxRateId)
                                assertEquals("inclusive", lease.taxCalculation)

                                repo.isNetworkOffline = true
                                val jodOff1 = repo.recordSale(
                                    invoiceFor(
                                        listOf(BasketItem(product, BigDecimal("1.375"), BigDecimal("10.00"), inclTax.id.value, inclTax.rate.value, true)),
                                        cmu
                                    )
                                ).getOrThrow()
                                val jodOff2 = repo.recordSale(
                                    invoiceFor(
                                        listOf(BasketItem(product, BigDecimal("2.125"), BigDecimal("10.00"), inclTax.id.value, inclTax.rate.value, true)),
                                        cmu
                                    )
                                ).getOrThrow()
                                assertEquals("pending", jodOff1.outboxStatus)
                                assertEquals("pending", jodOff2.outboxStatus)
                                assertEquals(2, repo.getPendingOfflineSalesCount())

                                repo.close(); db.close()
                                db = open(); repo = buildRepository()
                                assertEquals(2, repo.getPendingOfflineSalesCount())
                                repo.isNetworkOffline = false
                                assertEquals(2, repo.syncOfflineSales().getOrThrow().confirmedCount)
                                assertEquals(0, repo.getPendingOfflineSalesCount())
                                assertOfflineWireTotal(requireNotNull(jodOff1.clientEventId), "13.750000")
                                assertOfflineWireTotal(requireNotNull(jodOff2.clientEventId), "21.250000")
                            }

                            "ils_notax" -> {
                                assertEquals("notax", taxMode)
                                val lease = repo.acquireOfflineSaleLease().getOrThrow()
                                assertNull(lease.taxRateId)

                                repo.isNetworkOffline = true
                                val noTaxIds = ArrayList<String>(2)
                                repeat(2) { idx ->
                                    val qty = if (idx == 0) BigDecimal("1.5") else BigDecimal("2.5")
                                    val local = repo.recordSale(
                                        invoiceFor(
                                            listOf(BasketItem(product, qty, BigDecimal("10.00"), null, BigDecimal.ZERO, false)),
                                            cmu
                                        )
                                    ).getOrThrow()
                                    assertEquals("pending", local.outboxStatus)
                                    assertNull(local.serverInvoiceUlid)
                                    assertNotNull(local.localReceiptNumber)
                                    noTaxIds.add(requireNotNull(local.clientEventId))
                                }
                                assertEquals(2, repo.getPendingOfflineSalesCount())
                                repo.close(); db.close()
                                db = open(); repo = buildRepository()
                                assertEquals(2, repo.getPendingOfflineSalesCount())
                                repo.isNetworkOffline = false
                                assertEquals(2, repo.syncOfflineSales().getOrThrow().confirmedCount)
                                assertEquals(0, repo.getPendingOfflineSalesCount())
                                assertOfflineWireTotal(noTaxIds[0], "15.000000")
                                assertOfflineWireTotal(noTaxIds[1], "25.000000")

                                val customer = fixture.require("registered_customer").asString()
                                assertNotEquals(bootstrap.walkInCustomerId.value, customer)
                                val sale = invoiceFor(
                                    listOf(BasketItem(product, BigDecimal("1.25"), BigDecimal("10.00"), null, BigDecimal.ZERO, false)),
                                    cmu, cashReceivedExact = BigDecimal("4.37")
                                ).copy(customerId = customer, isPaidInFull = false, remainingDebitExact = BigDecimal("8.13"))
                                dropOnlineCommitReply = true
                                qualifyPartialCash(repo, sale, company, bootstrap.approvedCashAccount.id,
                                    allExchanges, upstream, { requireNotNull(retainedOnlineCommit) }) {
                                    repo.close(); db.close()
                                    db = open(); repo = buildRepository()
                                    repo
                                }
                                assertFalse(dropOnlineCommitReply)
                            }

                            else -> error("Unexpected fixture key: $key")
                        }
                    } finally {
                        repo.close()
                        db.close()
                        context.deleteDatabase(file.absolutePath)
                    }
                }
            }
            runFixtureScenarios()

            suspend fun runAuthorityBoundaryScenarios() {
                // -----------------------------------------------------------------
                // Cross-company, Cross-actor, Cross-device, Token/Device Revocation
                // -----------------------------------------------------------------
                val targetCompany = requireNotNull(ilsCompany)
                val targetOnlineEvent = requireNotNull(ilsOnlineEventId)
                val targetRejectedEvent = requireNotNull(ilsOnlineRejectedEventId)
                val targetRejectProductId = requireNotNull(ilsOnlineRejectProductId)
                val targetLeaseId = requireNotNull(ilsLeaseId)
                val targetProductId = requireNotNull(ilsProductId)
                val targetProductUnitId = requireNotNull(ilsProductUnitId)
                val targetWarehouseId = requireNotNull(ilsWarehouseId)
                val targetCashAccountId = requireNotNull(ilsCashAccountId)
                val targetCustomerId = requireNotNull(ilsWalkInCustomerId)
                val targetCatalogVersion = requireNotNull(ilsCatalogVersion)
                val targetTaxId = requireNotNull(ilsExclusiveTaxId)

                // A. Cross-company denial against FOREIGN company (zero membership)
                assertTrue(client.getBootstrap(primaryToken, foreignCompany) is ReadClientResult.Forbidden403)
                val foreignOnlineResp = upstream.execute(
                    TransportRequest(
                        method = HttpMethod.POST,
                        path = "/api/mobile/v2/companies/${foreignCompany.value}/sales/online-cash",
                        baseOrigin = origin,
                        headers = mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json; charset=utf-8",
                            "Authorization" to "Bearer $primaryToken"
                        ),
                        body = OnlineSaleIntentProfile(
                            actorId = primaryLogin.actor.id,
                            clientEventId = ClientUuid.random(),
                            companyId = foreignCompany,
                            currency = "ILS",
                            currencyMinorUnits = ilsMinorUnits,
                            customerId = targetCustomerId,
                            deviceId = device,
                            lines = listOf(
                                OnlineSaleIntentLine(
                                    productId = targetProductId,
                                    productUnitId = targetProductUnitId,
                                    conversionToBase = PositiveDecimalQuantity("1.000000"),
                                    quantity = PositiveDecimalQuantity("1.000000"),
                                    unitPrice = MoneyAmount("10.000000"),
                                    taxRateId = null,
                                    taxRate = TaxPercentage("0.000000"),
                                    taxInclusive = false
                                )
                            ),
                            payment = OnlineSaleIntentPayment("full", "cash", targetCashAccountId, MoneyAmount("10.000000")),
                            warehouseId = targetWarehouseId
                        ).toWireRequestJson()
                    )
                )
                assertEquals(403, foreignOnlineResp.statusCode)
                val foreignLeaseResp = upstream.execute(
                    TransportRequest(
                        method = HttpMethod.POST,
                        path = "/api/mobile/v2/companies/${foreignCompany.value}/offline-sale-lease",
                        baseOrigin = origin,
                        headers = mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json; charset=utf-8",
                            "Authorization" to "Bearer $primaryToken"
                        ),
                        body = """{"catalog_snapshot_version":"$targetCatalogVersion"}"""
                    )
                )
                assertEquals(403, foreignLeaseResp.statusCode)
                val foreignStatusResp = upstream.execute(
                    TransportRequest(
                        method = HttpMethod.GET,
                        path = "/api/mobile/v2/companies/${foreignCompany.value}/offline-events/${targetOnlineEvent.value}/status",
                        baseOrigin = origin,
                        headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer $primaryToken")
                    )
                )
                assertEquals(403, foreignStatusResp.statusCode)
                val foreignGatewayOutcome = HttpSaleSyncGateway(transport, origin) { primaryToken }.checkStatus(
                    companyId = foreignCompany,
                    actorId = primaryLogin.actor.id,
                    deviceId = device,
                    clientEventId = targetRejectedEvent,
                    payloadDigest = PayloadDigest.fromBytes(byteArrayOf(0)),
                    expectedIntent = null
                )
                assertTrue(foreignGatewayOutcome is SyncStatusOutcome.MembershipDenied && foreignGatewayOutcome.membershipRevoked)

                // Helper to build a signed OfflineSaleEventV2 wire intake body for cross-actor / cross-device probes
                fun offlineIntakeWire(actor: ServerUlid, dev: ClientUuid, leaseId: ClientUuid): String {
                    val evId = ClientUuid.random()
                    val calc = SalesLineCalculator.calculate(
                        PositiveDecimalQuantity("1.000000"),
                        MoneyAmount("10.000000"),
                        TaxPercentage("16.000000"),
                        taxInclusive = false,
                        minorUnits = ilsMinorUnits
                    )
                    val ev = OfflineSaleEventV2(
                        clientEventId = evId,
                        eventVersion = 2,
                        companyId = targetCompany,
                        actorId = actor,
                        deviceId = dev,
                        deviceLeaseId = leaseId,
                        capturedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                        customerId = targetCustomerId,
                        currency = "ILS",
                        warehouseId = targetWarehouseId,
                        cashAccountId = targetCashAccountId,
                        catalogSnapshotVersion = targetCatalogVersion,
                        localReceiptNumber = "LOCAL-CROSS",
                        lines = listOf(
                            OfflineSaleLineV2(
                                productId = targetProductId,
                                productUnitId = targetProductUnitId,
                                unitId = targetProductUnitId,
                                conversionToBase = PositiveDecimalQuantity("1.000000"),
                                quantity = PositiveDecimalQuantity("1.000000"),
                                unitPrice = MoneyAmount("10.000000"),
                                taxRateId = targetTaxId,
                                taxRate = TaxPercentage("16.000000"),
                                taxInclusive = false,
                                taxAmount = calc.taxAmount,
                                lineTotal = calc.lineTotal
                            )
                        ),
                        payment = OfflineSalePaymentV2(
                            mode = "full",
                            paymentMethod = "cash",
                            cashAccountId = targetCashAccountId,
                            amountTendered = calc.lineTotal,
                            amountSettled = calc.lineTotal,
                            changeReturned = MoneyAmount("0.000000")
                        )
                    )
                    return CanonicalJsonSerializer.serialize(
                        OfflineSaleIntakeRequestV2(
                            clientEventId = evId,
                            deviceId = dev,
                            capturedAt = ev.capturedAt,
                            payloadDigest = ev.computePayloadDigest(),
                            event = ev
                        )
                    )
                }

                // B. Cross-actor opaque status; submission authority stays denied.
                val otherLogin = loginRealStaff(
                    client,
                    otherDevice,
                    credentials.require("other_email").asString(),
                    credentials.require("other_password").asString()
                )
                try {
                    val crossActorStatus = upstream.execute(
                        TransportRequest(
                            method = HttpMethod.GET,
                            path = "/api/mobile/v2/companies/${targetCompany.value}/offline-events/${targetOnlineEvent.value}/status",
                            baseOrigin = origin,
                            headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${otherLogin.token}")
                        )
                    )
                    assertUnavailableEventStatus(crossActorStatus, targetCompany, targetOnlineEvent)
                    val crossActorRejectedStatus = upstream.execute(
                        TransportRequest(
                            method = HttpMethod.GET,
                            path = "/api/mobile/v2/companies/${targetCompany.value}/offline-events/${targetRejectedEvent.value}/status",
                            baseOrigin = origin,
                            headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${otherLogin.token}")
                        )
                    )
                    assertUnavailableEventStatus(crossActorRejectedStatus, targetCompany, targetRejectedEvent)

                    // Foreign mismatch hold through real ProductionTraderRepository + HttpSaleSyncGateway
                    val (otherDbFile, otherDb, otherPair) = openScopedSessionRepo(
                        otherLogin,
                        otherDevice,
                        targetCompany,
                        "paired-other-hold"
                    )
                    val (otherOutbox, otherRepo) = otherPair
                    try {
                        otherRepo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                        val otherProd = otherRepo.getProducts().single { it.id == targetProductId.value }
                        val foreignHold = otherRepo.recordSale(
                            invoiceFor(
                                listOf(BasketItem(otherProd, BigDecimal("1.0"), BigDecimal("10.00"), targetTaxId.value, BigDecimal("16.00"), false)),
                                ilsMinorUnits
                            ).copy(id = targetRejectedEvent.value, clientEventId = targetRejectedEvent.value)
                        ).getOrThrow()
                        assertEquals("conflict", foreignHold.outboxStatus)
                        assertNull(foreignHold.serverInvoiceUlid)
                        assertNotNull(otherRepo.restoreHeldSale().getOrThrow())
                        val beforeStatus = otherOutbox.getRecord(targetCompany, otherLogin.actor.id, otherDevice, targetRejectedEvent)!!
                        val retainedBytes = beforeStatus.payloadBytes.copyOf()
                        val postsBeforeStatus = observedExchanges.count { it.method == HttpMethod.POST }
                        assertEquals("conflict", otherRepo.checkHeldSaleStatus(targetRejectedEvent.value).getOrThrow().outboxStatus)
                        assertEquals(postsBeforeStatus, observedExchanges.count { it.method == HttpMethod.POST })
                        val afterStatus = otherOutbox.getRecord(targetCompany, otherLogin.actor.id, otherDevice, targetRejectedEvent)!!
                        assertArrayEquals(retainedBytes, afterStatus.payloadBytes)
                        assertEquals(beforeStatus.payloadDigest, afterStatus.payloadDigest)
                        assertNotNull(otherRepo.restoreHeldSale().getOrThrow())
                        assertTrue(otherRepo.acknowledgeRejectedSale(targetRejectedEvent.value).isFailure)
                        assertEquals(OutboxStatus.CONFLICT, otherOutbox.getRecord(targetCompany, otherLogin.actor.id, otherDevice, targetRejectedEvent)!!.status)
                    } finally {
                        otherRepo.close()
                        otherDb.close()
                        context.deleteDatabase(otherDbFile.absolutePath)
                    }

                    val crossActorOnlineRetry = upstream.execute(
                        TransportRequest(
                            method = HttpMethod.POST,
                            path = "/api/mobile/v2/companies/${targetCompany.value}/sales/online-cash",
                            baseOrigin = origin,
                            headers = mapOf(
                                "Accept" to "application/json",
                                "Content-Type" to "application/json; charset=utf-8",
                                "Authorization" to "Bearer ${otherLogin.token}"
                            ),
                            body = OnlineSaleIntentProfile(
                                actorId = otherLogin.actor.id,
                                clientEventId = targetOnlineEvent,
                                companyId = targetCompany,
                                currency = "ILS",
                                currencyMinorUnits = ilsMinorUnits,
                                customerId = targetCustomerId,
                                deviceId = otherDevice,
                                lines = listOf(
                                    OnlineSaleIntentLine(
                                        productId = targetProductId,
                                        productUnitId = targetProductUnitId,
                                        conversionToBase = PositiveDecimalQuantity("1.000000"),
                                        quantity = PositiveDecimalQuantity("1.000000"),
                                        unitPrice = MoneyAmount("10.000000"),
                                        taxRateId = null,
                                        taxRate = TaxPercentage("0.000000"),
                                        taxInclusive = false
                                    )
                                ),
                                payment = OnlineSaleIntentPayment("full", "cash", targetCashAccountId, MoneyAmount("10.000000")),
                                warehouseId = targetWarehouseId
                            ).toWireRequestJson()
                        )
                    )
                    assertEquals(403, crossActorOnlineRetry.statusCode)

                    val crossActorOffline = executeRawRecorded(
                        TransportRequest(
                            method = HttpMethod.POST,
                            path = "/api/mobile/v2/companies/${targetCompany.value}/offline-events",
                            baseOrigin = origin,
                            headers = mapOf(
                                "Accept" to "application/json",
                                "Content-Type" to "application/json; charset=utf-8",
                                "Authorization" to "Bearer ${otherLogin.token}"
                            ),
                            body = offlineIntakeWire(otherLogin.actor.id, otherDevice, targetLeaseId)
                        )
                    )
                    assertTrue("Expected 403/409 for cross-actor lease, got ${crossActorOffline.statusCode}",
                        crossActorOffline.statusCode in setOf(403, 409))
                } finally {
                    requireSuccess(client.authLogout(otherLogin.token, AuthLogoutRequest(otherDevice)))
                }

                // C. Cross-device opaque status + Token Revocation with local cash retained
                val secondLogin = loginRealStaff(
                    client,
                    secondDevice,
                    credentials.require("email").asString(),
                    credentials.require("password").asString()
                )
                val crossDeviceStatus = executeRawRecorded(
                    TransportRequest(
                        method = HttpMethod.GET,
                        path = "/api/mobile/v2/companies/${targetCompany.value}/offline-events/${targetOnlineEvent.value}/status",
                        baseOrigin = origin,
                        headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${secondLogin.token}")
                    )
                )
                assertUnavailableEventStatus(crossDeviceStatus, targetCompany, targetOnlineEvent)
                val crossDeviceRejectedStatus = executeRawRecorded(
                    TransportRequest(
                        method = HttpMethod.GET,
                        path = "/api/mobile/v2/companies/${targetCompany.value}/offline-events/${targetRejectedEvent.value}/status",
                        baseOrigin = origin,
                        headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${secondLogin.token}")
                    )
                )
                assertUnavailableEventStatus(crossDeviceRejectedStatus, targetCompany, targetRejectedEvent)

                val crossDeviceOffline = executeRawRecorded(
                    TransportRequest(
                        method = HttpMethod.POST,
                        path = "/api/mobile/v2/companies/${targetCompany.value}/offline-events",
                        baseOrigin = origin,
                        headers = mapOf(
                            "Accept" to "application/json",
                            "Content-Type" to "application/json; charset=utf-8",
                            "Authorization" to "Bearer ${secondLogin.token}"
                        ),
                        body = offlineIntakeWire(secondLogin.actor.id, secondDevice, targetLeaseId)
                    )
                )
                assertTrue("Expected 403/409 for cross-device lease, got ${crossDeviceOffline.statusCode}",
                    crossDeviceOffline.statusCode in setOf(403, 409))

                // Token revoke: capture offline cash on secondDevice, revoke bearer via authLogout, sync fails with authBlocked & retains local cash
                val secondBootstrap = requireSuccess(client.getBootstrap(secondLogin.token, targetCompany))
                val secondDbFile = File(context.filesDir, "paired-tok-revoke-${ClientUuid.random().value}.db")
                val secondDb = OutboxDatabase.buildDatabase(context, secondDbFile.absolutePath, allowMainThreadQueries = true)
                val secondAuth = CurrentAuthScope(targetCompany, secondLogin.actor.id, secondDevice, secondLogin.token, 1L)
                val secondLeaseStore = SqliteOfflineLeaseStore(crypto, bootIdentity = { "paired-jvm-boot" }) {
                    secondDb.openHelper.writableDatabase
                }
                val secondOutbox = OutboxRepositoryImpl(
                    database = secondDb,
                    payloadCipher = OutboxPayloadCipher(crypto),
                    requireLeaseAuthorization = true,
                    leaseAuthority = { l, e -> secondLeaseStore.authorizesCapture(l, e) }
                )
                val secondRepo = ProductionTraderRepository.fromReadReady(
                    readReady = StaffAuthState.ReadReady(
                        session = StaffSessionRecord(
                            token = secondLogin.token,
                            actorUlid = secondLogin.actor.id,
                            deviceUuid = secondDevice,
                            passwordEpoch = secondLogin.actor.passwordEpoch,
                            expiresAt = secondLogin.expiresAt,
                            selectedCompanyId = targetCompany,
                            roleLabel = secondBootstrap.staff.role,
                            actorName = secondBootstrap.staff.name,
                            actorEmail = secondLogin.actor.email,
                            createdAt = Instant.now().toString()
                        ),
                        bootstrap = secondBootstrap
                    ),
                    outboxRepository = secondOutbox,
                    transport = transport,
                    baseOrigin = origin,
                    commandStore = InMemoryMerchantCommandStore(),
                    authScopeProvider = { secondAuth },
                    merchantReadClient = MerchantReadClient(
                        transport = transport,
                        baseOrigin = origin,
                        allowHttpLoopback = true,
                        tokenProvider = MerchantReadTokenProvider { reqCompany, _ ->
                            if (reqCompany == targetCompany) secondLogin.token else null
                        }
                    ),
                    offlineLeaseStore = secondLeaseStore
                ).also { it.isOfflineSalesCapabilityEnabled = true }
                try {
                    secondRepo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                    val secondLease = secondRepo.acquireOfflineSaleLease().getOrThrow()
                    val exclTax = secondBootstrap.taxes.single { it.id == requireNotNull(secondLease.taxRateId) }
                    val prod = secondRepo.getProducts().single { it.id == targetProductId.value }
                    val secRejectProd = secondRepo.getProducts().single { it.id == targetRejectProductId.value }

                    // Capture before the online hold. Revocation must preserve this earlier delivery.
                    secondRepo.isNetworkOffline = true
                    val retainedLocal = secondRepo.recordSale(
                        invoiceFor(
                            listOf(BasketItem(prod, BigDecimal("1.5"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                            secondRepo.currencyMinorUnits
                        )
                    ).getOrThrow()
                    val evId = ClientUuid.parse(requireNotNull(retainedLocal.clientEventId))
                    val beforeRevoke = requireNotNull(secondOutbox.getRecord(targetCompany, secondLogin.actor.id, secondDevice, evId))
                    assertEquals("pending", retainedLocal.outboxStatus)
                    secondRepo.isNetworkOffline = false

                    // Unknown online status hold via pre-delivery timeout + GET /status returning unknown (zero auto-POST)
                    dropOnlineRequestBeforeServer = true
                    val secUnknown = secondRepo.recordSale(
                        invoiceFor(
                            listOf(BasketItem(secRejectProd, BigDecimal("2.0"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                            secondRepo.currencyMinorUnits
                        )
                    ).getOrThrow()
                    val secUnknownId = ClientUuid.parse(requireNotNull(secUnknown.clientEventId))
                    assertEquals("unknown_ack", secUnknown.outboxStatus)
                    assertNull(secUnknown.serverInvoiceUlid)
                    observedExchanges.clear()
                    val secUnknownCheck = secondRepo.checkHeldSaleStatus(secUnknownId.value).getOrThrow()
                    assertEquals(1, observedExchanges.count { it.method == HttpMethod.GET && it.path.endsWith("/offline-events/${secUnknownId.value}/status") && it.statusCode == 200 })
                    assertTrue(observedExchanges.none { it.method == HttpMethod.POST })
                    assertEquals("unknown_ack", secUnknownCheck.outboxStatus)
                    assertEquals(secUnknownId.value, secondRepo.restoreHeldSale().getOrThrow()?.clientEventId)
                    assertTrue(
                        secondRepo.recordSale(
                            invoiceFor(
                                listOf(BasketItem(prod, BigDecimal("1.0"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                                secondRepo.currencyMinorUnits
                            )
                        ).isFailure
                    )

                    secondRepo.isNetworkOffline = true
                    val secondBudget = secondOutbox.getPendingOfflineSalesBudget(targetCompany, secondLogin.actor.id, secondDevice, secondLease.leaseId)
                    val secondRequests = allExchanges.size
                    val secondAttempt = invoiceFor(
                        listOf(BasketItem(prod, BigDecimal("1.5"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                        secondRepo.currencyMinorUnits
                    )
                    val secondBlocked = secondRepo.recordSale(secondAttempt)
                    assertEquals("Check the previous online payment before starting a new sale", secondBlocked.exceptionOrNull()?.message)
                    assertEquals(secondRequests, allExchanges.size)
                    assertEquals(secondBudget, secondOutbox.getPendingOfflineSalesBudget(targetCompany, secondLogin.actor.id, secondDevice, secondLease.leaseId))
                    assertNull(secondOutbox.getRecord(targetCompany, secondLogin.actor.id, secondDevice, ClientUuid.parse(requireNotNull(secondAttempt.clientEventId))))
                    assertEquals(secUnknownId.value, secondRepo.restoreHeldSale().getOrThrow()?.clientEventId)
                    assertArrayEquals(beforeRevoke.payloadBytes, requireNotNull(secondOutbox.getRecord(targetCompany, secondLogin.actor.id, secondDevice, evId)).payloadBytes)

                    requireSuccess(client.authLogout(secondLogin.token, AuthLogoutRequest(secondDevice)))
                    secondRepo.isNetworkOffline = false
                    val authDeniedOnline = secondRepo.checkHeldSaleStatus(secUnknownId.value).getOrThrow()
                    assertEquals("auth_blocked", authDeniedOnline.outboxStatus)
                    assertTrue(secondOutbox.isQueueLocked(targetCompany, secondLogin.actor.id, secondDevice))
                    assertEquals("auth_blocked", secondRepo.restoreHeldSale().getOrThrow()?.outboxStatus)
                    assertTrue(secondRepo.acknowledgeRejectedSale(secUnknownId.value).isFailure)

                    val revokedSync = secondRepo.syncOfflineSales().getOrThrow()
                    assertTrue(revokedSync.authBlocked)
                    assertEquals(0, revokedSync.confirmedCount)
                    assertTrue(secondOutbox.isQueueLocked(targetCompany, secondLogin.actor.id, secondDevice))
                    val afterRevoke = requireNotNull(secondOutbox.getRecord(targetCompany, secondLogin.actor.id, secondDevice, evId))
                    assertEquals(OutboxStatus.AUTH_BLOCKED, afterRevoke.status)
                    assertEquals(beforeRevoke.payloadDigest, afterRevoke.payloadDigest)
                    assertArrayEquals(beforeRevoke.payloadBytes, afterRevoke.payloadBytes)
                } finally {
                    secondRepo.close()
                    secondDb.close()
                    context.deleteDatabase(secondDbFile.absolutePath)
                }

                // D. Device Revocation (DELETE /api/mobile/v1/sessions/{deviceId}) zero effects + local cash retained + re-login denied
                val devLogin = loginRealStaff(
                    client,
                    revokedDevice,
                    credentials.require("device_email").asString(),
                    credentials.require("device_password").asString()
                )
                val devBootstrap = requireSuccess(client.getBootstrap(devLogin.token, targetCompany))
                val devDbFile = File(context.filesDir, "paired-dev-revoke-${ClientUuid.random().value}.db")
                val devDb = OutboxDatabase.buildDatabase(context, devDbFile.absolutePath, allowMainThreadQueries = true)
                val devAuth = CurrentAuthScope(targetCompany, devLogin.actor.id, revokedDevice, devLogin.token, 1L)
                val devLeaseStore = SqliteOfflineLeaseStore(crypto, bootIdentity = { "paired-jvm-boot" }) {
                    devDb.openHelper.writableDatabase
                }
                val devOutbox = OutboxRepositoryImpl(
                    database = devDb,
                    payloadCipher = OutboxPayloadCipher(crypto),
                    requireLeaseAuthorization = true,
                    leaseAuthority = { l, e -> devLeaseStore.authorizesCapture(l, e) }
                )
                val devRepo = ProductionTraderRepository.fromReadReady(
                    readReady = StaffAuthState.ReadReady(
                        session = StaffSessionRecord(
                            token = devLogin.token,
                            actorUlid = devLogin.actor.id,
                            deviceUuid = revokedDevice,
                            passwordEpoch = devLogin.actor.passwordEpoch,
                            expiresAt = devLogin.expiresAt,
                            selectedCompanyId = targetCompany,
                            roleLabel = devBootstrap.staff.role,
                            actorName = devBootstrap.staff.name,
                            actorEmail = devLogin.actor.email,
                            createdAt = Instant.now().toString()
                        ),
                        bootstrap = devBootstrap
                    ),
                    outboxRepository = devOutbox,
                    transport = transport,
                    baseOrigin = origin,
                    commandStore = InMemoryMerchantCommandStore(),
                    authScopeProvider = { devAuth },
                    merchantReadClient = MerchantReadClient(
                        transport = transport,
                        baseOrigin = origin,
                        allowHttpLoopback = true,
                        tokenProvider = MerchantReadTokenProvider { reqCompany, _ ->
                            if (reqCompany == targetCompany) devLogin.token else null
                        }
                    ),
                    offlineLeaseStore = devLeaseStore
                ).also { it.isOfflineSalesCapabilityEnabled = true }
                try {
                    devRepo.prepareOfflineCatalog(2, 30) {}.getOrThrow()
                    val devLease = devRepo.acquireOfflineSaleLease().getOrThrow()
                    val exclTax = devBootstrap.taxes.single { it.id == requireNotNull(devLease.taxRateId) }
                    val prod = devRepo.getProducts().single { it.id == targetProductId.value }
                    val devRejectProd = devRepo.getProducts().single { it.id == targetRejectProductId.value }

                    // Capture before the online hold. Revocation must preserve this earlier delivery.
                    devRepo.isNetworkOffline = true
                    val devCaptured = devRepo.recordSale(
                        invoiceFor(
                            listOf(BasketItem(prod, BigDecimal("1.5"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                            devRepo.currencyMinorUnits
                        )
                    ).getOrThrow()
                    val devEvId = ClientUuid.parse(requireNotNull(devCaptured.clientEventId))
                    val beforeDevRevoke = requireNotNull(devOutbox.getRecord(targetCompany, devLogin.actor.id, revokedDevice, devEvId))
                    assertEquals("pending", devCaptured.outboxStatus)
                    devRepo.isNetworkOffline = false

                    // Record an online terminal rejection BEFORE device revocation, then verify auth-lock blocks local acknowledgement
                    val devRejSale = devRepo.recordSale(
                        invoiceFor(
                            listOf(BasketItem(devRejectProd, BigDecimal("8.0"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                            devRepo.currencyMinorUnits
                        )
                    ).getOrThrow()
                    val devRejId = ClientUuid.parse(requireNotNull(devRejSale.clientEventId))
                    assertEquals("rejected", devRejSale.outboxStatus)
                    assertNull(devRejSale.serverInvoiceUlid)
                    assertNull(devRejSale.serverPaymentUlid)

                    devRepo.isNetworkOffline = true
                    val devBudget = devOutbox.getPendingOfflineSalesBudget(targetCompany, devLogin.actor.id, revokedDevice, devLease.leaseId)
                    val devRequests = allExchanges.size
                    val devAttempt = invoiceFor(
                        listOf(BasketItem(prod, BigDecimal("1.5"), BigDecimal("10.00"), exclTax.id.value, exclTax.rate.value, false)),
                        devRepo.currencyMinorUnits
                    )
                    val devBlocked = devRepo.recordSale(devAttempt)
                    assertEquals("Check the previous online payment before starting a new sale", devBlocked.exceptionOrNull()?.message)
                    assertEquals(devRequests, allExchanges.size)
                    assertEquals(devBudget, devOutbox.getPendingOfflineSalesBudget(targetCompany, devLogin.actor.id, revokedDevice, devLease.leaseId))
                    assertNull(devOutbox.getRecord(targetCompany, devLogin.actor.id, revokedDevice, ClientUuid.parse(requireNotNull(devAttempt.clientEventId))))
                    assertEquals(devRejId.value, devRepo.restoreHeldSale().getOrThrow()?.clientEventId)
                    assertArrayEquals(beforeDevRevoke.payloadBytes, requireNotNull(devOutbox.getRecord(targetCompany, devLogin.actor.id, revokedDevice, devEvId)).payloadBytes)

                    val revokeDeviceResp = executeRawRecorded(
                        TransportRequest(
                            method = HttpMethod.DELETE,
                            path = "/api/mobile/v1/sessions/${revokedDevice.value}",
                            baseOrigin = origin,
                            headers = mapOf("Accept" to "application/json", "Authorization" to "Bearer ${devLogin.token}")
                        )
                    )
                    assertEquals(200, revokeDeviceResp.statusCode)

                    devRepo.isNetworkOffline = false
                    val devSync = devRepo.syncOfflineSales().getOrThrow()
                    assertTrue(devSync.authBlocked)
                    assertEquals(0, devSync.confirmedCount)
                    assertTrue(devOutbox.isQueueLocked(targetCompany, devLogin.actor.id, revokedDevice))
                    val afterDevRevoke = requireNotNull(devOutbox.getRecord(targetCompany, devLogin.actor.id, revokedDevice, devEvId))
                    assertEquals(OutboxStatus.AUTH_BLOCKED, afterDevRevoke.status)
                    assertEquals(beforeDevRevoke.payloadDigest, afterDevRevoke.payloadDigest)
                    assertArrayEquals(beforeDevRevoke.payloadBytes, afterDevRevoke.payloadBytes)
                    observedExchanges.clear()
                    assertEquals("rejected", devRepo.restoreHeldSale().getOrThrow()?.outboxStatus)
                    assertEquals("rejected", devRepo.checkHeldSaleStatus(devRejId.value).getOrThrow().outboxStatus)
                    assertTrue(observedExchanges.isEmpty())
                    assertTrue(devRepo.acknowledgeRejectedSale(devRejId.value).isFailure)

                    // Revoked device login is rejected with 401
                    val revChal = requireSuccess(client.authChallenge(AuthChallengeRequest(revokedDevice, "paired-test", "android")))
                    val revReLogin = client.authLogin(
                        AuthLoginRequest(
                            challengeId = revChal.challengeId,
                            nonce = revChal.nonce,
                            deviceId = revokedDevice,
                            deviceName = "Synthetic paired client",
                            email = credentials.require("device_email").asString(),
                            password = credentials.require("device_password").asString()
                        )
                    )
                    assertTrue("Expected Auth401 for revoked device login, got $revReLogin", revReLogin is ReadClientResult.Auth401)
                } finally {
                    devRepo.close()
                    devDb.close()
                    context.deleteDatabase(devDbFile.absolutePath)
                }
            }
            runAuthorityBoundaryScenarios()
            bodyCompleted = true
        } finally {
            runCatching {
                val diagFile = File(requireNotNull(File(requireNotNull(path)).parentFile), "http-exchanges-redacted.log")
                diagFile.writeText(
                    allExchanges.joinToString("\n") { ex ->
                        "${ex.method} ${ex.path} -> ${ex.statusCode} ${redactExchangeBody(ex.body)}"
                    } + "\n",
                    StandardCharsets.UTF_8
                )
                Files.setPosixFilePermissions(
                    diagFile.toPath(),
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
                )
            }
            val logoutResult = runCatching {
                requireSuccess(client.authLogout(primaryToken, AuthLogoutRequest(device)))
            }
            if (bodyCompleted) {
                logoutResult.getOrThrow()
            }
        }
    }
}

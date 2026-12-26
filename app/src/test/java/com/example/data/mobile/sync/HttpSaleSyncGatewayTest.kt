package com.example.data.mobile.sync

import com.example.data.mobile.contract.*
import com.example.data.mobile.contract.v2.OnlineSaleIntentLine
import com.example.data.mobile.contract.v2.OnlineSaleIntentPayment
import com.example.data.mobile.contract.v2.OnlineSaleIntentProfile
import com.example.data.mobile.readclient.*
import com.example.data.mobile.readclient.http.HttpTransportException
import org.junit.Assert.*
import org.junit.Test

class HttpSaleSyncGatewayTest {
    private val company = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJ9")
    private val actor = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJA")
    private val event = ClientUuid.parse("00000000-0000-4000-8000-000000000001")
    private val device = ClientUuid.parse("00000000-0000-4000-8000-000000000002")
    private val bytes = "{}".toByteArray()
    private val digest = PayloadDigest.fromBytes(bytes)

    private fun body(
        payment: String = "\"01M3WMTQQZE7P30Z3KC93N7YJB\"",
        hash: String = digest.value,
        invoiceId: String = "01M3WMTQQZE7P30Z3KC93N7YJC",
        invoiceNumber: String? = "\"INV-2026-001\"",
        paymentReceiptNumber: String? = if (payment == "null") "null" else "\"RCT-2026-001\"",
        grandTotal: String? = "\"58.000000\""
    ): String {
        val invNumPart = if (invoiceNumber == null) "" else ""","invoice_number":$invoiceNumber"""
        val rctNumPart = if (paymentReceiptNumber == null) "" else ""","payment_receipt_number":$paymentReceiptNumber"""
        val totalPart = if (grandTotal == null) "" else ""","grand_total":$grandTotal"""
        return """{"company_id":"${company.value}","client_event_id":"${event.value}","status":"posted","payload_digest":"$hash","official_invoice":{"invoice_id":"$invoiceId","payment_id":$payment$invNumPart$rctNumPart$totalPart,"posted_at":"2026-11-19T00:00:00Z"},"conflict":null,"queried_at":"2026-11-19T00:00:01Z"}"""
    }

    private fun gateway(body: String) = HttpSaleSyncGateway(object : ReadClientTransport {
        override fun execute(request: TransportRequest) = TransportResponse(200, body = body)
    }, "https://example.com") { "token" }

    private fun createProfile(
        settlementMode: String,
        amount: String
    ): OnlineSaleIntentProfile {
        val line = OnlineSaleIntentLine(
            productId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJD"),
            productUnitId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJE"),
            conversionToBase = PositiveDecimalQuantity.fromPositiveString("1.000000"),
            quantity = PositiveDecimalQuantity.fromPositiveString("2.000000"),
            unitPrice = MoneyAmount.fromNonnegativeString("25.000000"),
            taxRateId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJF"),
            taxRate = TaxPercentage.fromString("16.000000"),
            taxInclusive = false
        )
        val payment = OnlineSaleIntentPayment(
            settlementMode = settlementMode,
            paymentMethod = if (settlementMode == "unpaid") null else "cash",
            cashAccountId = if (settlementMode == "unpaid") null else ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJG"),
            amount = MoneyAmount.fromNonnegativeString(amount)
        )
        return OnlineSaleIntentProfile(
            actorId = actor,
            clientEventId = event,
            companyId = company,
            currency = "ILS",
            currencyMinorUnits = 2,
            customerId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJH"),
            deviceId = device,
            lines = listOf(line),
            payment = payment,
            warehouseId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJJ")
        )
    }

    private fun rejected(profile: OnlineSaleIntentProfile) = """{"company_id":"${company.value}","client_event_id":"${event.value}","status":"parked_conflict","payload_digest":"${profile.computePayloadDigest().value}","official_invoice":null,"conflict":{"resolution_status":"rejected","conflict_reason":"untrusted server prose","conflict_code":"REJECTED","parked_at":"2026-11-19T00:00:00Z"},"queried_at":"2026-11-19T00:00:01Z"}"""

    @Test fun rejectionRequiresExactRetainedIntentAndExplicitNullInvoice() {
        val profile = createProfile("full", "58.000000")
        val hash = profile.computePayloadDigest()
        val valid = rejected(profile)
        assertTrue(gateway(valid).checkStatus(company, actor, device, event, hash, profile) is SyncStatusOutcome.Rejected)
        assertTrue(gateway(valid).checkStatus(company, actor, device, event, hash) is SyncStatusOutcome.TransientUnknown)
        for (invalid in listOf(
            valid.replace(company.value, actor.value), valid.replace(event.value, device.value),
            valid.replace(hash.value, "sha256:" + "0".repeat(64)),
            valid.replace("\"official_invoice\":null,", ""),
            valid.replace("\"official_invoice\":null", "\"official_invoice\":{}"),
            valid.replace("\"payload_digest\":\"${hash.value}\",", ""),
            valid.replace("\"rejected\"", "\"unresolved\"")
        )) assertTrue(gateway(invalid).checkStatus(company, actor, device, event, hash, profile) is SyncStatusOutcome.TransientUnknown)
    }

    @Test fun ambiguousOrMisplaced403NeverIdentifiesAnExecutionDenial() {
        val profile = createProfile("full", "58.000000")
        val hash = profile.computePayloadDigest()
        val canonical = CanonicalJsonSerializer.serialize(profile).toByteArray()
        val denied = """{"error":{"code":"SALE_PERMISSION_DENIED","message":"Denied"}}"""
        fun forbidden(body: String, accepted: Boolean = false) = HttpSaleSyncGateway(object : ReadClientTransport {
            override fun execute(request: TransportRequest) =
                if (accepted && request.method == HttpMethod.POST) TransportResponse(201, body = "{}")
                else TransportResponse(403, body = body)
        }, "https://example.com") { "token" }

        for (invalid in listOf(
            "{}", """{"error":{"code":"SALE_PERMISSION_DENIED"}}""",
            """{"error":{"code":"FORBIDDEN","message":"SALE_PERMISSION_DENIED"}}""",
            """{"error":{"code":"UNKNOWN","message":"Denied"}}""",
            """{"error":{"code":"SALE_PERMISSION_DENIED","message":"Denied","conflict_evidence":{}}}""",
            """{"error":{"code":"SALE_PERMISSION_DENIED","message":"Denied","unexpected":true}}"""
        )) assertTrue(forbidden(invalid).submitSale(company, actor, device, event, hash, canonical) is SyncSubmitOutcome.MembershipDenied)
        val afterPost = forbidden(denied, accepted = true).submitSale(company, actor, device, event, hash, canonical)
        assertTrue(afterPost is SyncSubmitOutcome.MembershipDenied)
        val offline = com.example.data.mobile.outbox.OutboxTestFixtures.loadGoldenIntakeRequestV2().event
        assertTrue(forbidden(denied).submitSale(offline.companyId, offline.actorId, offline.deviceId, offline.clientEventId,
            offline.computePayloadDigest(), CanonicalJsonSerializer.serialize(offline).toByteArray()) is SyncSubmitOutcome.MembershipDenied)
    }

    @Test fun timeoutAfter409KeepsHoldAndOffline409DoesNotQueryStatus() {
        val p = createProfile("full", "58.000000")
        var calls = 0
        val gateway = HttpSaleSyncGateway(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                calls++
                if (calls == 1) return TransportResponse(409, body = "{}")
                throw com.example.data.mobile.readclient.http.HttpTransportException(
                    com.example.data.mobile.readclient.http.HttpTransportException.CATEGORY_TIMEOUT, "timeout")
            }
        }, "https://example.com") { "token" }
        assertTrue(gateway.submitSale(company, actor, device, event, p.computePayloadDigest(), CanonicalJsonSerializer.serialize(p).toByteArray()) is SyncSubmitOutcome.TransientUnknown)
        assertEquals(2, calls)
        calls = 0
        val offline = com.example.data.mobile.outbox.OutboxTestFixtures.loadGoldenIntakeRequestV2().event
        assertTrue(gateway.submitSale(offline.companyId, offline.actorId, offline.deviceId, offline.clientEventId,
            offline.computePayloadDigest(), CanonicalJsonSerializer.serialize(offline).toByteArray()) is SyncSubmitOutcome.BusinessConflict)
        assertEquals(1, calls)
    }

    @Test fun offlineCommitRequiresOfficialTotalEqualToRetainedSettlement() {
        val offline = com.example.data.mobile.outbox.OutboxTestFixtures.loadGoldenIntakeRequestV2().event
        val hash = offline.computePayloadDigest()
        val canonical = CanonicalJsonSerializer.serialize(offline).toByteArray()
        for (total in listOf(null, "null", "\"49.99\"", "\"50.00\"")) {
            val response = body(hash = hash.value, grandTotal = total)
                .replace(company.value, offline.companyId.value).replace(event.value, offline.clientEventId.value)
            val methods = mutableListOf<HttpMethod>()
            val gateway = HttpSaleSyncGateway(object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    methods += request.method
                    return if (request.method == HttpMethod.POST) TransportResponse(201, body = "{}")
                    else TransportResponse(200, body = response)
                }
            }, "https://example.com") { "token" }
            val result = gateway.submitSale(offline.companyId, offline.actorId, offline.deviceId,
                offline.clientEventId, hash, canonical)
            assertEquals(listOf(HttpMethod.POST, HttpMethod.GET), methods)
            if (total == "\"50.00\"") assertTrue(result is SyncSubmitOutcome.Posted)
            else assertTrue(result is SyncSubmitOutcome.TransientUnknown)
        }
    }

    @Test fun online409AlwaysLooksUpStatusAndKeepsUnverifiedOutcomesUnresolved() {
        val profile = createProfile("full", "58.000000")
        for ((code, response, expected) in listOf(
            Triple(200, rejected(profile), "rejected"),
            Triple(200, body(hash = profile.computePayloadDigest().value), "posted"),
            Triple(200, body(hash = profile.computePayloadDigest().value, grandTotal = null), "unknown"),
            Triple(200, """{"company_id":"${company.value}","client_event_id":"${event.value}","status":"unknown"}""", "unknown"),
            Triple(200, "{}", "unknown"), Triple(401, "{}", "auth"), Triple(503, "{}", "unknown")
        )) {
            val requests = mutableListOf<TransportRequest>()
            val gateway = HttpSaleSyncGateway(object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    requests += request
                    return if (requests.size == 1) TransportResponse(409, body = "{}") else TransportResponse(code, body = response)
                }
            }, "https://example.com") { "token" }
            val result = gateway.submitSale(company, actor, device, event, profile.computePayloadDigest(), CanonicalJsonSerializer.serialize(profile).toByteArray())
            assertEquals(listOf(HttpMethod.POST, HttpMethod.GET), requests.map { it.method })
            when (expected) {
                "rejected" -> assertTrue(result is SyncSubmitOutcome.Rejected)
                "posted" -> assertTrue(result is SyncSubmitOutcome.Posted)
                "auth" -> assertTrue(result is SyncSubmitOutcome.AuthDenied)
                else -> assertTrue(result is SyncSubmitOutcome.TransientUnknown)
            }
        }
    }

    @Test
    fun lostReplyRequiresExactOfficialTotalBeforeAnySettlementCanConfirm() {
        for ((mode, amount) in listOf("full" to "58.00", "partial" to "20.00", "unpaid" to "0.00")) {
            val profile = createProfile(mode, amount)
            val hash = profile.computePayloadDigest()
            val methods = mutableListOf<HttpMethod>()
            var reply = ""
            val gateway = HttpSaleSyncGateway(object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    methods += request.method
                    if (request.method == HttpMethod.POST) {
                        throw HttpTransportException(HttpTransportException.CATEGORY_TIMEOUT, "lost reply")
                    }
                    return TransportResponse(200, body = reply)
                }
            }, "https://example.com") { "token" }
            val bytes = CanonicalJsonSerializer.serialize(profile).toByteArray()
            val submitted = gateway.submitSale(company, actor, device, event, hash, bytes)
            assertTrue(submitted is SyncSubmitOutcome.TransientUnknown && submitted.isTimeout)

            fun recover(total: String?): SyncStatusOutcome {
                reply = body(
                    payment = if (mode == "unpaid") "null" else "\"01M3WMTQQZE7P30Z3KC93N7YJB\"",
                    hash = hash.value,
                    grandTotal = total
                )
                return gateway.checkStatus(company, actor, device, event, hash, profile)
            }

            val invalid = listOf(
                null, "null", "58", "\"59.00\"", "\"57.99\"", "\"58.000001\"",
                "\"5.8e1\"", "\"058.00\"", "\"58.0000000\"", "\"0\""
            )
            for (total in invalid) {
                assertTrue("$mode, grand_total=$total", recover(total) is SyncStatusOutcome.TransientUnknown)
            }
            assertTrue(mode, recover("\"58.00\"") is SyncStatusOutcome.Posted)
            assertEquals(listOf(HttpMethod.POST) + List(invalid.size + 1) { HttpMethod.GET }, methods)
        }
    }

    @Test
    fun partialStatusDistinguishesAdjacentCentsAtTheWireLimit() {
        val base = createProfile("partial", "20.00")
        val line = base.lines.single().copy(
            quantity = PositiveDecimalQuantity.fromPositiveString("1.000000"),
            unitPrice = MoneyAmount.fromPositiveString("99999999999999.99"),
            taxInclusive = true
        )
        val profile = base.copy(lines = listOf(line))
        val hash = profile.computePayloadDigest()
        fun status(total: String) = gateway(body(hash = hash.value, grandTotal = "\"$total\""))
            .checkStatus(company, actor, device, event, hash, profile)
        assertTrue(status("99999999999999.99") is SyncStatusOutcome.Posted)
        assertTrue(status("99999999999999.98") is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun fullPaymentAndOfficialTotalCannotOverrideRetainedLines() {
        val profile = createProfile("full", "59.000000")
        val hash = profile.computePayloadDigest()
        for (total in listOf("\"59.000000\"", "\"58.000000\"")) {
            val response = body(hash = hash.value, grandTotal = total)
            assertTrue(gateway(response).checkStatus(company, actor, device, event, hash, profile) is SyncStatusOutcome.TransientUnknown)
        }
    }

    @Test
    fun partialConfirmationSumsIndividuallyRoundedLinesAtRetainedPrecision() {
        val base = createProfile("partial", "20.000000")
        val exclusive = base.lines.single()
        val inclusive = exclusive.copy(
            productId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJK"),
            productUnitId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJM"),
            quantity = PositiveDecimalQuantity.fromPositiveString("0.500000"),
            unitPrice = MoneyAmount.fromPositiveString("1.235000"),
            taxRateId = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJN"),
            taxInclusive = true
        )
        // 58.000 exclusive + 0.6175 inclusive rounded HALF_UP to 0.618 at three minor units.
        val profile = base.copy(currency = "JOD", currencyMinorUnits = 3, lines = listOf(exclusive, inclusive))
        val hash = profile.computePayloadDigest()
        fun status(total: String) = gateway(body(hash = hash.value, grandTotal = "\"$total\""))
            .checkStatus(company, actor, device, event, hash, profile)
        assertTrue(status("58.618000") is SyncStatusOutcome.Posted)
        assertTrue(status("58.617500") is SyncStatusOutcome.TransientUnknown)
        assertTrue(status("58.620000") is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun acceptsOnlyMatchingPersistedReceipt() {
        assertTrue(gateway(body()).checkStatus(company, actor, device, event, digest) is SyncStatusOutcome.Posted)
    }

    @Test
    fun missingPaymentNeverBecomesInvoiceId() {
        // Without expectedIntent, explicit null payment is rejected (only admitted for unpaid profile)
        assertTrue(gateway(body(payment = "null")).checkStatus(company, actor, device, event, digest) is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun mismatchedDigestNeverConfirms() {
        assertTrue(gateway(body(hash = "sha256:" + "0".repeat(64))).checkStatus(company, actor, device, event, digest) is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun missingDigestNeverConfirms() {
        assertTrue(gateway(body().replace("\"payload_digest\":\"${digest.value}\",", "")).checkStatus(company, actor, device, event, digest) is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun unpaidAdmittedProfileAcceptsExplicitNullPayment() {
        val unpaidProfile = createProfile("unpaid", "0.000000")
        val unpaidDigest = unpaidProfile.computePayloadDigest()
        val serverBody = body(payment = "null", hash = unpaidDigest.value, paymentReceiptNumber = null)
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, unpaidDigest, expectedIntent = unpaidProfile)
        assertTrue(outcome is SyncStatusOutcome.Posted)
        val ack = (outcome as SyncStatusOutcome.Posted).ack
        assertNull(ack.paymentUlid)
        assertNull(ack.paymentReceiptNumber)
        assertEquals(ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJC"), ack.invoiceUlid)
    }

    @Test
    fun unpaidProfileRejectsNonNullPayment() {
        val unpaidProfile = createProfile("unpaid", "0.000000")
        val unpaidDigest = unpaidProfile.computePayloadDigest()
        // Server returns unexpected payment ULID for unpaid profile
        val serverBody = body(payment = "\"01M3WMTQQZE7P30Z3KC93N7YJB\"", hash = unpaidDigest.value)
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, unpaidDigest, expectedIntent = unpaidProfile)
        assertTrue(outcome is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun forgedNullPaymentRejectedForFullProfile() {
        val fullProfile = createProfile("full", "58.000000")
        val fullDigest = fullProfile.computePayloadDigest()
        // Server or forged wire returns null payment for full profile -> MUST be rejected
        val serverBody = body(payment = "null", hash = fullDigest.value)
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, fullDigest, expectedIntent = fullProfile)
        assertTrue(outcome is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun forgedNullPaymentRejectedForPartialProfile() {
        val partialProfile = createProfile("partial", "20.000000")
        val partialDigest = partialProfile.computePayloadDigest()
        // Server or forged wire returns null payment for partial profile -> MUST be rejected
        val serverBody = body(payment = "null", hash = partialDigest.value)
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, partialDigest, expectedIntent = partialProfile)
        assertTrue(outcome is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun paymentFallbackToInvoiceIdRejected() {
        val fullProfile = createProfile("full", "58.000000")
        val fullDigest = fullProfile.computePayloadDigest()
        val invoiceId = "01M3WMTQQZE7P30Z3KC93N7YJC"
        // Wire payment_id matches invoice_id -> fallback prohibited!
        val serverBody = body(payment = "\"$invoiceId\"", hash = fullDigest.value, invoiceId = invoiceId)
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, fullDigest, expectedIntent = fullProfile)
        assertTrue(outcome is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun partialProfileAcceptsDistinctPaymentAndValidatesAmount() {
        val partialProfile = createProfile("partial", "20.000000")
        val partialDigest = partialProfile.computePayloadDigest()
        val serverBody = body(
            payment = "\"01M3WMTQQZE7P30Z3KC93N7YJB\"",
            hash = partialDigest.value,
            grandTotal = "\"58.000000\""
        )
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, partialDigest, expectedIntent = partialProfile)
        assertTrue(outcome is SyncStatusOutcome.Posted)
        val ack = (outcome as SyncStatusOutcome.Posted).ack
        assertEquals(ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJB"), ack.paymentUlid)
        assertNotEquals(ack.invoiceUlid, ack.paymentUlid)
    }

    @Test
    fun partialProfileRejectsViolatedAmountSemantics() {
        val partialProfile = createProfile("partial", "58.000000") // illegal for partial (not strictly less than total)
        val partialDigest = partialProfile.computePayloadDigest()
        val serverBody = body(
            payment = "\"01M3WMTQQZE7P30Z3KC93N7YJB\"",
            hash = partialDigest.value,
            grandTotal = "\"58.000000\""
        )
        val outcome = gateway(serverBody).checkStatus(company, actor, device, event, partialDigest, expectedIntent = partialProfile)
        assertTrue(outcome is SyncStatusOutcome.TransientUnknown)
    }

    @Test
    fun commitIsConfirmedUsingScopedGet() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir")!!)) { it.parentFile }.first { java.io.File(it, "docs/integration/mobile-v1/fixtures").exists() }
        val fixture = StrictJsonParser.parseObject(java.io.File(root, "docs/integration/mobile-v1/fixtures/golden-online-sale-intent-profile.json").readText())
        val profile = com.example.data.mobile.contract.v2.OnlineSaleIntentProfile.fromContextAndRequest(com.example.data.mobile.contract.v2.OnlineSaleContext.fromStrictJson(fixture.require("context").asObject()), fixture.require("request").asObject())
        val bytes = CanonicalJsonSerializer.serialize(profile).toByteArray()
        val digest = profile.computePayloadDigest()
        val serverBody = body(hash = digest.value, grandTotal = "\"50.000000\"")
            .replace(company.value, profile.companyId.value).replace(event.value, profile.clientEventId.value)
        val calls = mutableListOf<TransportRequest>()
        val gateway = HttpSaleSyncGateway(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                calls.add(request)
                return if (request.method == HttpMethod.POST) TransportResponse(201, body = "{}") else TransportResponse(200, body = serverBody)
            }
        }, "https://example.com") { "token" }
        assertTrue(gateway.submitSale(profile.companyId, profile.actorId, profile.deviceId, profile.clientEventId, digest, bytes) is SyncSubmitOutcome.Posted)
        assertEquals(listOf(HttpMethod.POST, HttpMethod.GET), calls.map { it.method })
    }
}

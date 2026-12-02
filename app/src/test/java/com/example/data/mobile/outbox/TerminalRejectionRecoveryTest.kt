package com.example.data.mobile.outbox

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import androidx.test.core.app.ApplicationProvider
import com.example.data.mobile.contract.*
import com.example.data.mobile.contract.v2.*
import com.example.data.mobile.sync.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TerminalRejectionRecoveryTest {
    private val company = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJ9")
    private val actor = ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJA")
    private val event = ClientUuid.random()
    private val device = ClientUuid.random()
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


    private fun receipt(p: OnlineSaleIntentProfile) = ServerSaleRejection(company, p.clientEventId, p.computePayloadDigest())
    private fun capture(repo: OutboxRepository, p: OnlineSaleIntentProfile, cash: Boolean = true) =
        repo.captureOnlineSaleIntent(company, actor, device, 2, p, localTender = if (cash) "60.00" to "2.00" else null)

    @Test fun diskReopenRetainsRejectionCashAndImmutableIdentityUntilExplicitAcknowledgement() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "terminal-${ClientUuid.random().value}.db"
        val p = createProfile("full", "58.000000")
        val bytes = CanonicalJsonSerializer.serialize(p).toByteArray()
        try {
            var db = OutboxDatabase.buildDatabase(context, name, true)
            try {
                val repo = testOutboxRepository(db)
                capture(repo, p)
                assertTrue(repo.recordVerifiedRejection(company, actor, device, receipt(p)))
                assertEquals(event.value, repo.oldestHeldOnlineSale(company, actor, device)?.clientEventId)
            } finally { db.close() }
            db = OutboxDatabase.buildDatabase(context, name, true)
            try {
                val repo = testOutboxRepository(db)
                val record = repo.getRecord(company, actor, device, event)!!
                assertEquals(OutboxStatus.REJECTED, record.status)
                assertArrayEquals(bytes, record.payloadBytes)
                assertNull(record.deliveryState.invoiceUlid)
                assertNull(record.deliveryState.paymentUlid)
                assertEquals("60.00" to "2.00", repo.loadLocalTender(company, actor, device, event, record.payloadDigest))
                capture(repo, createProfile("partial", "57.000000"))
                assertEquals(OutboxStatus.REJECTED, repo.getRecord(company, actor, device, event)!!.status)
                assertTrue(repo.acknowledgeRejectedSale(company, actor, device, event))
                assertNull(repo.oldestHeldOnlineSale(company, actor, device))
                assertArrayEquals(bytes, repo.getRecord(company, actor, device, event)!!.payloadBytes)
            } finally { db.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun existingVersionThreeWithoutLocalCashTableOpensWithoutChangingHistoricalIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "terminal-v3-${ClientUuid.random().value}.db"
        val p = createProfile("full", "58.000000")
        val bytes = CanonicalJsonSerializer.serialize(p).toByteArray()
        val digest = p.computePayloadDigest().value
        try {
            val original = OutboxDatabase.buildDatabase(context, name, true)
            try {
                val repo = testOutboxRepository(original)
                capture(repo, p, cash = false)
                val claim = repo.claimNextBatch(company, actor, device, 1, 30000L)
                assertTrue(repo.markClaimConflict(company, actor, device, event, claim.claimToken, "BUSINESS_CONFLICT"))
            } finally { original.close() }
            // Simulate the existing v3 installation before this callback-owned table existed.
            val identity = SQLiteDatabase.openDatabase(context.getDatabasePath(name).absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { legacy ->
                assertEquals(3, legacy.version)
                legacy.execSQL("DROP TABLE outbox_local_cash")
                legacy.rawQuery("SELECT identity_hash FROM room_master_table WHERE id=42", null).use {
                    assertTrue(it.moveToFirst()); it.getString(0)
                }
            }
            val reopened = OutboxDatabase.buildDatabase(context, name, true)
            try {
                val repo = testOutboxRepository(reopened)
                val sql = reopened.openHelper.writableDatabase
                sql.query("PRAGMA user_version").use { assertTrue(it.moveToFirst()); assertEquals(3, it.getInt(0)) }
                sql.query("SELECT identity_hash FROM room_master_table WHERE id=42").use {
                    assertTrue(it.moveToFirst()); assertEquals(identity, it.getString(0))
                }
                sql.query("SELECT COUNT(*) FROM outbox_local_cash").use { assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0)) }
                val old = repo.getRecord(company, actor, device, event)!!
                assertEquals(OutboxStatus.CONFLICT, old.status)
                assertEquals(digest, old.payloadDigest)
                assertArrayEquals(bytes, old.payloadBytes)
                assertNull(repo.loadLocalTender(company, actor, device, event, digest))
                // An exact old-event replay must not invent historical tender after the upgrade.
                assertTrue(capture(repo, p) is CaptureResult.Duplicate)
                assertNull(repo.loadLocalTender(company, actor, device, event, digest))
                assertTrue(repo.recordVerifiedRejection(company, actor, device, receipt(p)))
                assertTrue(repo.acknowledgeRejectedSale(company, actor, device, event))
                val fresh = p.copy(clientEventId = ClientUuid.random())
                assertTrue(capture(repo, fresh) is CaptureResult.Created)
                assertEquals("60.00" to "2.00", repo.loadLocalTender(company, actor, device, fresh.clientEventId, fresh.computePayloadDigest().value))
                sql.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
            } finally { reopened.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun sameKeyClosedDatabaseSnapshotRetainsTenderAndAcknowledgedTerminalIdentity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "terminal-snapshot-${ClientUuid.random().value}.db"
        val restoredName = "terminal-restored-${ClientUuid.random().value}.db"
        val snapshot = File(context.cacheDir, "terminal-test-only-${ClientUuid.random().value}.snapshot")
        val p = createProfile("full", "58.000000")
        val bytes = CanonicalJsonSerializer.serialize(p).toByteArray()
        val digest = p.computePayloadDigest().value
        try {
            val original = OutboxDatabase.buildDatabase(context, name, true)
            val ciphertext = try {
                val repo = testOutboxRepository(original)
                capture(repo, p)
                assertTrue(repo.recordVerifiedRejection(company, actor, device, receipt(p)))
                original.openHelper.writableDatabase.query("SELECT encrypted_payload FROM outbox_local_cash").use {
                    assertTrue(it.moveToFirst()); it.getBlob(0)
                }
            } finally { original.close() }
            // Test-only closed-file snapshot with the SAME injected key, never Android/cloud backup.
            context.getDatabasePath(name).copyTo(snapshot)
            val restoredPath = context.getDatabasePath(restoredName)
            restoredPath.parentFile!!.mkdirs()
            snapshot.copyTo(restoredPath)
            var restored = OutboxDatabase.buildDatabase(context, restoredName, true)
            try {
                val repo = testOutboxRepository(restored)
                val record = repo.getRecord(company, actor, device, event)!!
                assertEquals(OutboxStatus.REJECTED, record.status)
                assertEquals(digest, record.payloadDigest)
                assertArrayEquals(bytes, record.payloadBytes)
                assertEquals("60.00" to "2.00", repo.loadLocalTender(company, actor, device, event, digest))
                restored.openHelper.writableDatabase.query("SELECT encrypted_payload FROM outbox_local_cash").use {
                    assertTrue(it.moveToFirst()); assertArrayEquals(ciphertext, it.getBlob(0))
                }
                assertTrue(repo.acknowledgeRejectedSale(company, actor, device, event))
                // Stop immediately after the durable local acknowledgement, before any UI retirement.
            } finally { restored.close() }
            restored = OutboxDatabase.buildDatabase(context, restoredName, true)
            try {
                val repo = testOutboxRepository(restored)
                val acknowledged = repo.getRecord(company, actor, device, event)!!
                assertEquals(OutboxStatus.REJECTION_ACKNOWLEDGED, acknowledged.status)
                assertEquals(digest, acknowledged.payloadDigest)
                assertArrayEquals(bytes, acknowledged.payloadBytes)
                assertNull(acknowledged.deliveryState.invoiceUlid)
                assertNull(acknowledged.deliveryState.paymentUlid)
                assertNull(repo.oldestHeldOnlineSale(company, actor, device))
                assertEquals("60.00" to "2.00", repo.loadLocalTender(company, actor, device, event, digest))
                assertTrue(capture(repo, p) is CaptureResult.Duplicate)
                assertTrue(capture(repo, createProfile("partial", "57.000000")) is CaptureResult.Conflict)
                assertThrows(InvalidAcknowledgementException::class.java) {
                    repo.confirmDelivery(company, actor, device, event, p.computePayloadDigest(),
                        ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJB"), ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJC"), "2026-12-02T10:00:00Z", "stale")
                }
                assertFalse(repo.acknowledgeRejectedSale(company, actor, device, event))
                val unchanged = repo.getRecord(company, actor, device, event)!!
                assertEquals(OutboxStatus.REJECTION_ACKNOWLEDGED, unchanged.status)
                assertEquals(digest, unchanged.payloadDigest)
                assertArrayEquals(bytes, unchanged.payloadBytes)
                assertEquals("60.00" to "2.00", repo.loadLocalTender(company, actor, device, event, digest))
                assertTrue(repo.claimNextBatch(company, actor, device, 1, 30000L).records.isEmpty())
            } finally { restored.close() }
        } finally {
            context.deleteDatabase(name)
            context.deleteDatabase(restoredName)
            snapshot.delete()
        }
    }

    @Test fun staleClaimWrongIdentityAndConfirmedMutationCannotReject() {
        val db = OutboxDatabase.buildInMemory(ApplicationProvider.getApplicationContext())
        try {
            var now = 1000L
            val repo = testOutboxRepository(db) { now }
            val p = createProfile("full", "58.000000")
            capture(repo, p, cash = false)
            assertNull(repo.loadLocalTender(company, actor, device, event, p.computePayloadDigest().value))
            assertFalse(repo.recordVerifiedRejection(company, actor, device, receipt(p).copy(payloadDigest = PayloadDigest.fromBytes(byteArrayOf(1)))))
            assertFalse(repo.recordVerifiedRejection(company, actor, device, receipt(p).copy(clientEventId = ClientUuid.random())))
            assertFalse(repo.recordVerifiedRejection(company, company, device, receipt(p)))
            val claim = repo.claimNextBatch(company, actor, device, 1, 1000L)
            assertFalse(repo.recordVerifiedRejection(company, actor, device, receipt(p), "stale"))
            assertFalse(repo.recordVerifiedRejection(company, actor, device, receipt(p)))
            now += 1001
            assertFalse(repo.recordVerifiedRejection(company, actor, device, receipt(p), claim.claimToken))
            val next = repo.claimNextBatch(company, actor, device, 1, 1000L)
            assertTrue(repo.confirmDelivery(company, actor, device, event, p.computePayloadDigest(),
                ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJB"), ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJC"), "2026-12-02T10:00:00Z", next.claimToken))
            assertFalse(repo.recordVerifiedRejection(company, actor, device, receipt(p)))
        } finally { db.close() }
    }

    @Test fun claimedSubmissionPersistsTypedRejectionAndRefusesStaleConfirmation() {
        val db = OutboxDatabase.buildInMemory(ApplicationProvider.getApplicationContext())
        try {
            val repo = testOutboxRepository(db)
            val p = createProfile("full", "58.000000")
            capture(repo, p)
            var posts = 0
            val gateway = object : SaleSyncGateway {
                override fun checkStatus(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid, clientEventId: ClientUuid, payloadDigest: PayloadDigest, expectedIntent: OnlineSaleIntentProfile?) = SyncStatusOutcome.NotFound
                override fun submitSale(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid, clientEventId: ClientUuid, payloadDigest: PayloadDigest, canonicalEventUtf8: ByteArray): SyncSubmitOutcome {
                    posts++
                    assertArrayEquals(CanonicalJsonSerializer.serialize(p).toByteArray(), canonicalEventUtf8)
                    return SyncSubmitOutcome.Rejected(receipt(p))
                }
            }
            SaleSyncCoordinatorImpl(repo, gateway).synchronizeScope(company, actor, device)
            assertEquals(1, posts)
            assertEquals(OutboxStatus.REJECTED, repo.getRecord(company, actor, device, event)!!.status)
            SaleSyncCoordinatorImpl(repo, gateway).synchronizeScope(company, actor, device)
            assertEquals(1, posts)
            assertThrows(InvalidAcknowledgementException::class.java) {
                repo.confirmDelivery(company, actor, device, event, p.computePayloadDigest(),
                    ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJB"), ServerUlid.parse("01M3WMTQQZE7P30Z3KC93N7YJC"), "2026-12-02T10:00:00Z", "stale")
            }
            assertFalse(repo.markClaimConflict(company, actor, device, event, "stale", "BUSINESS_CONFLICT"))
        } finally { db.close() }
    }

    @Test fun invalidLocalCashRollsBackCanonicalCaptureAndHistoricalUnknownStaysUnknown() {
        val db = OutboxDatabase.buildInMemory(ApplicationProvider.getApplicationContext())
        try {
            val repo = testOutboxRepository(db)
            val p = createProfile("full", "58.000000")
            assertThrows(IllegalArgumentException::class.java) {
                repo.captureOnlineSaleIntent(company, actor, device, 2, p, localTender = "59.00" to "2.00")
            }
            assertNull(repo.getRecord(company, actor, device, event))
            capture(repo, p, cash = false)
            capture(repo, p, cash = true)
            assertNull(repo.loadLocalTender(company, actor, device, event, p.computePayloadDigest().value))
            val corruptEvent = ClientUuid.random()
            val corruptProfile = createProfile("full", "58.000000").copy(clientEventId = corruptEvent)
            capture(repo, corruptProfile, cash = true)
            val corruptDigest = corruptProfile.computePayloadDigest().value
            db.openHelper.writableDatabase.execSQL(
                "UPDATE outbox_local_cash SET encrypted_payload = ? WHERE client_event_id = ?",
                arrayOf<Any>(byteArrayOf(0x01, 0x02, 0x03, 0x04), corruptEvent.value)
            )
            assertNull(repo.loadLocalTender(company, actor, device, corruptEvent, corruptDigest))
        } finally { db.close() }
    }

    @Test fun olderConflictUsesStatusOnlyAndOfflineConflictRemainsUnchanged() {
        val db = OutboxDatabase.buildInMemory(ApplicationProvider.getApplicationContext())
        try {
            val repo = testOutboxRepository(db)
            val p = createProfile("full", "58.000000")
            capture(repo, p, cash = false)
            val claim = repo.claimNextBatch(company, actor, device, 1, 30000L)
            assertTrue(repo.markClaimConflict(company, actor, device, event, claim.claimToken, "BUSINESS_CONFLICT"))
            var gets = 0
            val gateway = object : SaleSyncGateway {
                override fun checkStatus(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid, clientEventId: ClientUuid, payloadDigest: PayloadDigest, expectedIntent: OnlineSaleIntentProfile?): SyncStatusOutcome {
                    gets++
                    return SyncStatusOutcome.Rejected(receipt(p))
                }
                override fun submitSale(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid, clientEventId: ClientUuid, payloadDigest: PayloadDigest, canonicalEventUtf8: ByteArray): SyncSubmitOutcome = error("Reconciliation must never POST")
            }
            val coordinator = SaleSyncCoordinatorImpl(repo, gateway)
            assertTrue(coordinator.reconcileOnlineSaleStatus(repo.getRecord(company, actor, device, event)!!, p) {} is SyncStatusOutcome.Rejected)
            assertEquals(1, gets)
            assertEquals(OutboxStatus.REJECTED, repo.getRecord(company, actor, device, event)!!.status)
            val offline = OutboxTestFixtures.loadGoldenIntakeRequestV2().event
            repo.captureSaleV2(offline.companyId, offline.actorId, offline.deviceId, 2, offline)
            assertFalse(repo.recordVerifiedRejection(offline.companyId, offline.actorId, offline.deviceId,
                ServerSaleRejection(offline.companyId, offline.clientEventId, offline.computePayloadDigest())))
            assertEquals(OutboxStatus.PENDING, repo.getRecord(offline.companyId, offline.actorId, offline.deviceId, offline.clientEventId)!!.status)
        } finally { db.close() }
    }
}

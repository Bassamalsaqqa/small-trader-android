package com.example.data.mobile.outbox

import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.OfflineSaleEvent
import com.example.data.mobile.contract.PayloadDigest
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.v2.OfflineSaleEventV2
import com.example.data.mobile.contract.v2.OfflineSaleIntakeRequestV2
import com.example.data.mobile.contract.v2.OnlineSaleIntentProfile
import com.example.data.mobile.contract.v2.PaymentDecimalConsistency
import com.example.data.mobile.contract.ContractConstants
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.UUID

interface OutboxRepository {

    companion object {
        const val MAX_BATCH_SIZE = 100
        const val MAX_LEASE_DURATION_MILLIS = 300_000L // 5 minutes
    }

    /**
     * Atomically captures a validated offline sale event.
     *
     * Invariants:
     * - Strict UTF-8 validation with REPORT error action (rejection of malformed bytes without silent replacement).
     * - Defensive copies of byte payloads to eliminate mutable aliasing.
     * - Cross-tenant and cross-scope isolation: same event UUID across companies is strictly isolated;
     *   same company foreign actor/device collision is rejected with zero record or state leakage.
     * - Queue lock respect: captures occurring while auth is denied are stored as AUTH_BLOCKED,
     *   preserving cash and bytes while preventing worker drains.
     * - Idempotent replay: identical scope and digest returns existing record unmodified.
     * - Conflict preservation: altered payload marks CONFLICT without replacing original event bytes,
     *   and cannot demote a CONFIRMED record.
     */
    fun captureSale(
        event: OfflineSaleEvent,
        rawUtf8Json: ByteArray? = null
    ): CaptureResult

    /**
     * Atomically captures a validated Contract Revision 3 (API v2) offline sale event.
     *
     * Invariants enforced:
     * - Strict UTF-8 validation with REPORT error action (rejection of malformed bytes without silent replacement).
     * - Explicit scope parameters (companyId, actorId, deviceId) MUST match the captured event identity before
     *   any existing row is queried or disclosed.
     * - Mandatory qualified currencyMinorUnits (0..6): rejects null, negative, or > 6; no fallback to 2 or currency guessing.
     * - Money semantics validation before database write:
     *   - Payment settled must be strictly positive and conform to currencyMinorUnits scale.
     *   - Cash tender conservation: amountTendered == amountSettled + changeReturned, with tendered and change
     *     conforming to currencyMinorUnits scale.
     *   - Sum of line totals must exactly equal amountSettled.
     *   - Each lineTotal and taxAmount must conform to currencyMinorUnits scale.
     *   - Quantity, unitPrice, and taxRate preserve up to 6 decimal scale according to candidate specification without silent rounding.
     * - Defensive copies of byte payloads to eliminate mutable source aliasing (TOCTOU protection).
     * - Stored payload_bytes is the exact canonical UTF-8 JSON bytes of the bare event, with stable eventVersion = 2.
     * - rawCanonicalEventUtf8 represents CANONICAL BARE EVENT UTF-8 ONLY. Intake envelopes, fixture wrappers,
     *   arbitrary JSON roots, noncanonical whitespace/key-ordering/decimal lexemes are strictly rejected before write.
     *   Zero silent re-encoding or fallback serialization.
     * - Input bounded to 1 MiB (ContractConstants.MAX_PAYLOAD_BYTES) before decode allocation.
     * - Same company, event unique identity spans v1/v2:
     *   - Same identity + matching payload digest: idempotent duplicate replay (existing record unmodified).
     *   - Same identity + altered digest: scope-owned conflict, marking CONFLICT without replacing original event bytes.
     *   - Terminal confirmed state immutability: CONFIRMED records can never be demoted by altered captures.
     *   - Cross-scope collision (same company, foreign actor or device): generic rejection with zero existing digests or state leakage.
     *   - Top-level cross-tenant isolation: identical clientEventId under a different companyId is completely independent.
     * - Persistent auth lock respect: captures occurring while auth is denied are stored as AUTH_BLOCKED atomically,
     *   preserving cash and bytes while preventing worker drains; capture NEVER unlocks auth.
     *
     * NOTE: This storage API provides local persistence and durability invariants ONLY.
     * It does NOT authorize cash sales, does NOT enforce offline business policy, does NOT issue
     * token/lease/master authorization proofs, and does NOT claim live capture.
     */
    fun captureSaleV2(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        intakeRequest: OfflineSaleIntakeRequestV2,
        rawCanonicalEventUtf8: ByteArray? = null
    ): CaptureResult

    fun captureSaleV2(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        event: OfflineSaleEventV2,
        rawCanonicalEventUtf8: ByteArray? = null
    ): CaptureResult

    fun captureSaleV2(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        rawCanonicalEventUtf8: ByteArray
    ): CaptureResult

    /**
     * Atomically captures a validated online sale intent profile.
     * Durably persists immutable canonical profile UTF-8 bytes and digest alongside actor,
     * company, device, and currencyMinorUnits metadata WITHOUT a fabricated offline lease (deviceLeaseId = null).
     */
    fun captureOnlineSaleIntent(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        profile: OnlineSaleIntentProfile,
        rawCanonicalProfileUtf8: ByteArray? = null,
        requireNoOtherHeldSale: Boolean = false,
        localTender: Pair<String, String>? = null
    ): CaptureResult

    /**
     * Claims the next batch of eligible records using lease-bounded Compare-And-Set (CAS).
     * Guarded by transaction and persisted scope lock.
     * Prevents parallel drains across concurrent workers.
     * Recovers stale in-flight records whose leases have expired.
     */
    fun claimNextBatch(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        batchSize: Int = 10,
        leaseDurationMillis: Long = 30_000L,
        onlyEventId: ClientUuid? = null,
        offlineOnly: Boolean = false
    ): ClaimedBatch

    /**
     * Records a transmission timeout. Transitions record to 'unknown_ack'.
     * Requires status to be 'in_flight' and matching claimToken.
     * NEVER confirms on timeout and NEVER regresses a confirmed record.
     */
    fun recordTimeout(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        claimToken: String,
        errorMessage: String
    ): Boolean

    /**
     * Marks an in-flight claimed record as CONFLICT following a 409 business conflict
     * or non-submittable legacy version.
     * Requires active lease, matching claim token, and matching tenant/actor/device scope.
     * Never demotes a CONFIRMED record and never modifies an unowned or expired claim.
     */
    fun markClaimConflict(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        claimToken: String,
        reason: String
    ): Boolean

    /**
     * Marks an in-flight claimed record as CONFLICT using a raw string clientEventId.
     * Narrow, scope-guarded and claim-token-guarded park method that prevents poison pill loops
     * for malformed stored records that cannot be parsed into typed ClientUuid.
     */
    fun parkClaimConflict(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        rawClientEventId: String,
        claimToken: String,
        reason: String
    ): Boolean

    /**
     * Releases all uncompleted in-flight records claimed by [claimToken] back to pending.
     * Narrow CAS scope + claim token check ensures no confirmed, conflict, auth_blocked,
     * or reclaimed records are touched.
     */
    fun releaseClaimedBatch(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        claimToken: String
    ): Int

    /**
     * Confirms delivery strictly upon verified server acknowledgement via worker claim.
     *
     * Invariants:
     * - Requires active claim lease (non-blank claimToken, status in_flight, lease not expired).
     * - Validates server ULID format and payload digest parity.
     * - Completed record exact mapping replay: re-confirming identical mapping returns true without mutation.
     * - Conflicting mapping on confirmed record is rejected, preserving original.
     * - Rejects un-claimed records (pending, auth_blocked) and conflict records.
     */
    fun confirmDelivery(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: PayloadDigest,
        invoiceUlid: ServerUlid,
        paymentUlid: ServerUlid?,
        serverAcknowledgedAt: String,
        claimToken: String
    ): Boolean

    /**
     * Reconciles delivery confirmation from status query without worker claim token.
     * Explicit path separate from worker claims for an authoritative status acknowledgement.
     * Transitions in_flight or unknown_ack, and pending for retained online intents.
     */
    fun reconcileDeliveryConfirmation(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: PayloadDigest,
        invoiceUlid: ServerUlid,
        paymentUlid: ServerUlid?,
        serverAcknowledgedAt: String
    ): Boolean

    /**
     * Locks queue upon HTTP 401 authentication denial.
     * Persists an explicit scope lock entity keyed by (company_id, actor_id, device_id).
     * Transitions active records (pending, in_flight, unknown_ack) to auth_blocked.
     * Preserves confirmed and conflict records intact without deletion.
     */
    fun lockQueueOnAuthDenied(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        reason: String
    ): Int

    /**
     * Restores queue processing after manager re-authentication for this specific scope.
     * Removes the persisted scope lock and transitions auth_blocked records back to pending.
     */
    fun unlockQueueAfterReauth(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid
    ): Int

    /**
     * Checks if the queue is locked for the given scope via persisted lock table.
     */
    fun isQueueLocked(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid
    ): Boolean

    /**
     * Retrieves an outbox record strictly scoped to company, actor, and device.
     */
    fun getRecord(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid
    ): OutboxRecord?

    /**
     * Retrieves all records within the specified tenant/user/device scope.
     */
    fun recordVerifiedRejection(
        companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        receipt: com.example.data.mobile.sync.ServerSaleRejection, claimToken: String? = null
    ): Boolean = false

    /** Local cash handling acknowledgement only; never a payment or refund command. */
    fun acknowledgeRejectedSale(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        clientEventId: ClientUuid): Boolean = false

    fun loadLocalTender(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        clientEventId: ClientUuid, digest: String): Pair<String, String>? = null

    fun oldestHeldOnlineSale(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid): OutboxRecord?

    fun confirmedInvoiceMappings(
        companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid, invoiceIds: List<String>
    ): List<ConfirmedSaleMapping>

    fun getRecordsByScope(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid
    ): List<OutboxRecord>

    /**
     * Retrieves records filtered by scope and status.
     */
    fun getRecordsByStatus(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        status: OutboxStatus
    ): List<OutboxRecord>

    /**
     * Calculates the pending offline sales count and exact settled total amount
     * under the given lease where delivery status is not yet 'confirmed'.
     * Survives restarts and process kills as it is queried directly from persistent Room storage.
     */
    /** Reserve lifetime capacity and immutable receipt in the same SQLite transaction. */
    fun captureLeaseSale(
        lease: com.example.data.mobile.contract.v2.OfflineSaleLease,
        event: OfflineSaleEventV2,
        validateScope: () -> Unit
    ): CaptureResult

    fun reconcileOfflineLease(lease: com.example.data.mobile.contract.v2.OfflineSaleLease,
        store: com.example.data.mobile.offline.OfflineLeaseStore, requestElapsed: Long): com.example.data.mobile.contract.v2.OfflineSaleLease =
        throw UnsupportedOperationException("Durable lease reconciliation is required")

    fun getOfflineQueueRecords(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid): List<OutboxRecord> =
        getRecordsByScope(companyId, actorId, deviceId).filter { it.event.deviceLeaseId != null && it.status != OutboxStatus.CONFIRMED }

    fun getPendingOfflineSalesBudget(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        deviceLeaseId: ClientUuid
    ): Pair<Int, BigDecimal>

    fun saveHeldSaleDisplayMetadata(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: String,
        lines: List<HeldSaleLineDisplayMetadata>
    ) {}

    fun loadHeldSaleDisplayMetadata(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: String
    ): List<HeldSaleLineDisplayMetadata> = emptyList()
}

data class HeldSaleLineDisplayMetadata(
    val productId: String,
    val productUnitId: String,
    val nameAr: String,
    val nameEn: String,
    val unitAr: String,
    val unitEn: String
)

class OutboxRepositoryImpl(
    private val database: OutboxDatabase,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val payloadCipher: OutboxPayloadCipher = OutboxPayloadCipher(),
    private val requireLeaseAuthorization: Boolean = false,
    private val leaseAuthority: ((com.example.data.mobile.contract.v2.OfflineSaleLease, OfflineSaleEventV2) -> Boolean)? = null
) : OutboxRepository {

    private val leaseCaptureDepth = ThreadLocal.withInitial { 0 }

    private fun decryptRecord(record: OutboxRecord) =
        OutboxRecord(payloadCipher.decrypt(record.event), record.deliveryState)

    /**
     * Explicit, atomic logical conversion. Requires retained plaintext bytes and a usable key.
     * SQLite rollback preserves all rows and locks on failure; old pages/WAL may retain plaintext.
     * This is NOT secure erasure. No automatic startup conversion or fallback.
     */
    fun convertLegacyPayloads() {
        database.runInTransaction {
            val events = database.outboxDao().allEventsForConversion()
            if (events.isEmpty()) return@runInTransaction

            val hasEncrypted = events.any { payloadCipher.isEncrypted(it.payloadBytes) }

            // 1. Pre-validation phase: reject any corrupt/future STO envelopes and validate legacy plaintext
            for (event in events) {
                val bytes = event.payloadBytes
                if (payloadCipher.isEncrypted(bytes)) {
                    // STO/1 envelope
                } else if (payloadCipher.hasStoEnvelope(bytes)) {
                    // Unknown or invalid STO envelope (e.g. STO/2+) -> reject immediately
                    throw OutboxStorageException(OutboxStorageError.CORRUPT)
                } else {
                    // Candidate legacy plaintext -> must strictly validate against immutable row metadata
                    payloadCipher.verifyLegacy(event)
                }
            }

            // 2. Cryptographic engine preparation:
            // If encrypted rows exist, require existing key (fail closed without generating replacement).
            payloadCipher.prepare(hasEncrypted)

            // 3. Authenticate all existing encrypted rows BEFORE making any persistent updates.
            // If any encrypted row cannot be decrypted (missing key, invalid tag, corrupt cipher),
            // this throws and rolls back the transaction before any replacePayloadForConversion.
            for (event in events) {
                if (payloadCipher.isEncrypted(event.payloadBytes)) {
                    payloadCipher.decrypt(event)
                }
            }

            // 4. Conversion phase: encrypt and persist each legacy plaintext row
            for (event in events) {
                if (!payloadCipher.isEncrypted(event.payloadBytes)) {
                    val encrypted = payloadCipher.encrypt(event)
                    database.outboxDao().replacePayloadForConversion(
                        event.companyId, event.clientEventId, encrypted.payloadBytes
                    )
                }
            }
        }
    }

    override fun captureSale(
        event: OfflineSaleEvent,
        rawUtf8Json: ByteArray?
    ): CaptureResult {
        require(!requireLeaseAuthorization) { "Production offline capture requires the atomic lease policy boundary" }
        // Defensive copy at entry BEFORE validation (TOCTOU defensive copy)
        val clonedRaw = rawUtf8Json?.clone()

        if (clonedRaw != null) {
            // Bound input 1 MiB BEFORE decode allocation
            require(clonedRaw.size <= ContractConstants.MAX_PAYLOAD_BYTES) {
                "rawUtf8Json payload size ${clonedRaw.size} exceeds maximum allowed ${ContractConstants.MAX_PAYLOAD_BYTES} bytes"
            }
        }

        // 1. Strict UTF-8 decoding & validation
        val canonicalBytes = if (clonedRaw != null) {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val jsonString = try {
                decoder.decode(ByteBuffer.wrap(clonedRaw)).toString()
            } catch (e: CharacterCodingException) {
                throw IllegalArgumentException("Malformed UTF-8 byte sequence in rawUtf8Json for event ${event.clientEventId}", e)
            }
            val parsedJson = StrictJsonParser.parse(jsonString).asObject()
            val parsedEvent = OfflineSaleEvent.fromStrictJson(parsedJson)
            require(parsedEvent == event) {
                "Provided rawUtf8Json does not match OfflineSaleEvent (client_event_id: ${event.clientEventId})"
            }
            val canonicalSerializerBytes = CanonicalJsonSerializer.serialize(event).toByteArray(StandardCharsets.UTF_8)
            require(clonedRaw.contentEquals(canonicalSerializerBytes)) {
                "Provided rawUtf8Json is not canonical (byte exact parity required) for event ${event.clientEventId}"
            }
            clonedRaw
        } else {
            CanonicalJsonSerializer.serialize(event).toByteArray(StandardCharsets.UTF_8)
        }

        val computedDigest = event.computePayloadDigest()
        val byteDigest = PayloadDigest.fromBytes(canonicalBytes)
        require(computedDigest == byteDigest) {
            "Canonical bytes digest ($byteDigest) does not match event digest ($computedDigest) for event ${event.clientEventId}"
        }

        return executeCaptureTransaction(
            companyIdStr = event.companyId.value,
            actorIdStr = event.actorId.value,
            deviceIdStr = event.deviceId.value,
            deviceLeaseIdStr = event.deviceLeaseId.value,
            clientEventIdStr = event.clientEventId.value,
            capturedAtStr = event.capturedAt,
            eventVersion = event.eventVersion,
            payloadDigestStr = computedDigest.value,
            canonicalBytes = canonicalBytes
        )
    }

    override fun captureSaleV2(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        rawCanonicalEventUtf8: ByteArray
    ): CaptureResult {
        // 1. Defensive copy at entry BEFORE validation (TOCTOU defensive copy)
        val clonedRaw = rawCanonicalEventUtf8.clone()

        // 2. Bound input 1 MiB BEFORE decode allocation
        require(clonedRaw.size <= ContractConstants.MAX_PAYLOAD_BYTES) {
            "rawCanonicalEventUtf8 size ${clonedRaw.size} exceeds maximum allowed 1 MiB (${ContractConstants.MAX_PAYLOAD_BYTES} bytes)"
        }

        // 3. Strict UTF-8 decoding with REPORT (no silent replacement)
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val jsonString = try {
            decoder.decode(ByteBuffer.wrap(clonedRaw)).toString()
        } catch (e: CharacterCodingException) {
            throw IllegalArgumentException("Malformed UTF-8 byte sequence in rawCanonicalEventUtf8", e)
        }

        // 4. Strict parse direct root OfflineSaleEventV2:
        val parsedJson = StrictJsonParser.parse(jsonString).asObject()
        val event = OfflineSaleEventV2.fromStrictJson(parsedJson)
        return captureSaleV2(
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            currencyMinorUnits = currencyMinorUnits,
            event = event,
            rawCanonicalEventUtf8 = clonedRaw
        )
    }

    override fun captureOnlineSaleIntent(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        profile: OnlineSaleIntentProfile,
        rawCanonicalProfileUtf8: ByteArray?,
        requireNoOtherHeldSale: Boolean,
        localTender: Pair<String, String>?
    ): CaptureResult {
        // Guard 1: Scope parameters MUST match profile identity BEFORE write
        require(companyId == profile.companyId) {
            "Explicit companyId ($companyId) does not match profile companyId (${profile.companyId})"
        }
        require(actorId == profile.actorId) {
            "Explicit actorId ($actorId) does not match profile actorId (${profile.actorId})"
        }
        require(deviceId == profile.deviceId) {
            "Explicit deviceId ($deviceId) does not match profile deviceId (${profile.deviceId})"
        }
        require(currencyMinorUnits == profile.currencyMinorUnits) {
            "Explicit currencyMinorUnits ($currencyMinorUnits) does not match profile currencyMinorUnits (${profile.currencyMinorUnits})"
        }

        // Canonical bytes validation & defensive copy
        val canonicalBytes = if (rawCanonicalProfileUtf8 != null) {
            val clonedRaw = rawCanonicalProfileUtf8.clone()
            require(clonedRaw.size <= ContractConstants.MAX_PAYLOAD_BYTES) {
                "rawCanonicalProfileUtf8 size ${clonedRaw.size} exceeds maximum allowed 1 MiB (${ContractConstants.MAX_PAYLOAD_BYTES} bytes)"
            }
            val expectedBytes = CanonicalJsonSerializer.serialize(profile).toByteArray(StandardCharsets.UTF_8)
            require(clonedRaw.contentEquals(expectedBytes)) {
                "Provided rawCanonicalProfileUtf8 is not canonical for event ${profile.clientEventId}"
            }
            clonedRaw
        } else {
            CanonicalJsonSerializer.serialize(profile).toByteArray(StandardCharsets.UTF_8)
        }

        val computedDigest = profile.computePayloadDigest()
        val byteDigest = PayloadDigest.fromBytes(canonicalBytes)
        require(computedDigest == byteDigest) {
            "Canonical bytes digest ($byteDigest) does not match profile digest ($computedDigest) for event ${profile.clientEventId}"
        }

        return database.runInTransaction<CaptureResult> {
            val result = executeCaptureTransaction(
                companyIdStr = profile.companyId.value,
                actorIdStr = profile.actorId.value,
                deviceIdStr = profile.deviceId.value,
                deviceLeaseIdStr = null, // No fabricated offline lease!
                clientEventIdStr = profile.clientEventId.value,
                capturedAtStr = java.text.SimpleDateFormat("yyyy-MM-dd\'T\'HH:mm:ss.SSS\'Z\'", java.util.Locale.ROOT).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(java.util.Date(clock())),
                eventVersion = 2,
                payloadDigestStr = computedDigest.value,
                canonicalBytes = canonicalBytes,
                currencyMinorUnits = profile.currencyMinorUnits,
                requireNoOtherHeldSale = requireNoOtherHeldSale
            )
            if (result is CaptureResult.Created && localTender != null) {
                require(BigDecimal(localTender.first).subtract(BigDecimal(localTender.second)).compareTo(profile.payment.amount.value) == 0) {
                    "Local cash details do not match retained settlement"
                }
                saveLocalTender(companyId, actorId, deviceId, profile.clientEventId, computedDigest.value, localTender.first, localTender.second)
            }
            result
        }
    }

    override fun captureSaleV2(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        event: OfflineSaleEventV2,
        rawCanonicalEventUtf8: ByteArray?
    ): CaptureResult {
        val intakeReq = OfflineSaleIntakeRequestV2(
            clientEventId = event.clientEventId,
            deviceId = event.deviceId,
            capturedAt = event.capturedAt,
            payloadDigest = event.computePayloadDigest(),
            event = event
        )
        return captureSaleV2(
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            currencyMinorUnits = currencyMinorUnits,
            intakeRequest = intakeReq,
            rawCanonicalEventUtf8 = rawCanonicalEventUtf8
        )
    }

    override fun captureSaleV2(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        currencyMinorUnits: Int,
        intakeRequest: OfflineSaleIntakeRequestV2,
        rawCanonicalEventUtf8: ByteArray?
    ): CaptureResult {
        // Defensive copy at entry BEFORE validation (TOCTOU defensive copy)
        val clonedRaw = rawCanonicalEventUtf8?.clone()

        if (clonedRaw != null) {
            // Bound input 1 MiB BEFORE decode allocation
            require(clonedRaw.size <= ContractConstants.MAX_PAYLOAD_BYTES) {
                "rawCanonicalEventUtf8 size ${clonedRaw.size} exceeds maximum allowed 1 MiB (${ContractConstants.MAX_PAYLOAD_BYTES} bytes)"
            }
        }

        val event = intakeRequest.event
        require(!requireLeaseAuthorization || (leaseCaptureDepth.get() ?: 0) > 0) {
            "Offline capture requires the atomic lease policy boundary"
        }

        // Guard 1: Scope parameters MUST match captured identity BEFORE disclosing existing row
        require(companyId == event.companyId) {
            "Explicit companyId ($companyId) does not match captured event companyId (${event.companyId})"
        }
        require(actorId == event.actorId) {
            "Explicit actorId ($actorId) does not match captured event actorId (${event.actorId})"
        }
        require(deviceId == event.deviceId && deviceId == intakeRequest.deviceId) {
            "Explicit deviceId ($deviceId) does not match captured event deviceId (${event.deviceId})"
        }

        // Intake request envelope field bindings match event
        require(intakeRequest.clientEventId == event.clientEventId) {
            "Intake envelope clientEventId (${intakeRequest.clientEventId}) does not match event clientEventId (${event.clientEventId})"
        }
        require(intakeRequest.capturedAt == event.capturedAt) {
            "Intake envelope capturedAt (${intakeRequest.capturedAt}) does not match event capturedAt (${event.capturedAt})"
        }
        val computedDigest = event.computePayloadDigest()
        require(intakeRequest.payloadDigest == computedDigest) {
            "Intake envelope payloadDigest (${intakeRequest.payloadDigest}) does not match event canonical digest ($computedDigest)"
        }

        // Guard 2: Mandatory qualified currencyMinorUnits in 0..6 (no fallback / guessing)
        require(currencyMinorUnits in 0..6) {
            "currencyMinorUnits must be between 0 and 6, got $currencyMinorUnits (no fallback or guessing permitted)"
        }

        // Guard 3: Validate money semantics and exact minor units before transaction
        val payment = event.payment
        val settledBd = PaymentDecimalConsistency.parseAndValidateMonetaryAmount(payment.amountSettled.toPlainString(), currencyMinorUnits)
            ?: throw IllegalArgumentException("payment.amountSettled (${payment.amountSettled.lexeme}) has invalid scale for currencyMinorUnits=$currencyMinorUnits")
        require(settledBd > BigDecimal.ZERO) {
            "payment.amountSettled must be strictly positive according to schema, got ${payment.amountSettled.lexeme}"
        }

        val tenderedBd = PaymentDecimalConsistency.parseAndValidateMonetaryAmount(payment.amountTendered.toPlainString(), currencyMinorUnits)
            ?: throw IllegalArgumentException("payment.amountTendered (${payment.amountTendered.lexeme}) has invalid scale for currencyMinorUnits=$currencyMinorUnits")

        val changeBd = PaymentDecimalConsistency.parseAndValidateMonetaryAmount(payment.changeReturned.toPlainString(), currencyMinorUnits)
            ?: throw IllegalArgumentException("payment.changeReturned (${payment.changeReturned.lexeme}) has invalid scale for currencyMinorUnits=$currencyMinorUnits")

        require(tenderedBd.compareTo(settledBd.add(changeBd)) == 0) {
            "Payment tender conservation violated: tendered ($tenderedBd) != settled ($settledBd) + change ($changeBd)"
        }

        var lineSum = BigDecimal.ZERO
        for (line in event.lines) {
            val lineTotalBd = PaymentDecimalConsistency.parseAndValidateMonetaryAmount(line.lineTotal.toPlainString(), currencyMinorUnits)
                ?: throw IllegalArgumentException("line.lineTotal (${line.lineTotal.lexeme}) has invalid scale for currencyMinorUnits=$currencyMinorUnits")
            require(lineTotalBd > BigDecimal.ZERO) {
                "lineTotal must be strictly positive according to schema, got ${line.lineTotal.lexeme}"
            }

            val taxAmountBd = PaymentDecimalConsistency.parseAndValidateMonetaryAmount(line.taxAmount.toPlainString(), currencyMinorUnits)
                ?: throw IllegalArgumentException("line.taxAmount (${line.taxAmount.lexeme}) has invalid scale for currencyMinorUnits=$currencyMinorUnits")
            require(taxAmountBd >= BigDecimal.ZERO) {
                "taxAmount must be non-negative, got ${line.taxAmount.lexeme}"
            }

            lineSum = lineSum.add(line.lineTotal.value)
        }

        require(lineSum.compareTo(settledBd) == 0) {
            "Sum of line totals ($lineSum) does not match payment settled ($settledBd)"
        }

        // Guard 4: Canonical UTF-8 bytes and digest verification
        val canonicalBytes = if (clonedRaw != null) {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val jsonString = try {
                decoder.decode(ByteBuffer.wrap(clonedRaw)).toString()
            } catch (e: CharacterCodingException) {
                throw IllegalArgumentException("Malformed UTF-8 byte sequence in rawCanonicalEventUtf8 for event ${event.clientEventId}", e)
            }
            val parsedJson = StrictJsonParser.parse(jsonString).asObject()
            val parsedEvent = OfflineSaleEventV2.fromStrictJson(parsedJson)
            require(parsedEvent == event) {
                "Provided rawCanonicalEventUtf8 does not match OfflineSaleEventV2 (client_event_id: ${event.clientEventId})"
            }

            // Require byte-exact parity with canonical serializer bytes:
            // Fails closed on formatted whitespace, key ordering differences, or decimal lexeme alterations.
            val canonicalSerializerBytes = CanonicalJsonSerializer.serialize(event).toByteArray(StandardCharsets.UTF_8)
            require(clonedRaw.contentEquals(canonicalSerializerBytes)) {
                "Provided rawCanonicalEventUtf8 is not canonical (byte exact parity required; formatted whitespace, key order differences, or decimal lexeme alterations are rejected) for event ${event.clientEventId}"
            }

            val rawDigest = PayloadDigest.fromBytes(clonedRaw)
            require(rawDigest == computedDigest) {
                "Canonical bytes digest ($rawDigest) does not match event digest ($computedDigest) for event ${event.clientEventId}"
            }
            require(rawDigest == intakeRequest.payloadDigest) {
                "Canonical bytes digest ($rawDigest) does not match intake request payload digest (${intakeRequest.payloadDigest})"
            }

            clonedRaw
        } else {
            // Typed model without supplied raw: serialize once for initial capture (expressly new capture, not normalizing existing bytes)
            val serialized = CanonicalJsonSerializer.serialize(event).toByteArray(StandardCharsets.UTF_8)
            val byteDigest = PayloadDigest.fromBytes(serialized)
            require(computedDigest == byteDigest) {
                "Canonical bytes digest ($byteDigest) does not match event digest ($computedDigest) for event ${event.clientEventId}"
            }
            require(computedDigest == intakeRequest.payloadDigest) {
                "Event digest ($computedDigest) does not match intake request payload digest (${intakeRequest.payloadDigest})"
            }
            serialized
        }

        // Guard 5: Execute atomic capture transaction sharing verified machinery
        return executeCaptureTransaction(
            companyIdStr = event.companyId.value,
            actorIdStr = event.actorId.value,
            deviceIdStr = event.deviceId.value,
            deviceLeaseIdStr = event.deviceLeaseId.value,
            clientEventIdStr = event.clientEventId.value,
            capturedAtStr = event.capturedAt,
            eventVersion = event.eventVersion,
            payloadDigestStr = computedDigest.value,
            canonicalBytes = canonicalBytes,
            currencyMinorUnits = currencyMinorUnits
        )
    }

    private fun executeCaptureTransaction(
        companyIdStr: String,
        actorIdStr: String,
        deviceIdStr: String,
        deviceLeaseIdStr: String?,
        clientEventIdStr: String,
        capturedAtStr: String,
        eventVersion: Int,
        payloadDigestStr: String,
        canonicalBytes: ByteArray,
        currencyMinorUnits: Int? = null,
        requireNoOtherHeldSale: Boolean = false
    ): CaptureResult {
        val now = clock()
        return database.runInTransaction<CaptureResult> {
            var existingEvent = database.outboxDao().getEvent(companyIdStr, clientEventIdStr)
            if (existingEvent != null) {
                // Check scope isolation: actor and device MUST match!
                if (existingEvent.actorId != actorIdStr || existingEvent.deviceId != deviceIdStr) {
                    // Cross-scope capture collision!
                    // Must NOT mutate existing event or state.
                    // Must NOT return existing record to the caller (zero data leakage).
                    return@runInTransaction CaptureResult.ScopeRejected(
                        clientEventId = clientEventIdStr,
                        message = "Capture rejected: clientEventId already exists under another actor or device in company $companyIdStr"
                    )
                }

                existingEvent = payloadCipher.decrypt(existingEvent)
                val existingState = database.outboxDao().getDeliveryState(companyIdStr, clientEventIdStr)
                    ?: throw IllegalStateException("Missing delivery state for existing event: $clientEventIdStr")

                if (existingEvent.eventVersion == eventVersion && existingEvent.payloadDigest == payloadDigestStr) {
                    // Idempotent replay: return existing record unmodified
                    CaptureResult.Duplicate(OutboxRecord(existingEvent, existingState))
                } else {
                    // Altered payload / version conflict:
                    // Terminal immutability check: if existing record is CONFIRMED, it CANNOT be demoted to CONFLICT!
                    if (existingState.status in setOf(OutboxStatus.CONFIRMED.wireValue, OutboxStatus.REJECTED.wireValue, OutboxStatus.REJECTION_ACKNOWLEDGED.wireValue)) {
                        CaptureResult.Conflict(
                            clientEventId = clientEventIdStr,
                            existingDigest = existingEvent.payloadDigest,
                            incomingDigest = payloadDigestStr,
                            existingRecord = OutboxRecord(existingEvent, existingState)
                        )
                    } else {
                        // Mark CONFLICT on delivery state with NO replacement of original event
                        database.outboxDao().markConflict(
                            companyId = companyIdStr,
                            clientEventId = clientEventIdStr,
                            reason = "Local conflict: incoming digest $payloadDigestStr != existing ${existingEvent.payloadDigest}",
                            nowMillis = now
                        )
                        val updatedState = database.outboxDao().getDeliveryState(companyIdStr, clientEventIdStr)!!
                        CaptureResult.Conflict(
                            clientEventId = clientEventIdStr,
                            existingDigest = existingEvent.payloadDigest,
                            incomingDigest = payloadDigestStr,
                            existingRecord = OutboxRecord(existingEvent, updatedState)
                        )
                    }
                }
            } else {
                if (requireNoOtherHeldSale &&
                    database.outboxDao().oldestHeldOnlineSaleId(companyIdStr, actorIdStr, deviceIdStr) != null
                ) {
                    return@runInTransaction CaptureResult.ScopeRejected(clientEventIdStr, "A sale is pending verification")
                }
                // New event insertion.
                // Check if queue is locked due to auth denial:
                val isLocked = database.outboxDao().isScopeLocked(companyIdStr, actorIdStr, deviceIdStr)
                // Online checkout cannot start under a durable lock, even with no held rows.
                // Preserve duplicate reads above and the storage-only offline capture policy.
                if (isLocked && deviceLeaseIdStr == null) {
                    return@runInTransaction CaptureResult.ScopeRejected(clientEventIdStr, "Sale queue locked")
                }
                val initialStatus = if (isLocked) {
                    OutboxStatus.AUTH_BLOCKED.wireValue
                } else {
                    OutboxStatus.PENDING.wireValue
                }
                val initialError = if (isLocked) "Captured while queue locked due to auth denial" else null

                val eventEntity = OutboxEventEntity(
                    clientEventId = clientEventIdStr,
                    companyId = companyIdStr,
                    actorId = actorIdStr,
                    deviceId = deviceIdStr,
                    deviceLeaseId = deviceLeaseIdStr,
                    capturedAt = capturedAtStr,
                    payloadDigest = payloadDigestStr,
                    payloadBytes = canonicalBytes.clone(),
                    eventVersion = eventVersion,
                    currencyMinorUnits = currencyMinorUnits
                )
                val stateEntity = OutboxDeliveryStateEntity(
                    clientEventId = clientEventIdStr,
                    companyId = companyIdStr,
                    actorId = actorIdStr,
                    deviceId = deviceIdStr,
                    status = initialStatus,
                    attemptCount = 0,
                    lastAttemptAt = null,
                    claimToken = null,
                    claimExpiresAt = null,
                    invoiceUlid = null,
                    paymentUlid = null,
                    serverUlid = null,
                    serverAcknowledgedAt = null,
                    errorMessage = initialError,
                    createdAt = now,
                    updatedAt = now
                )
                payloadCipher.prepare(database.outboxDao().eventCount() > 0)
                database.outboxDao().insertEvent(payloadCipher.encrypt(eventEntity))
                database.outboxDao().insertDeliveryState(stateEntity)
                CaptureResult.Created(OutboxRecord(eventEntity, stateEntity))
            }
        }
    }

    override fun claimNextBatch(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        batchSize: Int,
        leaseDurationMillis: Long,
        onlyEventId: ClientUuid?,
        offlineOnly: Boolean
    ): ClaimedBatch {
        require(batchSize in 1..OutboxRepository.MAX_BATCH_SIZE) {
            "batchSize must be between 1 and ${OutboxRepository.MAX_BATCH_SIZE} (was $batchSize)"
        }
        require(leaseDurationMillis in 1_000L..OutboxRepository.MAX_LEASE_DURATION_MILLIS) {
            "leaseDurationMillis must be between 1,000 and ${OutboxRepository.MAX_LEASE_DURATION_MILLIS} ms (was $leaseDurationMillis)"
        }

        val now = clock()
        val claimExpiresAt = try {
            Math.addExact(now, leaseDurationMillis)
        } catch (e: ArithmeticException) {
            Long.MAX_VALUE
        }

        return database.runInTransaction<ClaimedBatch> {
            if (database.outboxDao().isScopeLocked(companyId.value, actorId.value, deviceId.value)) {
                throw QueueLockedException("Queue is locked due to authentication denial for company $companyId, actor $actorId")
            }

            val claimToken = UUID.randomUUID().toString()
            val candidateIds = database.outboxDao().findClaimCandidateIds(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                nowMillis = now,
                limit = batchSize,
                onlyEventId = onlyEventId?.value,
                offlineOnly = offlineOnly
            )

            val claimedRecords = mutableListOf<OutboxRecord>()
            for (candidateId in candidateIds) {
                val updated = database.outboxDao().executeClaimCas(
                    clientEventId = candidateId,
                    companyId = companyId.value,
                    actorId = actorId.value,
                    deviceId = deviceId.value,
                    claimToken = claimToken,
                    claimExpiresAt = claimExpiresAt,
                    nowMillis = now
                )
                if (updated == 1) {
                    val record = database.outboxDao().getRecord(companyId.value, actorId.value, deviceId.value, candidateId)
                    if (record != null) {
                        claimedRecords.add(decryptRecord(record))
                    }
                }
            }
            ClaimedBatch(claimToken = claimToken, records = claimedRecords)
        }
    }

    override fun recordTimeout(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        claimToken: String,
        errorMessage: String
    ): Boolean {
        require(claimToken.isNotBlank()) { "claimToken must not be blank" }
        val now = clock()
        return database.runInTransaction<Boolean> {
            val state = database.outboxDao().getDeliveryState(companyId.value, clientEventId.value)
                ?: return@runInTransaction false

            if (state.companyId != companyId.value || state.actorId != actorId.value || state.deviceId != deviceId.value) {
                return@runInTransaction false
            }
            if (state.status != OutboxStatus.IN_FLIGHT.wireValue || state.claimToken != claimToken) {
                // Terminal or state mismatch: cannot timeout a record that is already confirmed, expired, or claimed elsewhere
                return@runInTransaction false
            }

            val updated = database.outboxDao().recordTimeout(
                clientEventId = clientEventId.value,
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                claimToken = claimToken,
                errorMessage = errorMessage,
                nowMillis = now
            )
            updated == 1
        }
    }

    override fun parkClaimConflict(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        rawClientEventId: String,
        claimToken: String,
        reason: String
    ): Boolean {
        require(claimToken.isNotBlank()) { "claimToken must not be blank" }
        require(rawClientEventId.isNotBlank()) { "rawClientEventId must not be blank" }
        val now = clock()
        return database.runInTransaction<Boolean> {
            val state = database.outboxDao().getDeliveryState(companyId.value, rawClientEventId)
                ?: return@runInTransaction false

            if (state.companyId != companyId.value || state.actorId != actorId.value || state.deviceId != deviceId.value) {
                return@runInTransaction false
            }
            if (state.status != OutboxStatus.IN_FLIGHT.wireValue || state.claimToken != claimToken) {
                return@runInTransaction false
            }
            if (state.claimExpiresAt != null && state.claimExpiresAt < now) {
                return@runInTransaction false
            }

            val updated = database.outboxDao().markClaimConflict(
                clientEventId = rawClientEventId,
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                claimToken = claimToken,
                reason = reason,
                nowMillis = now
            )
            updated == 1
        }
    }

    override fun markClaimConflict(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        claimToken: String,
        reason: String
    ): Boolean {
        return parkClaimConflict(
            companyId = companyId,
            actorId = actorId,
            deviceId = deviceId,
            rawClientEventId = clientEventId.value,
            claimToken = claimToken,
            reason = reason
        )
    }

    override fun releaseClaimedBatch(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        claimToken: String
    ): Int {
        if (claimToken.isBlank()) return 0
        val now = clock()
        return database.runInTransaction<Int> {
            database.outboxDao().releaseClaimedBatch(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                claimToken = claimToken,
                nowMillis = now
            )
        }
    }

    override fun confirmDelivery(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: PayloadDigest,
        invoiceUlid: ServerUlid,
        paymentUlid: ServerUlid?,
        serverAcknowledgedAt: String,
        claimToken: String
    ): Boolean {
        require(claimToken.isNotBlank()) { "claimToken must not be blank for worker delivery confirmation" }
        require(ServerUlid.isValid(invoiceUlid.value)) { "Invalid invoice ULID: '${invoiceUlid.value}'" }
        if (paymentUlid != null) {
            require(ServerUlid.isValid(paymentUlid.value)) { "Invalid payment ULID: '${paymentUlid.value}'" }
            require(paymentUlid != invoiceUlid) { "Payment ULID must not match invoice ULID" }
        }
        com.example.data.mobile.contract.Rfc3339Validator.requireValid(serverAcknowledgedAt, "serverAcknowledgedAt")

        val now = clock()

        return database.runInTransaction<Boolean> {
            val event = database.outboxDao().getEvent(companyId.value, clientEventId.value)
                ?.takeIf { it.actorId == actorId.value && it.deviceId == deviceId.value }
                ?.let { payloadCipher.decrypt(it) }
                ?: throw InvalidAcknowledgementException("No event found for requested scope")

            if (event.companyId != companyId.value) {
                throw InvalidAcknowledgementException(
                    "Company ID mismatch: ack has ${companyId.value}, event has ${event.companyId}"
                )
            }
            if (event.payloadDigest != payloadDigest.value) {
                throw InvalidAcknowledgementException(
                    "Payload digest mismatch: ack has ${payloadDigest.value}, event has ${event.payloadDigest}"
                )
            }

            val profile = try {
                if (event.eventVersion == 2) {
                    val root = StrictJsonParser.parseObject(String(event.payloadBytes, StandardCharsets.UTF_8))
                    if ("lines" in root.properties && "payment" in root.properties) {
                        OnlineSaleIntentProfile.fromStrictJson(root)
                    } else null
                } else null
            } catch (_: Exception) {
                null
            }

            if (paymentUlid == null) {
                if (profile == null || profile.payment.settlementMode != "unpaid") {
                    throw InvalidAcknowledgementException(
                        "Explicit null payment accepted ONLY for original admitted unpaid profile; rejected for ${profile?.payment?.settlementMode ?: "offline/legacy"}"
                    )
                }
            } else {
                if (profile != null && profile.payment.settlementMode == "unpaid") {
                    throw InvalidAcknowledgementException(
                        "Non-null payment ULID ${paymentUlid.value} rejected for original admitted unpaid profile"
                    )
                }
            }

            val state = database.outboxDao().getDeliveryState(companyId.value, clientEventId.value)
                ?: throw InvalidAcknowledgementException("No delivery state found for clientEventId: $clientEventId")

            if (state.companyId != companyId.value || state.actorId != actorId.value || state.deviceId != deviceId.value) {
                throw InvalidAcknowledgementException("Scope mismatch on delivery confirmation")
            }

            // Terminal check: CONFLICT
            if (state.status == OutboxStatus.CONFLICT.wireValue) {
                throw InvalidAcknowledgementException("Cannot confirm an event in CONFLICT state")
            }

            // Terminal check: CONFIRMED
            if (state.status == OutboxStatus.CONFIRMED.wireValue) {
                val currentInvoice = state.invoiceUlid
                val currentPayment = state.paymentUlid
                val matches = currentInvoice == invoiceUlid.value &&
                        currentPayment == paymentUlid?.value
                if (matches) {
                    // Exact mapping replay: return true without mutating existing record
                    return@runInTransaction true
                } else {
                    // Conflicting mapping rejected; preserve original
                    throw InvalidAcknowledgementException(
                        "Conflicting server mapping for already-confirmed record (existing invoice: $currentInvoice, payment: $currentPayment; incoming invoice: ${invoiceUlid.value}, payment: ${paymentUlid?.value}); original preserved"
                    )
                }
            }

            // Status checks: cannot confirm from PENDING or AUTH_BLOCKED
            if (state.status == OutboxStatus.PENDING.wireValue) {
                throw InvalidAcknowledgementException("Cannot confirm an event in PENDING state; record must be claimed first")
            }
            if (state.status == OutboxStatus.AUTH_BLOCKED.wireValue) {
                throw InvalidAcknowledgementException("Cannot confirm an event in AUTH_BLOCKED state")
            }

            // Worker claim check: must be in_flight
            if (state.status != OutboxStatus.IN_FLIGHT.wireValue) {
                throw InvalidAcknowledgementException("Cannot confirm delivery: state is '${state.status}', expected 'in_flight'")
            }

            // Claim token check
            if (state.claimToken != claimToken) {
                throw InvalidAcknowledgementException("Claim token mismatch: active lease held by another worker")
            }

            // Lease expiry check
            if (state.claimExpiresAt != null && state.claimExpiresAt < now) {
                throw InvalidAcknowledgementException("Claim lease expired at ${state.claimExpiresAt}, current time is $now")
            }

            val updated = database.outboxDao().confirmDelivery(
                clientEventId = clientEventId.value,
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                claimToken = claimToken,
                invoiceUlid = invoiceUlid.value,
                paymentUlid = paymentUlid?.value,
                serverUlid = invoiceUlid.value,
                serverAcknowledgedAt = serverAcknowledgedAt,
                nowMillis = now
            )
            updated == 1
        }
    }

    override fun reconcileDeliveryConfirmation(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: PayloadDigest,
        invoiceUlid: ServerUlid,
        paymentUlid: ServerUlid?,
        serverAcknowledgedAt: String
    ): Boolean {
        require(ServerUlid.isValid(invoiceUlid.value)) { "Invalid invoice ULID: '${invoiceUlid.value}'" }
        if (paymentUlid != null) {
            require(ServerUlid.isValid(paymentUlid.value)) { "Invalid payment ULID: '${paymentUlid.value}'" }
            require(paymentUlid != invoiceUlid) { "Payment ULID must not match invoice ULID" }
        }
        com.example.data.mobile.contract.Rfc3339Validator.requireValid(serverAcknowledgedAt, "serverAcknowledgedAt")

        val now = clock()

        return database.runInTransaction<Boolean> {
            val event = database.outboxDao().getEvent(companyId.value, clientEventId.value)
                ?.takeIf { it.actorId == actorId.value && it.deviceId == deviceId.value }
                ?.let { payloadCipher.decrypt(it) }
                ?: throw InvalidAcknowledgementException("No event found for requested scope")

            if (event.companyId != companyId.value) {
                throw InvalidAcknowledgementException("Company ID mismatch on reconciliation")
            }
            if (event.payloadDigest != payloadDigest.value) {
                throw InvalidAcknowledgementException("Payload digest mismatch on reconciliation")
            }

            val profile = try {
                if (event.eventVersion == 2) {
                    val root = StrictJsonParser.parseObject(String(event.payloadBytes, StandardCharsets.UTF_8))
                    if ("lines" in root.properties && "payment" in root.properties) {
                        OnlineSaleIntentProfile.fromStrictJson(root)
                    } else null
                } else null
            } catch (_: Exception) {
                null
            }

            if (profile != null && (event.deviceLeaseId != null || profile.companyId != companyId ||
                profile.actorId != actorId || profile.deviceId != deviceId || profile.clientEventId != clientEventId ||
                profile.computePayloadDigest() != payloadDigest || PayloadDigest.fromBytes(event.payloadBytes) != payloadDigest)) {
                throw InvalidAcknowledgementException("Stored online intent scope mismatch")
            }

            if (paymentUlid == null) {
                if (profile == null || profile.payment.settlementMode != "unpaid") {
                    throw InvalidAcknowledgementException(
                        "Explicit null payment accepted ONLY for original admitted unpaid profile; rejected for ${profile?.payment?.settlementMode ?: "offline/legacy"}"
                    )
                }
            } else {
                if (profile != null && profile.payment.settlementMode == "unpaid") {
                    throw InvalidAcknowledgementException(
                        "Non-null payment ULID ${paymentUlid.value} rejected for original admitted unpaid profile"
                    )
                }
            }

            val state = database.outboxDao().getDeliveryState(companyId.value, clientEventId.value)
                ?: throw InvalidAcknowledgementException("No delivery state found for clientEventId: $clientEventId")

            if (state.companyId != companyId.value || state.actorId != actorId.value || state.deviceId != deviceId.value) {
                throw InvalidAcknowledgementException("Scope mismatch on reconciliation")
            }

            if (state.status in setOf(OutboxStatus.REJECTED.wireValue, OutboxStatus.REJECTION_ACKNOWLEDGED.wireValue) ||
                (state.status == OutboxStatus.CONFLICT.wireValue && profile == null)) {
                throw InvalidAcknowledgementException("Cannot reconcile this terminal event")
            }

            if (state.status == OutboxStatus.CONFIRMED.wireValue) {
                val currentInvoice = state.invoiceUlid
                val currentPayment = state.paymentUlid
                val matches = currentInvoice == invoiceUlid.value &&
                        currentPayment == paymentUlid?.value
                if (matches) {
                    return@runInTransaction true
                } else {
                    throw InvalidAcknowledgementException(
                        "Conflicting server mapping on reconciliation for already-confirmed record; original preserved"
                    )
                }
            }

            // An authenticated status lookup can confirm a previously posted online intent
            // even if the process stopped before recording a local claim.
            val allowPending = profile != null
            if (state.status != OutboxStatus.IN_FLIGHT.wireValue &&
                state.status != OutboxStatus.UNKNOWN_ACK.wireValue &&
                !(allowPending && state.status in setOf(OutboxStatus.PENDING.wireValue, OutboxStatus.CONFLICT.wireValue))
            ) {
                throw InvalidAcknowledgementException("Cannot reconcile confirmation for record in state '${state.status}'")
            }

            val updated = database.outboxDao().reconcileConfirmation(
                allowPending = allowPending,
                clientEventId = clientEventId.value,
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                invoiceUlid = invoiceUlid.value,
                paymentUlid = paymentUlid?.value,
                serverUlid = invoiceUlid.value,
                serverAcknowledgedAt = serverAcknowledgedAt,
                nowMillis = now
            )
            updated == 1
        }
    }

    override fun lockQueueOnAuthDenied(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        reason: String
    ): Int {
        val now = clock()
        return database.runInTransaction<Int> {
            val lockEntity = OutboxScopeLockEntity(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                lockedAt = now,
                reason = reason
            )
            database.outboxDao().insertScopeLock(lockEntity)
            database.outboxDao().lockQueueOnAuthDenied(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                reason = reason,
                nowMillis = now
            )
        }
    }

    override fun unlockQueueAfterReauth(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid
    ): Int {
        val now = clock()
        return database.runInTransaction<Int> {
            database.outboxDao().deleteScopeLock(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value
            )
            database.outboxDao().unlockQueueAfterReauth(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                nowMillis = now
            )
        }
    }

    override fun isQueueLocked(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid
    ): Boolean {
        return database.outboxDao().isScopeLocked(
            companyId = companyId.value,
            actorId = actorId.value,
            deviceId = deviceId.value
        )
    }

    override fun getRecord(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid
    ): OutboxRecord? {
        return database.outboxDao().getRecord(
            companyId = companyId.value,
            actorId = actorId.value,
            deviceId = deviceId.value,
            clientEventId = clientEventId.value
        )?.let { decryptRecord(it) }
    }

    override fun recordVerifiedRejection(
        companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        receipt: com.example.data.mobile.sync.ServerSaleRejection, claimToken: String?
    ): Boolean = database.runInTransaction<Boolean> {
        if (receipt.companyId != companyId || isQueueLocked(companyId, actorId, deviceId)) return@runInTransaction false
        val record = getRecord(companyId, actorId, deviceId, receipt.clientEventId) ?: return@runInTransaction false
        if (record.eventVersion != 2 || record.event.deviceLeaseId != null ||
            record.payloadDigest != receipt.payloadDigest.value ||
            PayloadDigest.fromBytes(record.payloadBytes) != receipt.payloadDigest) return@runInTransaction false
        val profile = OnlineSaleIntentProfile.fromStrictJson(StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8)))
        if (profile.companyId != companyId || profile.actorId != actorId || profile.deviceId != deviceId ||
            profile.clientEventId != receipt.clientEventId || profile.computePayloadDigest() != receipt.payloadDigest) return@runInTransaction false
        val state = record.deliveryState
        if (record.status == OutboxStatus.REJECTED || record.status == OutboxStatus.REJECTION_ACKNOWLEDGED) return@runInTransaction claimToken == null
        if (state.invoiceUlid != null || state.paymentUlid != null || state.serverUlid != null || state.serverAcknowledgedAt != null) return@runInTransaction false
        val now = clock()
        if (claimToken != null) {
            if (record.status != OutboxStatus.IN_FLIGHT || state.claimToken != claimToken ||
                (state.claimExpiresAt ?: 0L) <= now) return@runInTransaction false
        } else if (record.status == OutboxStatus.IN_FLIGHT) {
            // A status check after process death may retire an expired online claim.
            // It cannot take ownership from a live sender, or post the sale again.
            val expiry = state.claimExpiresAt ?: return@runInTransaction false
            if (state.claimToken == null || expiry > now) return@runInTransaction false
        } else if (record.status !in setOf(OutboxStatus.PENDING, OutboxStatus.UNKNOWN_ACK, OutboxStatus.CONFLICT)) {
            return@runInTransaction false
        }
        database.openHelper.writableDatabase.execSQL(
            "UPDATE outbox_delivery_states SET status='rejected', claim_token=NULL, claim_expires_at=NULL, error_message='ONLINE_SALE_REJECTED', updated_at=? WHERE company_id=? AND actor_id=? AND device_id=? AND client_event_id=?",
            arrayOf<Any>(now, companyId.value, actorId.value, deviceId.value, receipt.clientEventId.value))
        true
    }

    override fun acknowledgeRejectedSale(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        clientEventId: ClientUuid): Boolean = database.runInTransaction<Boolean> {
        if (isQueueLocked(companyId, actorId, deviceId)) return@runInTransaction false
        val record = getRecord(companyId, actorId, deviceId, clientEventId) ?: return@runInTransaction false
        if (record.status != OutboxStatus.REJECTED) return@runInTransaction false
        database.openHelper.writableDatabase.execSQL(
            "UPDATE outbox_delivery_states SET status='rejection_acknowledged', error_message='LOCAL_CASH_HANDLING_ACKNOWLEDGED', updated_at=? WHERE company_id=? AND actor_id=? AND device_id=? AND client_event_id=? AND status='rejected'",
            arrayOf<Any>(clock(), companyId.value, actorId.value, deviceId.value, clientEventId.value))
        true
    }

    private fun saveLocalTender(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        clientEventId: ClientUuid, digest: String, tender: String, change: String) {
        database.runInTransaction {
            val record = requireNotNull(getRecord(companyId, actorId, deviceId, clientEventId))
            require(record.payloadDigest == digest)
            require(java.math.BigDecimal(tender).signum() >= 0 && java.math.BigDecimal(change).signum() >= 0)
            val blob = payloadCipher.encryptScopedMetadata(companyId.value, actorId.value, deviceId.value,
                clientEventId.value, "local-cash:1:$digest", "$tender\n$change".toByteArray(StandardCharsets.UTF_8))
            database.openHelper.writableDatabase.execSQL(
                "INSERT OR IGNORE INTO outbox_local_cash (company_id, actor_id, device_id, client_event_id, payload_digest, encrypted_payload) VALUES (?, ?, ?, ?, ?, ?)",
                arrayOf<Any>(companyId.value, actorId.value, deviceId.value, clientEventId.value, digest, blob))
        }
    }

    override fun loadLocalTender(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid,
        clientEventId: ClientUuid, digest: String): Pair<String, String>? {
        return try {
            database.openHelper.readableDatabase.query(
                "SELECT encrypted_payload FROM outbox_local_cash WHERE company_id=? AND actor_id=? AND device_id=? AND client_event_id=? AND payload_digest=?",
                arrayOf(companyId.value, actorId.value, deviceId.value, clientEventId.value, digest)).use { cursor ->
                if (!cursor.moveToFirst()) return null
                val text = String(payloadCipher.decryptScopedMetadata(companyId.value, actorId.value, deviceId.value,
                    clientEventId.value, "local-cash:1:$digest", cursor.getBlob(0)), StandardCharsets.UTF_8).split('\n')
                require(text.size == 2)
                require(text.all { java.math.BigDecimal(it).signum() >= 0 })
                text[0] to text[1]
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun oldestHeldOnlineSale(
        companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid
    ): OutboxRecord? = database.runInTransaction<OutboxRecord?> {
        val id = database.outboxDao().oldestHeldOnlineSaleId(companyId.value, actorId.value, deviceId.value)
            ?: return@runInTransaction null
        checkNotNull(getRecord(companyId, actorId, deviceId, ClientUuid.parse(id)))
    }

    override fun confirmedInvoiceMappings(
        companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid, invoiceIds: List<String>
    ): List<ConfirmedSaleMapping> = if (invoiceIds.isEmpty()) emptyList() else {
        database.outboxDao().confirmedInvoiceMappings(companyId.value, actorId.value, deviceId.value, invoiceIds)
    }

    override fun getRecordsByScope(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid
    ): List<OutboxRecord> {
        return database.outboxDao().getRecordsByScope(
            companyId = companyId.value,
            actorId = actorId.value,
            deviceId = deviceId.value
        ).map { decryptRecord(it) }
    }

    override fun getRecordsByStatus(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        status: OutboxStatus
    ): List<OutboxRecord> {
        return database.outboxDao().getRecordsByScopeAndStatus(
            companyId = companyId.value,
            actorId = actorId.value,
            deviceId = deviceId.value,
            status = status.wireValue
        ).map { decryptRecord(it) }
    }

    override fun reconcileOfflineLease(lease: com.example.data.mobile.contract.v2.OfflineSaleLease,
        store: com.example.data.mobile.offline.OfflineLeaseStore, requestElapsed: Long): com.example.data.mobile.contract.v2.OfflineSaleLease =
        database.runInTransaction<com.example.data.mobile.contract.v2.OfflineSaleLease> {
            store.saveLease(lease, true, requestElapsed)
            val durable = requireNotNull(store.getLease(lease.companyId, lease.actorId, lease.deviceId))
            var confirmedCount = 0
            var confirmedTotal = BigDecimal.ZERO
            var after = ""
            do {
                val ids = database.openHelper.writableDatabase.query(
                    "SELECT e.client_event_id FROM outbox_events e INNER JOIN outbox_delivery_states s ON e.company_id=s.company_id AND e.client_event_id=s.client_event_id WHERE e.company_id=? AND e.actor_id=? AND e.device_id=? AND e.device_lease_id=? AND s.actor_id=e.actor_id AND s.device_id=e.device_id AND s.status='confirmed' AND e.client_event_id>? ORDER BY e.client_event_id LIMIT 100",
                    arrayOf(lease.companyId.value, lease.actorId.value, lease.deviceId.value, lease.leaseId.value, after)
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
                ids.forEach { id ->
                    val record = requireNotNull(getRecord(lease.companyId, lease.actorId, lease.deviceId, ClientUuid.parse(id)))
                    val event = OfflineSaleEventV2.fromStrictJson(StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8)))
                    confirmedCount = Math.addExact(confirmedCount, 1)
                    confirmedTotal = confirmedTotal.add(event.payment.amountSettled.value)
                }
                if (ids.isNotEmpty()) after = ids.last()
            } while (ids.size == 100)
            require(lease.postedSalesCount.toLong() == durable.postedSalesCount.toLong() + confirmedCount &&
                lease.postedTotalAmount.compareTo(durable.postedTotalAmount.add(confirmedTotal)) == 0) {
                "Server/local lease counters disagree; recover canonical acknowledgements online before reacquiring"
            }
            durable
        }

    private data class QueueCache(val revision: Long, val records: List<OutboxRecord>)
    private val queueCache = java.util.concurrent.ConcurrentHashMap<String, QueueCache>()

    override fun getOfflineQueueRecords(companyId: ServerUlid, actorId: ServerUlid, deviceId: ClientUuid): List<OutboxRecord> =
        database.runInTransaction<List<OutboxRecord>> {
            val db = database.openHelper.writableDatabase
            val args = arrayOf(companyId.value, actorId.value, deviceId.value)
            val revision = db.query("SELECT revision FROM offline_queue_revision WHERE company_id=? AND actor_id=? AND device_id=?", args)
                .use { if (it.moveToFirst()) it.getLong(0) else 0L }
            val key = args.joinToString(":")
            queueCache[key]?.takeIf { it.revision == revision }?.let { return@runInTransaction it.records }
            val records = ArrayList<OutboxRecord>()
            var after = ""
            do {
                val ids = db.query("SELECT e.client_event_id FROM outbox_events e INNER JOIN outbox_delivery_states s ON e.company_id=s.company_id AND e.client_event_id=s.client_event_id WHERE e.company_id=? AND e.actor_id=? AND e.device_id=? AND s.actor_id=e.actor_id AND s.device_id=e.device_id AND e.device_lease_id IS NOT NULL AND s.status!='confirmed' AND e.client_event_id>? ORDER BY e.client_event_id LIMIT 100", args + after).use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
                ids.forEach { id -> records.add(requireNotNull(getRecord(companyId, actorId, deviceId, ClientUuid.parse(id)))) }
                if (ids.isNotEmpty()) after = ids.last()
            } while (ids.size == 100)
            records.toList().also { queueCache[key] = QueueCache(revision, it) }
        }

    override fun captureLeaseSale(
        lease: com.example.data.mobile.contract.v2.OfflineSaleLease,
        event: OfflineSaleEventV2,
        validateScope: () -> Unit
    ): CaptureResult {
        leaseCaptureDepth.set((leaseCaptureDepth.get() ?: 0) + 1)
        try { return database.runInTransaction<CaptureResult> {
        validateScope()
        require(!database.outboxDao().isScopeLocked(event.companyId.value, event.actorId.value, event.deviceId.value)) {
            "Offline capture locked; live authorization recovery required"
        }
        require(!requireLeaseAuthorization || leaseAuthority?.invoke(lease, event) == true) { "No current durable offline lease authority" }
        require(event.companyId == lease.companyId && event.actorId == lease.actorId &&
            event.deviceId == lease.deviceId && event.deviceLeaseId == lease.leaseId)
        val existing = getRecord(event.companyId, event.actorId, event.deviceId, event.clientEventId)
        if (existing != null) {
            require(existing.event.deviceLeaseId != null) { "Client event UUID conflicts with an online sale profile" }
            val saved = OfflineSaleEventV2.fromStrictJson(StrictJsonParser.parseObject(String(existing.payloadBytes, StandardCharsets.UTF_8)))
            val duplicate = captureSaleV2(event.companyId, event.actorId, event.deviceId,
                lease.currencyMinorUnits, event.copy(capturedAt = saved.capturedAt, localReceiptNumber = saved.localReceiptNumber))
            validateScope()
            require(!requireLeaseAuthorization || leaseAuthority?.invoke(lease, event) == true) { "Offline lease authority changed during capture" }
            return@runInTransaction duplicate
        }
        // A disconnected restart cannot clear an unanswered online checkout.
        // Check inside the same transaction as numbering. A duplicate above
        // remains readable without spending any more of the lease.
        check(database.outboxDao().oldestHeldOnlineSaleId(
            lease.companyId.value, lease.actorId.value, lease.deviceId.value
        ) == null) { "Check the previous online payment before starting a new sale" }
        val (count, total) = getPendingOfflineSalesBudget(lease.companyId, lease.actorId, lease.deviceId, lease.leaseId)
        // Local immutable history includes confirmed and rejected cash. Sync never replenishes it.
        require(lease.postedSalesCount.toLong() + count + 1 <= lease.maxOfflineSalesCount) { "Offline sale count exhausted" }
        require(lease.postedTotalAmount.add(total).add(event.payment.amountSettled.value) <= lease.maxOfflineTotalAmount) { "Offline sale amount exhausted" }
        val numbered = event.copy(localReceiptNumber = "LOCAL-${lease.leaseId.value}-${count + 1}")
        val result = captureSaleV2(numbered.companyId, numbered.actorId, numbered.deviceId, lease.currencyMinorUnits, numbered)
        validateScope()
        require(!requireLeaseAuthorization || leaseAuthority?.invoke(lease, event) == true) { "Offline lease authority changed during capture" }
        result
        } } finally { leaseCaptureDepth.set((leaseCaptureDepth.get() ?: 0) - 1) }
    }

    override fun getPendingOfflineSalesBudget(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        deviceLeaseId: ClientUuid
    ): Pair<Int, BigDecimal> {
        return database.runInTransaction<Pair<Int, BigDecimal>> {
            var count = 0
            var total = BigDecimal.ZERO
            var after = ""
            do {
                val ids = database.openHelper.writableDatabase.query(
                    "SELECT client_event_id FROM outbox_events WHERE company_id=? AND actor_id=? AND device_id=? AND device_lease_id=? AND client_event_id>? ORDER BY client_event_id LIMIT 100",
                    arrayOf(companyId.value, actorId.value, deviceId.value, deviceLeaseId.value, after)
                ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
                ids.forEach { id ->
                    val record = requireNotNull(getRecord(companyId, actorId, deviceId, ClientUuid.parse(id)))
                    val event = OfflineSaleEventV2.fromStrictJson(StrictJsonParser.parseObject(String(record.payloadBytes, StandardCharsets.UTF_8)))
                    count = Math.addExact(count, 1)
                    total = total.add(event.payment.amountSettled.value)
                }
                if (ids.isNotEmpty()) after = ids.last()
            } while (ids.size == 100)
            count to total
        }
    }

    override fun saveHeldSaleDisplayMetadata(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: String,
        lines: List<HeldSaleLineDisplayMetadata>
    ) {
        if (lines.isEmpty()) return
        try {
            val plain = java.io.ByteArrayOutputStream().also { baos ->
                java.io.DataOutputStream(baos).use { dos ->
                    fun writeStr(value: String) {
                        val b = value.toByteArray(StandardCharsets.UTF_8)
                        dos.writeInt(b.size)
                        dos.write(b)
                    }
                    dos.writeInt(lines.size)
                    for (line in lines) {
                        writeStr(line.productId)
                        writeStr(line.productUnitId)
                        writeStr(line.nameAr)
                        writeStr(line.nameEn)
                        writeStr(line.unitAr)
                        writeStr(line.unitEn)
                    }
                }
            }.toByteArray()
            val encrypted = payloadCipher.encryptScopedMetadata(
                companyId = companyId.value,
                actorId = actorId.value,
                deviceId = deviceId.value,
                clientEventId = clientEventId.value,
                payloadDigest = payloadDigest,
                plaintext = plain
            )
            database.openHelper.writableDatabase.execSQL(
                """
                INSERT OR REPLACE INTO outbox_display_metadata
                    (company_id, client_event_id, actor_id, device_id, payload_digest, encrypted_payload)
                VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any>(
                    companyId.value,
                    clientEventId.value,
                    actorId.value,
                    deviceId.value,
                    payloadDigest,
                    encrypted
                )
            )
        } catch (_: Exception) {
            // Never compromise canonical outbox persistence if optional display hint encryption fails.
        }
    }

    override fun loadHeldSaleDisplayMetadata(
        companyId: ServerUlid,
        actorId: ServerUlid,
        deviceId: ClientUuid,
        clientEventId: ClientUuid,
        payloadDigest: String
    ): List<HeldSaleLineDisplayMetadata> {
        return try {
        val encrypted = database.openHelper.writableDatabase.query(
            """
            SELECT encrypted_payload
            FROM outbox_display_metadata
            WHERE company_id = ?
              AND client_event_id = ?
              AND actor_id = ?
              AND device_id = ?
              AND payload_digest = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(
                companyId.value,
                clientEventId.value,
                actorId.value,
                deviceId.value,
                payloadDigest
            )
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getBlob(0) else null
        } ?: return emptyList()

        val plain = payloadCipher.decryptScopedMetadata(
            companyId = companyId.value,
            actorId = actorId.value,
            deviceId = deviceId.value,
            clientEventId = clientEventId.value,
            payloadDigest = payloadDigest,
            encryptedPayload = encrypted
        )
        java.io.DataInputStream(java.io.ByteArrayInputStream(plain)).use { dis ->
            fun readStr(): String {
                val len = dis.readInt()
                require(len in 0..4096) { "Invalid display hint string length" }
                val bytes = ByteArray(len)
                dis.readFully(bytes)
                return String(bytes, StandardCharsets.UTF_8)
            }
            val count = dis.readInt()
            require(count in 0..500) { "Invalid display hint count" }
            val result = ArrayList<HeldSaleLineDisplayMetadata>(count)
            repeat(count) {
                result.add(
                    HeldSaleLineDisplayMetadata(
                        productId = readStr(),
                        productUnitId = readStr(),
                        nameAr = readStr(),
                        nameEn = readStr(),
                        unitAr = readStr(),
                        unitEn = readStr()
                    )
                )
            }
            require(dis.available() == 0) { "Trailing bytes in display metadata" }
            result
        }
    } catch (_: Exception) {
        emptyList()
    }
    }
}

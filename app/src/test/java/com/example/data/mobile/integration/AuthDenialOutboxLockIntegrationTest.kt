package com.example.data.mobile.integration

import com.example.data.mobile.outbox.testOutboxRepository
import android.content.Context
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.offline.InMemoryOfflineLeaseStore
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.RoomMerchantCommandStore
import com.example.data.mobile.client.MobileMerchantApiClient
import com.example.data.mobile.merchantread.MerchantReadClient
import com.example.ui.WorkspaceScope
import androidx.test.core.app.ApplicationProvider
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.outbox.CaptureResult
import com.example.data.mobile.outbox.OutboxDatabase
import com.example.data.mobile.outbox.OutboxRepository
import com.example.data.mobile.outbox.OutboxRepositoryImpl
import com.example.data.mobile.outbox.OutboxStatus
import com.example.data.mobile.outbox.OutboxTestFixtures
import com.example.data.mobile.outbox.QueueLockedException
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.SmallTraderReadClient
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.session.AuthDenialScope
import com.example.data.mobile.session.CoordinatorClock
import com.example.data.mobile.session.CoordinatorResult
import com.example.data.mobile.session.DefaultSecureStaffSessionStore
import com.example.data.mobile.session.DefaultStaffSessionCoordinator
import com.example.data.mobile.session.InstallationIdentityStore
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import com.example.data.mobile.session.LockReason
import com.example.data.mobile.session.SecureStaffSessionStore
import com.example.data.mobile.session.StaffAuthState
import com.example.data.mobile.session.StaffSessionRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * End-to-end integration tests verifying the runtime bridge between
 * [DefaultStaffSessionCoordinator] [com.example.data.mobile.session.AuthDenialListener]
 * and [OutboxRepository.lockQueueOnAuthDenied].
 *
 * Invariants verified:
 * 1. Accepted 401 from real readclient/coordinator invokes listener to lock persistent Room database
 *    even on an initially empty queue.
 * 2. Subsequent v2 capture into the locked scope atomically produces AUTH_BLOCKED without UI activation.
 * 3. Scope-mismatched foreign records remain untouched and PENDING.
 * 4. Logout preserves queue records and persisted scope locks intact without deletion.
 * 5. Subsequent successful login or read does NOT automatically unlock the outbox queue.
 * 6. Bridge callback storage failures surface typed locked UI state without token leakage.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AuthDenialOutboxLockIntegrationTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var dbFile: File
    private lateinit var database: OutboxDatabase
    private lateinit var outboxRepository: OutboxRepository
    private lateinit var bridge: OutboxAuthDenialBridge

    private lateinit var sessionFile: File
    private lateinit var identityFile: File
    private lateinit var installationStore: InstallationIdentityStore
    private lateinit var cryptoEngine: JvmAesGcmCryptoEngine
    private lateinit var sessionStore: DefaultSecureStaffSessionStore
    private lateinit var transport: MockIntegrationTransport
    private lateinit var readClient: SmallTraderReadClient
    private lateinit var testClock: TestIntegrationClock

    private val baseOrigin = "https://api.smalltrader.example"
    private val testPackageName = "com.aistudio.smalltrader.integration"
    private val testDeviceId = ClientUuid.parse("8e2b8bc6-f80c-4034-8c88-59368d1f2e10")
    private val testActorUlid = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67890")
    private val testCompanyUlid = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")

    private val foreignDeviceId = ClientUuid.parse("a0000000-0000-0000-0000-000000000099")
    private val foreignActorUlid = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67899")
    private val foreignCompanyUlid = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")

    private class TestIntegrationClock(
        var epochMs: Long = 1794312000000L,
        var isoUtc: String = "2026-11-10T12:00:00Z"
    ) : CoordinatorClock {
        override fun nowEpochMs(): Long = epochMs
        override fun nowIsoUtc(): String = isoUtc
    }

    private class MockIntegrationTransport : ReadClientTransport {
        var return401OnBootstrap: Boolean = false
        var return401OnProducts: Boolean = false
        var beforeProductDenial: () -> Unit = {}

        override fun execute(request: TransportRequest): TransportResponse {
            val path = request.path
            if (path.contains("/bootstrap") && return401OnBootstrap) {
                return TransportResponse(
                    statusCode = 401,
                    headers = mapOf("content-type" to "application/json"),
                    body = """{"error":{"code":"AUTH_INVALID_TOKEN","message":"Token expired or revoked"}}"""
                )
            }
            if (path.contains("/products") && return401OnProducts) {
                beforeProductDenial()
                return TransportResponse(
                    statusCode = 401,
                    headers = mapOf("content-type" to "application/json"),
                    body = """{"error":{"code":"AUTH_REVOKED","message":"Session revoked by administrator"}}"""
                )
            }
            if (path.contains("/bootstrap")) {
                val golden = File(OutboxTestFixtures.locateFixturesDir(), "golden-bootstrap.json").readText(Charsets.UTF_8)
                val obj = StrictJsonParser.parse(golden).asObject().properties.toMutableMap()
                obj["currency_minor_units"] = StrictJsonNumber("2", isInt = true)
                val body = CanonicalJsonSerializer.serialize(StrictJsonObject(obj))
                return TransportResponse(
                    statusCode = 200,
                    headers = mapOf("content-type" to "application/json"),
                    body = body
                )
            }
            if (path.contains("/products")) {
                val golden = File(OutboxTestFixtures.locateFixturesDir(), "golden-product-catalog.json").readText(Charsets.UTF_8)
                return TransportResponse(
                    statusCode = 200,
                    headers = mapOf("content-type" to "application/json"),
                    body = golden
                )
            }
            return TransportResponse(
                statusCode = 404,
                headers = mapOf("content-type" to "application/json"),
                body = """{"error":{"code":"NOT_FOUND","message":"Not Found"}}"""
            )
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "integration_test_${System.currentTimeMillis()}").apply { mkdirs() }
        dbFile = File(tempDir, "small_trader_outbox_integration.db")
        if (dbFile.exists()) dbFile.delete()

        // Real Room database built on disk file
        database = OutboxDatabase.buildDatabase(context, name = dbFile.absolutePath, allowMainThreadQueries = true)
        outboxRepository = testOutboxRepository(database)
        bridge = OutboxAuthDenialBridge(outboxRepository)

        sessionFile = File(tempDir, SecureStaffSessionStore.SESSION_FILE_NAME)
        identityFile = File(tempDir, InstallationIdentityStore.IDENTITY_FILE_NAME)
        installationStore = InstallationIdentityStore(identityFile)
        cryptoEngine = JvmAesGcmCryptoEngine()
        sessionStore = DefaultSecureStaffSessionStore(
            sessionFile = sessionFile,
            installationStore = installationStore,
            cryptoEngine = cryptoEngine,
            packageName = testPackageName
        )

        transport = MockIntegrationTransport()
        readClient = SmallTraderReadClient(transport = transport, baseOrigin = baseOrigin)
        testClock = TestIntegrationClock()
    }

    @After
    fun tearDown() {
        database.close()
        tempDir.deleteRecursively()
    }

    private fun createCoordinator(listener: com.example.data.mobile.session.AuthDenialListener? = bridge): DefaultStaffSessionCoordinator {
        return DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = sessionStore,
            authDenialListener = listener,
            clock = testClock
        )
    }

    private fun persistValidSession(
        token: String = "sanctum_token_integration_001",
        actorUlid: ServerUlid = testActorUlid,
        companyUlid: ServerUlid = testCompanyUlid,
        deviceId: ClientUuid = sessionStore.installationId
    ) {
        val record = StaffSessionRecord(
            token = token,
            actorUlid = actorUlid,
            deviceUuid = deviceId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = companyUlid,
            roleLabel = "cashier",
            actorName = "Ahmad Cashier",
            actorEmail = "ahmad@example.com",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)
    }

    @Test fun status401RevokesLocalExportAndRetainsPayment() = syncDenial(401)
    @Test fun submitTenantMismatchRevokesLocalExportAndRetainsPayment() =
        syncDenial(403, submit = true, tenantMismatch = true)
    @Test fun oldStatusDenialCannotInvalidateAnotherSignIn() = syncDenial(401, replace = true)
    @Test fun ordinarySaleRestrictionDoesNotRevokeTheSession() = syncDenial(403)
    @Test fun lostStatusDoesNotRevokeTheSession() = syncDenial(503)

    private fun syncDenial(
        status: Int, submit: Boolean = false, tenantMismatch: Boolean = false, replace: Boolean = false
    ) = runBlocking(Dispatchers.IO) {
        var invalidations = 0
        var notifications = 0
        var requests = 0
        persistValidSession()
        val coordinator = DefaultStaffSessionCoordinator(
            readClient = readClient, sessionStore = sessionStore, authDenialListener = bridge,
            clock = testClock, invalidateOfflineBootstrap = { invalidations++ }
        )
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        val scope = WorkspaceScope(coordinator, { coordinator }, ready, coordinator.currentGeneration)
        val device = ready.session.deviceUuid
        val event = OutboxTestFixtures.createSampleEventV2(
            companyId = testCompanyUlid, actorId = testActorUlid, deviceId = device,
            localReceiptNumber = "SYNC-001"
        )
        assertTrue(outboxRepository.captureSaleV2(
            companyId = testCompanyUlid, actorId = testActorUlid, deviceId = device,
            currencyMinorUnits = 2, event = event
        ) is CaptureResult.Created)
        val wire = scope.guardSaleRequests(object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                requests++
                assertTrue(request.path.contains("/offline-events"))
                if (submit && request.method == HttpMethod.GET) return TransportResponse(404, body = "{}")
                if (replace) {
                    persistValidSession(token = "replacement-credential")
                    assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
                }
                return TransportResponse(status, body = if (tenantMismatch)
                    """{"error":{"code":"FORBIDDEN_TENANT_MISMATCH","message":"Membership revoked"}}""" else "{}")
            }
        }, baseOrigin) { notifications++ }
        val gateway = com.example.data.mobile.sync.HttpSaleSyncGateway(wire, baseOrigin) { ready.session.token }
        val repository = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(transport, baseOrigin) { ready.session.token },
            testCompanyUlid, testActorUlid, device, authScopeProvider = scope,
            saleSyncGateway = gateway, outboxRepository = outboxRepository
        )
        try {
            repository.clock = { java.time.Instant.parse(ready.session.expiresAt).toEpochMilli() - 1 }
            assertTrue(repository.canExportDocument())
            repository.syncOfflineSales()
            val revoked = !replace && (status == 401 || tenantMismatch)
            assertEquals(if (submit) 2 else 1, requests)
            assertEquals(revoked, coordinator.authState is StaffAuthState.Locked)
            assertEquals(if (revoked) 1 else 0, notifications)
            assertEquals(notifications, invalidations)
            assertEquals(!revoked && !replace, repository.canExportDocument())
            if (replace) assertEquals("replacement-credential", (coordinator.authState as StaffAuthState.ReadReady).session.token)
            if (tenantMismatch) assertTrue((coordinator.authState as StaffAuthState.Locked).reason is LockReason.MembershipDenied)
            assertEquals(revoked, outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, device))
            val retained = outboxRepository.getRecord(testCompanyUlid, testActorUlid, device, event.clientEventId)!!
            assertEquals(event.computePayloadDigest().value, retained.payloadDigest)
            assertEquals(revoked, retained.status == OutboxStatus.AUTH_BLOCKED)
        } finally {
            repository.close()
        }
    }

    @Test fun documentExportExpiresAtTheBoundaryWithoutInvalidatingPendingWork() {
        persistValidSession()
        val coordinator = createCoordinator()
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        val scope = WorkspaceScope(coordinator, { coordinator }, ready, coordinator.currentGeneration)
        val device = ready.session.deviceUuid
        val event = OutboxTestFixtures.createSampleEventV2(
            companyId = testCompanyUlid, actorId = testActorUlid, deviceId = device,
            localReceiptNumber = "EXPORT-001"
        )
        runBlocking(Dispatchers.IO) {
            assertTrue(outboxRepository.captureSaleV2(
                companyId = testCompanyUlid, actorId = testActorUlid, deviceId = device,
                currencyMinorUnits = 2, event = event
            ) is CaptureResult.Created)
        }
        val repository = ProductionTraderRepository.forTesting(
            MobileMerchantApiClient(transport, baseOrigin) { ready.session.token },
            testCompanyUlid, testActorUlid, device, authScopeProvider = scope,
            outboxRepository = outboxRepository
        )
        try {
            repository.clock = testClock::nowEpochMs
            val vm = com.example.viewmodel.TraderViewModel(repository)
            // The real outbox keeps checkout locked during the initial held-sale lookup.
            val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
            while (vm.uiState.value.isSubmittingSale && System.nanoTime() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                Thread.sleep(5)
            }
            assertFalse(vm.uiState.value.isPaymentUnverifiedHold)
            assertFalse(vm.uiState.value.isSubmittingSale)
            vm.openInvoiceReceipt(com.example.model.InvoiceRecord(
                id = event.clientEventId.value, invoiceNumber = 1, timestamp = testClock.nowIsoUtc(),
                items = emptyList(), customerNote = "Pending", subtotalExact = java.math.BigDecimal.TEN,
                discountExact = java.math.BigDecimal.ZERO, netTotalExact = java.math.BigDecimal.TEN,
                cashReceivedExact = java.math.BigDecimal.TEN, changeReturnedExact = java.math.BigDecimal.ZERO,
                cashierNameAr = "أحمد", cashierNameEn = "Ahmad", localReceiptNumber = "EXPORT-001",
                outboxStatus = OutboxStatus.PENDING.wireValue
            ))
            val reviewed = vm.uiState.value
            assertEquals(com.example.model.TraderScreen.RECEIPT, reviewed.currentScreen)
            assertEquals("EXPORT-001", reviewed.activeReceipt?.localReceiptNumber)
            val expiry = java.time.Instant.parse(ready.session.expiresAt).toEpochMilli()
            testClock.epochMs = expiry - 1
            assertTrue(repository.canExportDocument())
            assertFalse("Pending receipts are read-only", vm.canExportDocument(reviewed, com.example.model.TraderScreen.RECEIPT))
            testClock.epochMs = expiry
            assertFalse(repository.canExportDocument())
            assertFalse("No export at expiry", vm.canExportDocument(reviewed, com.example.model.TraderScreen.RECEIPT))
            testClock.epochMs++
            assertFalse("No export after expiry", vm.canExportDocument(reviewed, com.example.model.TraderScreen.RECEIPT))
            assertTrue(coordinator.authState === ready)
            assertTrue(sessionFile.exists())
            runBlocking(Dispatchers.IO) {
                assertEquals(OutboxStatus.PENDING.wireValue, outboxRepository.getRecord(
                    testCompanyUlid, testActorUlid, device, event.clientEventId
                )?.deliveryState?.status)
            }
        } finally {
            repository.close()
        }
    }

    @Test fun initialSettingsDenialCannotPublishCachedWorkspace() = runBlocking(Dispatchers.IO) {
        persistValidSession()
        val coordinator = createCoordinator()
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        var locked = false
        var published = false
        val denied = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                assertTrue(request.path.endsWith("/settings/business"))
                return TransportResponse(401, body = "{}")
            }
        }
        com.example.ui.openWorkspaceRepository(
            context, coordinator, { coordinator }, ready, coordinator.currentGeneration,
            denied, baseOrigin, false, onDenied = { locked = true }
        ) { result ->
            published = true
            result.getOrNull()?.close()
        }
        assertTrue(locked)
        assertFalse(published)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
    }

    @Test fun products401LocksWorkspace() = merchantRead(route = "products")
    @Test fun customers401LocksWorkspace() = merchantRead(route = "customers")
    @Test fun purchases401LocksWorkspace() = merchantRead(route = "purchases")
    @Test fun customer403KeepsWorkspace() = merchantRead(route = "customers", readStatus = 403)

    @Test fun foreignAndUnauthenticatedFailuresCannotLockWorkspace() = runBlocking(Dispatchers.IO) {
        persistValidSession()
        val coordinator = createCoordinator()
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        val scope = WorkspaceScope(coordinator, { coordinator }, ready, coordinator.currentGeneration)
        val guarded = scope.guardMerchantRequests(object : ReadClientTransport {
            override fun execute(request: TransportRequest) = TransportResponse(401, body = "")
        }, baseOrigin, RoomMerchantCommandStore(database, cryptoEngine)) { error("Unexpected denial") }
        val request = TransportRequest(HttpMethod.GET, "/api/mobile/v1/companies/${testCompanyUlid.value}/products",
            baseOrigin, headers = mapOf("Authorization" to "Bearer ${ready.session.token}"))
        guarded.execute(request.copy(headers = emptyMap()))
        guarded.execute(request.copy(headers = mapOf("Authorization" to "Bearer obsolete")))
        guarded.execute(request.copy(path = "/api/mobile/v1/auth/logout"))
        guarded.execute(request.copy(baseOrigin = "https://other.example"))
        guarded.execute(request.copy(path = "/api/mobile/v1/companies/${foreignCompanyUlid.value}/products"))
        assertTrue(coordinator.authState === ready)
        assertNotNull(scope())
    }

    @Test fun loopbackRequiresOptInAndDenialMatchesOnlyTheConfiguredPort() = runBlocking(Dispatchers.IO) {
        persistValidSession()
        val coordinator = createCoordinator()
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        val scope = WorkspaceScope(coordinator, { coordinator }, ready, coordinator.currentGeneration)
        val commands = RoomMerchantCommandStore(database, cryptoEngine)
        val origin = "http://127.0.0.1:8080"
        val delegate = object : ReadClientTransport {
            override fun execute(request: TransportRequest) = TransportResponse(401, body = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            scope.guardMerchantRequests(delegate, "$origin/", commands) {}
        }
        var notifications = 0
        val guarded = scope.guardMerchantRequests(delegate, "$origin/", commands, allowHttpLoopback = true) {
            notifications++
        }
        val request = TransportRequest(HttpMethod.GET, "/api/mobile/v1/companies/${testCompanyUlid.value}/products",
            origin, headers = mapOf("Authorization" to "Bearer ${ready.session.token}"))
        guarded.execute(request.copy(baseOrigin = "http://127.0.0.1:8081"))
        assertTrue(coordinator.authState === ready)
        assertEquals(0, notifications)
        guarded.execute(request)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        assertEquals(1, notifications)
    }

    @Test fun overlappingStaffAndMerchant401DeliverOneDenial() = runBlocking(Dispatchers.IO) {
        persistValidSession()
        var locks = 0
        val coordinator = createCoordinator { scope ->
            locks++
            bridge.onAuthDenied(scope)
        }
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        val generation = coordinator.currentGeneration
        val scope = WorkspaceScope(coordinator, { coordinator }, ready, generation)
        val old = ready.copy(session = ready.session.copy(token = "obsolete-synthetic-token"))
        assertTrue(coordinator.denyMerchantRequest(generation, old) is CoordinatorResult.StaleOperation)
        var notifications = 0
        val guarded = scope.guardMerchantRequests(object : ReadClientTransport {
            override fun execute(request: TransportRequest) = TransportResponse(401, body = "")
        }, baseOrigin, RoomMerchantCommandStore(database, cryptoEngine)) { notifications++ }
        transport.return401OnProducts = true
        transport.beforeProductDenial = {
            MobileMerchantApiClient(guarded, baseOrigin) { ready.session.token }.getCustomers(testCompanyUlid)
        }
        assertTrue(coordinator.getProducts() is CoordinatorResult.StaleOperation)
        assertEquals(1, locks)
        assertEquals(1, notifications)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
    }

    @Test fun customerPost401PersistsUnknownAckBeforeTeardownWithoutReplay() = customerPost(baseOrigin)
    @Test fun trailingSlashPost401PreservesPendingCommand() = customerPost("$baseOrigin/")

    @Test fun customerPostTenantMismatchPersistsUnknownAckBeforeTeardownWithoutReplay() =
        customerPost(baseOrigin, TransportResponse(403, body = membershipError))

    private val membershipError =
        """{"error":{"code":"FORBIDDEN_TENANT_MISMATCH","message":"Membership revoked","details":{"requested_company_id":"${testCompanyUlid.value}"}}}"""

    private fun customerPost(
        baseOrigin: String, denial: TransportResponse = TransportResponse(401, body = "malformed")
    ) = runBlocking(Dispatchers.IO) {
        persistValidSession()
        val coordinator = createCoordinator()
        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        val scope = WorkspaceScope(coordinator, { coordinator }, ready, coordinator.currentGeneration)
        val commands = RoomMerchantCommandStore(database, cryptoEngine)
        val id = "a0000000-0000-0000-0000-000000000017"
        val key = "custcreate-$id"
        fun record(store: RoomMerchantCommandStore) = checkNotNull(store.findCommand(
            testCompanyUlid.value, testActorUlid.value, ready.session.deviceUuid.value, key
        ))
        var posts = 0
        var notifications = 0
        var digest = ""
        val delegate = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                assertEquals(this@AuthDenialOutboxLockIntegrationTest.baseOrigin, request.baseOrigin)
                if (request.path.endsWith("/settings/business")) return TransportResponse(200, body = "{}")
                assertEquals(HttpMethod.POST, request.method)
                assertTrue(request.path.endsWith("/customers"))
                assertEquals(key, request.headers["Idempotency-Key"])
                assertEquals(CommandStatus.SUBMITTED, record(commands).status)
                digest = record(commands).payloadDigest
                posts++
                return denial
            }
        }
        val guarded = scope.guardMerchantRequests(delegate, baseOrigin, commands) {
            notifications++
            assertEquals(CommandStatus.UNKNOWN_ACK, record(commands).status)
        }
        val repo = ProductionTraderRepository.fromReadReady(
            ready, outboxRepository, guarded, baseOrigin, commands, scope,
            offlineLeaseStore = InMemoryOfflineLeaseStore(), syncTransport = delegate
        )
        try {
            repeat(2) { assertTrue(repo.createCustomer("Test", "", "", id).isFailure) }
            assertEquals(1, posts)
            assertEquals(1, notifications)
            assertTrue(coordinator.authState is StaffAuthState.Locked)
            assertTrue(outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, ready.session.deviceUuid))
        } finally {
            repo.close()
        }
        database.close()
        database = OutboxDatabase.buildDatabase(context, name = dbFile.absolutePath, allowMainThreadQueries = true)
        val reopened = RoomMerchantCommandStore(database, cryptoEngine)
        val stored = record(reopened)
        assertEquals(CommandStatus.UNKNOWN_ACK, stored.status)
        assertEquals(digest, stored.payloadDigest)
        assertEquals(id, stored.commandId)
        assertTrue(String(reopened.decryptPayload(stored), Charsets.UTF_8).contains("Test"))
    }

    @Test fun settings401OnFirstLoad() = merchantRead(settingsStatus = 401)
    @Test fun invoice401AfterSettings() = merchantRead()
    @Test fun invoice403KeepsSession() = merchantRead(readStatus = 403)
    @Test fun settings403KeepsSession() = merchantRead(settingsStatus = 403)
    @Test fun delayedInvoice401PreservesReplacement() = merchantRead(replace = true)

    @Test fun trailingSlashInvoice401LocksWorkspace() = merchantRead(baseOrigin = "$baseOrigin/")
    @Test fun trailingSlashProducts401LocksWorkspace() = merchantRead(route = "products", baseOrigin = "$baseOrigin/")
    @Test fun trailingSlash503KeepsWorkspace() = merchantRead(readStatus = 503, baseOrigin = "$baseOrigin/")

    @Test fun customerTenantMismatchLocksWorkspaceAndRetainsPendingSale() = merchantRead(
        route = "customers", readStatus = 403, readBody = membershipError, expectMembershipDenial = true
    )
    @Test fun delayedCustomerTenantMismatchPreservesReplacement() = merchantRead(
        route = "customers", readStatus = 403, readBody = membershipError, replace = true
    )
    @Test fun customerActionForbiddenKeepsWorkspace() = merchantRead(
        route = "customers", readStatus = 403,
        readBody = """{"error":{"code":"FORBIDDEN","message":"Missing required permission"}}"""
    )
    @Test fun maskedTenantMismatchKeepsWorkspace() = merchantRead(
        route = "customers", readStatus = 404, readBody = membershipError
    )

    private fun merchantRead(
        settingsStatus: Int = 200, readStatus: Int = 401, replace: Boolean = false,
        route: String = "sales/invoices", baseOrigin: String = this.baseOrigin,
        readBody: String = "{}", expectMembershipDenial: Boolean = false
    ) =
        runBlocking(Dispatchers.IO) {
            var invalidations = 0
            val coordinator = DefaultStaffSessionCoordinator(
                readClient = readClient, sessionStore = sessionStore, authDenialListener = bridge,
                clock = testClock, invalidateOfflineBootstrap = { invalidations++ }
            )
            persistValidSession()
            assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
            val ready = coordinator.authState as StaffAuthState.ReadReady
            val device = ready.session.deviceUuid
            val scope = WorkspaceScope(coordinator, { coordinator }, ready, coordinator.currentGeneration)
            val event = OutboxTestFixtures.createSampleEventV2(
                companyId = testCompanyUlid, actorId = testActorUlid, deviceId = device,
                localReceiptNumber = "MERCHANT-001"
            )
            assertTrue(outboxRepository.captureSaleV2(
                companyId = testCompanyUlid, actorId = testActorUlid, deviceId = device,
                currencyMinorUnits = 2, event = event
            ) is CaptureResult.Created)
            var notifications = 0
            val guarded = scope.guardMerchantRequests(object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    if (request.path.endsWith("/settings/business")) {
                        return TransportResponse(settingsStatus, body = """{"default_currency_minor_units":2}""")
                    }
                    assertTrue(request.path.endsWith("/$route"))
                    assertEquals(this@AuthDenialOutboxLockIntegrationTest.baseOrigin, request.baseOrigin)
                    if (replace) {
                        persistValidSession(token = "synthetic-replacement")
                        assertTrue(coordinator.restoreSession() is CoordinatorResult.Success)
                    }
                    return TransportResponse(readStatus, body = readBody)
                }
            }, baseOrigin, RoomMerchantCommandStore(database, cryptoEngine)) { notifications++ }
            val settings = MobileMerchantApiClient(guarded, baseOrigin) { ready.session.token }
                .getBusinessSettings(testCompanyUlid)
            assertEquals(settingsStatus == 200, settings.isSuccess)
            if (settings.isSuccess) {
                val api = MobileMerchantApiClient(guarded, baseOrigin) { ready.session.token }
                when (route) {
                    "products" -> api.getProducts(testCompanyUlid)
                    "customers" -> api.getCustomers(testCompanyUlid)
                    "purchases" -> api.getPurchases(testCompanyUlid)
                    else -> MerchantReadClient(guarded, baseOrigin).getSalesInvoices(testCompanyUlid, token = ready.session.token)
                }
            }
            val denied = expectMembershipDenial ||
                (!replace && (settingsStatus == 401 || settingsStatus == 200 && readStatus == 401))
            assertEquals(denied, coordinator.authState is StaffAuthState.Locked)
            if (denied) {
                val reason = (coordinator.authState as StaffAuthState.Locked).reason
                assertTrue(if (expectMembershipDenial) reason is LockReason.MembershipDenied else reason is LockReason.AuthDenied)
            } else if (!replace) {
                assertTrue(coordinator.authState === ready)
            }
            assertEquals(if (denied) 1 else 0, notifications)
            assertEquals(notifications, invalidations)
            assertEquals(denied, outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, device))
            if (replace) assertTrue((coordinator.authState as StaffAuthState.ReadReady).session.token == "synthetic-replacement")
            if (denied) assertFalse(scope.permitsCapture(testCompanyUlid, testActorUlid, device))
            val record = outboxRepository.getRecord(testCompanyUlid, testActorUlid, device, event.clientEventId)!!
            assertEquals(event.computePayloadDigest().value, record.event.payloadDigest)
            assertEquals((if (denied) OutboxStatus.AUTH_BLOCKED else OutboxStatus.PENDING).wireValue,
                record.deliveryState.status)
        }

    @Test
    fun testAccepted401CompositionThroughListenerLocksEmptyRoomQueueThenV2CaptureProducesAuthBlocked() = runBlocking(Dispatchers.IO) {
        val coordinator = createCoordinator(bridge)
        val deviceId = coordinator.installationId

        // 1. Initial State: Queue is EMPTY on disk
        val initialBatch = database.outboxDao().findClaimCandidateIds(
            companyId = testCompanyUlid.value,
            actorId = testActorUlid.value,
            deviceId = deviceId.value,
            nowMillis = testClock.epochMs,
            limit = 10
        )
        assertTrue("Queue must start completely empty", initialBatch.isEmpty())
        assertFalse("Scope must not be locked initially", outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, deviceId))

        // Also insert a foreign scope record into the database to verify tenant isolation
        val foreignEvent = OutboxTestFixtures.createSampleEventV2(
            companyId = foreignCompanyUlid,
            actorId = foreignActorUlid,
            deviceId = foreignDeviceId,
            localReceiptNumber = "FOREIGN-REC-001"
        )
        val foreignResult = outboxRepository.captureSaleV2(
            companyId = foreignCompanyUlid,
            actorId = foreignActorUlid,
            deviceId = foreignDeviceId,
            currencyMinorUnits = 2,
            event = foreignEvent
        )
        assertTrue("Foreign capture must succeed", foreignResult is CaptureResult.Created)
        val foreignRecordBefore = outboxRepository.getRecord(foreignCompanyUlid, foreignActorUlid, foreignDeviceId, foreignEvent.clientEventId)
        assertNotNull("Foreign record must exist", foreignRecordBefore)
        assertEquals("Foreign record must be PENDING", OutboxStatus.PENDING.wireValue, foreignRecordBefore!!.deliveryState.status)

        // 2. Setup active session and trigger accepted 401 via real coordinator
        persistValidSession(deviceId = deviceId)
        transport.return401OnBootstrap = true

        // restoreSession encounters 401 on bootstrap token revalidation
        val restoreResult = coordinator.restoreSession()

        // Verify coordinator transitioned into Locked state
        val authState = coordinator.authState
        assertTrue("Coordinator must transition to Locked", authState is StaffAuthState.Locked)
        val lockReason = (authState as StaffAuthState.Locked).reason
        assertTrue("Lock reason must be AuthDenied", lockReason is LockReason.AuthDenied)

        // 3. Verify Room disk scope lock persisted even on EMPTY queue
        val isLocked = outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, deviceId)
        assertTrue("Queue scope must be locked in Room disk storage even with 0 prior events", isLocked)

        // 4. Scope-mismatched foreign records must remain untouched
        val foreignRecordAfter = outboxRepository.getRecord(foreignCompanyUlid, foreignActorUlid, foreignDeviceId, foreignEvent.clientEventId)
        assertNotNull(foreignRecordAfter)
        assertEquals("Foreign record must remain PENDING", OutboxStatus.PENDING.wireValue, foreignRecordAfter!!.deliveryState.status)
        assertFalse("Foreign scope must NOT be locked", outboxRepository.isQueueLocked(foreignCompanyUlid, foreignActorUlid, foreignDeviceId))

        // 5. Subsequent v2 capture into this locked scope produces AUTH_BLOCKED
        val v2Event = OutboxTestFixtures.createSampleEventV2(
            companyId = testCompanyUlid,
            actorId = testActorUlid,
            deviceId = deviceId,
            localReceiptNumber = "LOCKED-SCOPE-REC-001"
        )
        val captureResult = outboxRepository.captureSaleV2(
            companyId = testCompanyUlid,
            actorId = testActorUlid,
            deviceId = deviceId,
            currencyMinorUnits = 2,
            event = v2Event
        )
        assertTrue("Capture result must be Created", captureResult is CaptureResult.Created)
        val createdRecord = (captureResult as CaptureResult.Created).record
        assertEquals(
            "Event captured in locked scope must immediately be AUTH_BLOCKED",
            OutboxStatus.AUTH_BLOCKED.wireValue,
            createdRecord.deliveryState.status
        )
        assertEquals(
            "Payload bytes must be preserved intact",
            v2Event.computePayloadDigest().value,
            createdRecord.event.payloadDigest
        )

        // Attempting to claim batch throws QueueLockedException
        assertThrows(QueueLockedException::class.java) {
            outboxRepository.claimNextBatch(
                companyId = testCompanyUlid,
                actorId = testActorUlid,
                deviceId = deviceId,
                batchSize = 10,
                leaseDurationMillis = 60_000L
            )
        }

        // 6. Logout preserves queues and scope locks
        coordinator.logout()
        assertTrue("Queue scope must REMAIN locked after logout", outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, deviceId))
        val persistedEvent = outboxRepository.getRecord(testCompanyUlid, testActorUlid, deviceId, v2Event.clientEventId)
        assertNotNull("Outbox event must NOT be deleted by logout", persistedEvent)
        assertEquals(OutboxStatus.AUTH_BLOCKED.wireValue, persistedEvent!!.deliveryState.status)

        // 7. Subsequent successful read/bootstrap does NOT automatically unlock the queue
        transport.return401OnBootstrap = false
        transport.return401OnProducts = false
        persistValidSession(token = "new_sanctum_token_after_relogin", deviceId = deviceId)
        val newCoordinator = createCoordinator(bridge)
        val newRestoreResult = newCoordinator.restoreSession()
        assertTrue("New session restore succeeds", newRestoreResult is CoordinatorResult.Success)

        // Invariant: NEVER autounlock on login/read success
        assertTrue(
            "Subsequent login/read success MUST NOT unlock the outbox queue; remains locked until reviewed reauth resolution",
            outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, deviceId)
        )
    }

    @Test
    fun testCallbackFailureSurfacesTypedLockedBehaviorWithoutLeakingTokens() = runBlocking(Dispatchers.IO) {
        val initialCoord = createCoordinator(bridge)
        val deviceId = initialCoord.installationId
        persistValidSession(deviceId = deviceId)
        transport.return401OnProducts = true

        val failingBridge = OutboxAuthDenialBridge {
            throw android.database.sqlite.SQLiteDiskIOException("private-provider-secret")
        }

        val failingCoordinator = DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = sessionStore,
            authDenialListener = failingBridge,
            clock = testClock
        )

        // First restore valid session
        transport.return401OnBootstrap = false
        val restoreResult = failingCoordinator.restoreSession()
        assertTrue("Initial restore succeeds", restoreResult is CoordinatorResult.Success)

        // Now trigger product fetch returning 401
        val productsResult = failingCoordinator.getProducts()

        assertTrue(productsResult is CoordinatorResult.Error)
        assertFalse(productsResult.toString().contains("private-provider-secret"))

        // Coordinator catches listener exception and transitions authState to Locked
        assertTrue("Coordinator must be Locked", failingCoordinator.authState is StaffAuthState.Locked)
        val reason = (failingCoordinator.authState as StaffAuthState.Locked).reason
        assertTrue("Lock reason must be AuthDenied", reason is LockReason.AuthDenied)

        // Verification: No plaintext credentials or secrets leaked
        assertFalse(
            "Session file must not contain raw plaintext token",
            sessionFile.readText(Charsets.ISO_8859_1).contains("sanctum_token_integration_001")
        )
    }
    @Test
    fun testMainThreadMisuseRejectsBeforeRepositoryInitialization() {
        assertEquals(android.os.Looper.getMainLooper(), android.os.Looper.myLooper())
        var opened = false
        val lazyBridge = OutboxAuthDenialBridge {
            opened = true
            outboxRepository
        }
        assertThrows(IllegalStateException::class.java) {
            lazyBridge.onAuthDenied(AuthDenialScope(testCompanyUlid, testActorUlid, testDeviceId, testClock.isoUtc))
        }
        assertFalse(opened)
        assertFalse(outboxRepository.isQueueLocked(testCompanyUlid, testActorUlid, testDeviceId))
    }

}

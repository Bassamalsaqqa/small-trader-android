package com.example.data.mobile.session

import android.content.Context
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.contract.StrictJsonObject
import com.example.data.mobile.contract.StrictJsonNumber
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.ActorProfile
import com.example.data.mobile.readclient.AuthChallengeResponse
import com.example.data.mobile.readclient.CompanyMembership
import com.example.data.mobile.readclient.CustomerDirectoryResponse
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.PaginationQuery
import com.example.data.mobile.readclient.ProductCatalogResponse
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.SmallTraderReadClient
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class StaffSessionCoordinatorTest {

    private lateinit var tempDir: File
    private lateinit var sessionFile: File
    private lateinit var identityFile: File
    private lateinit var installationStore: InstallationIdentityStore
    private lateinit var cryptoEngine: JvmAesGcmCryptoEngine
    private lateinit var sessionStore: DefaultSecureStaffSessionStore
    private lateinit var transport: RoutingMockTransport
    private lateinit var readClient: SmallTraderReadClient
    private lateinit var testClock: TestCoordinatorClock
    private lateinit var denialCapture: AuthDenialCapture
    private lateinit var coordinator: DefaultStaffSessionCoordinator

    private val baseOrigin = "https://api.smalltrader.example"
    private val appVersion = "1.0.0-test"
    private val testPackageName = "com.aistudio.smalltrader.psdukx"

    private val testDeviceId = ClientUuid.parse("8e2b8bc6-f80c-4034-8c88-59368d1f2e10")
    private val testChallengeId = ClientUuid.parse("a1b2c3d4-e5f6-4a5b-8c9d-0e1f2a3b4c5d")
    private val testNonce = "9f834928abceef761234509876abcdef1234567890abcdef1234567890abcdef"
    private val testToken = "sanctum_1092837465_mobile_token_982347109238471092384710"
    private val testActorUlid = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67890")
    private val testCompanyUlid = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789A")
    private val testSecondCompanyUlid = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789B")

    private fun locateFixturesDir(): File {
        val base = System.getProperty("user.dir") ?: "."
        val root = generateSequence(File(base)) { it.parentFile }
            .firstOrNull { File(it, "docs/integration/mobile-v1/fixtures").exists() }
            ?: error("Could not locate docs/integration/mobile-v1/fixtures from $base")
        return File(root, "docs/integration/mobile-v1/fixtures")
    }

    private val fixturesDir by lazy { locateFixturesDir() }

    private class TestCoordinatorClock(
        var epochMs: Long = 1794312000000L, // 2026-11-10T12:00:00Z (before golden challenge expires at 12:05:00Z)
        var isoUtc: String = "2026-11-10T12:00:00Z"
    ) : CoordinatorClock {
        override fun nowEpochMs(): Long = epochMs
        override fun nowIsoUtc(): String = isoUtc
    }

    private class AuthDenialCapture : AuthDenialListener {
        val scopes = mutableListOf<AuthDenialScope>()
        override fun onAuthDenied(scope: AuthDenialScope) {
            scopes.add(scope)
        }
    }

    private class RoutingMockTransport : ReadClientTransport {
        val handlers = mutableMapOf<Pair<HttpMethod, String>, (TransportRequest) -> TransportResponse>()
        var globalInterceptor: ((TransportRequest) -> TransportResponse?)? = null
        val requestsReceived = mutableListOf<TransportRequest>()

        override fun execute(request: TransportRequest): TransportResponse {
            requestsReceived.add(request)
            globalInterceptor?.invoke(request)?.let { return it }

            val handler = handlers[Pair(request.method, request.path)]
                ?: return TransportResponse(statusCode = 404, body = """{"error":{"code":"NOT_FOUND","message":"Path not mapped in mock"}}""")
            return handler(request)
        }
    }

    @Before
    fun setUp() {
        tempDir = File.createTempFile("coordinator_test_", "_dir")
        tempDir.delete()
        tempDir.mkdirs()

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

        transport = RoutingMockTransport()
        readClient = SmallTraderReadClient(transport, baseOrigin)
        testClock = TestCoordinatorClock()
        denialCapture = AuthDenialCapture()

        coordinator = DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = sessionStore,
            authDenialListener = denialCapture,
            clock = testClock
        )

        setupDefaultGoldenRoutes()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun loadBootstrapJson(minorUnits: Int = 2): String {
        val raw = File(fixturesDir, "golden-bootstrap.json").readText(Charsets.UTF_8)
        val obj = StrictJsonParser.parse(raw).asObject().properties.toMutableMap()
        obj["currency_minor_units"] = StrictJsonNumber(minorUnits.toString(), isInt = true)
        return CanonicalJsonSerializer.serialize(StrictJsonObject(obj))
    }

    private fun setupDefaultGoldenRoutes() {
        // Challenge route
        val challengeJson = File(fixturesDir, "golden-auth-challenge.json").readText(Charsets.UTF_8)
        val challengeRes = StrictJsonParser.parse(challengeJson).asObject().require("response")
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/challenge")] = {
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(challengeRes))
        }

        // Login route
        val loginJson = File(fixturesDir, "golden-auth-login.json").readText(Charsets.UTF_8)
        val loginRes = StrictJsonParser.parse(loginJson).asObject().require("response")
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = {
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(loginRes))
        }

        // Logout route
        val logoutJson = File(fixturesDir, "golden-auth-logout.json").readText(Charsets.UTF_8)
        val logoutRes = StrictJsonParser.parse(logoutJson).asObject().require("response")
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/logout")] = {
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(logoutRes))
        }

        // Bootstrap route
        val bootstrapJson = loadBootstrapJson()
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = bootstrapJson)
        }

        // Product catalog route
        val productJson = File(fixturesDir, "golden-product-catalog.json").readText(Charsets.UTF_8)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            TransportResponse(statusCode = 200, body = productJson)
        }

        // Customer directory route
        val customerJson = File(fixturesDir, "golden-customer-directory.json").readText(Charsets.UTF_8)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/customers")] = {
            TransportResponse(statusCode = 200, body = customerJson)
        }
    }

    @Test
    fun testHappyLoginChallengeAndAutoBootstrapSingleCompany() {
        // Initial state is LoggedOut
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)

        // 1. Request challenge
        val challengeRes = coordinator.requestChallenge(appVersion, rememberSession = true)
        assertTrue(challengeRes is CoordinatorResult.Success)
        val challenge = (challengeRes as CoordinatorResult.Success).value
        assertEquals(testChallengeId, challenge.challengeId)
        assertTrue(coordinator.authState is StaffAuthState.ChallengeActive)

        // 2. Submit credentials (golden-auth-login has exactly 1 company)
        val loginRes = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.Success)

        // Single company auto-bootstrapped into ReadReady
        val authState = coordinator.authState
        assertTrue(authState is StaffAuthState.ReadReady)
        val readReady = authState as StaffAuthState.ReadReady
        assertEquals(testActorUlid, readReady.session.actorUlid)
        assertEquals(testCompanyUlid, readReady.session.selectedCompanyId)
        assertEquals("cashier", readReady.session.roleLabel)

        // Proves encrypted session file was saved to disk
        assertTrue(sessionStore.hasSessionFile())
        val readDisk = sessionStore.readSession(SessionReadScope(expectedDeviceUuid = coordinator.installationId), nowEpochMs = testClock.nowEpochMs())
        assertTrue(readDisk is SessionReadResult.Success)
        val diskRecord = (readDisk as SessionReadResult.Success).session
        assertEquals(testActorUlid, diskRecord.actorUlid)
        assertEquals(testCompanyUlid, diskRecord.selectedCompanyId)
    }

    @Test
    fun newOptInAttemptClearsPriorIdentityEvenWhenChallengeFails() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        assertTrue(coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01") is CoordinatorResult.Success)
        assertTrue(sessionStore.hasSessionFile())
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/challenge")] = {
            assertFalse("Old token must be removed before network challenge", sessionStore.hasSessionFile())
            TransportResponse(statusCode = 503, body = "{}")
        }
        val next = DefaultStaffSessionCoordinator(readClient, sessionStore, denialCapture, testClock)
        assertFalse(next.requestChallenge(appVersion, rememberSession = true) is CoordinatorResult.Success)
        val cold = DefaultStaffSessionCoordinator(readClient, sessionStore, denialCapture, testClock)
        cold.restoreSession()
        assertEquals(StaffAuthState.LoggedOut, cold.authState)
        assertEquals(coordinator.installationId, cold.installationId)
    }

    @Test
    fun optingOutAfterRememberedLoginRemovesOldTokenBeforeChallengeAndStaysSessionOnly() {
        fun coldStart() = DefaultStaffSessionCoordinator(readClient, sessionStore, denialCapture, testClock)
        coordinator.requestChallenge(appVersion, rememberSession = true)
        assertTrue(coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01") is CoordinatorResult.Success)
        val remembered = coldStart()
        remembered.restoreSession()
        assertTrue(remembered.authState is StaffAuthState.ReadReady)

        val nextLogin = coldStart()
        assertTrue(nextLogin.requestChallenge(appVersion, rememberSession = false) is CoordinatorResult.Success)
        assertFalse(sessionStore.hasSessionFile())
        assertTrue(nextLogin.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01") is CoordinatorResult.Success)
        assertTrue(nextLogin.authState is StaffAuthState.ReadReady)
        assertFalse(sessionStore.hasSessionFile())
        val restarted = coldStart()
        restarted.restoreSession()
        assertEquals(StaffAuthState.LoggedOut, restarted.authState)
        assertEquals(nextLogin.installationId, restarted.installationId)
    }

    @Test
    fun optingOutClearsPreviousSavedTokenEvenIfChallengeOrLoginFails() {
        fun coldStart() = DefaultStaffSessionCoordinator(readClient, sessionStore, denialCapture, testClock)
        coordinator.requestChallenge(appVersion, rememberSession = true)
        assertTrue(coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01") is CoordinatorResult.Success)
        assertTrue(sessionStore.hasSessionFile())

        // Next login attempts to opt out (rememberSession = false), but challenge fails over network
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/challenge")] = {
            TransportResponse(statusCode = 503, body = """{"error":{"code":"SERVICE_UNAVAILABLE","message":"Backend down"}}""")
        }
        val failingCoordinator = coldStart()
        val challengeResult = failingCoordinator.requestChallenge(appVersion, rememberSession = false)
        assertTrue("Challenge should fail due to 503", challengeResult is CoordinatorResult.Error)
        // Prior saved token must ALREADY be purged BEFORE network challenge was dispatched
        assertFalse("Prior session token must be cleared even if challenge fails", sessionStore.hasSessionFile())
        val restarted = coldStart()
        restarted.restoreSession()
        assertEquals(StaffAuthState.LoggedOut, restarted.authState)
        assertEquals(coordinator.installationId, restarted.installationId)
    }

    @Test
    fun optingOutClearsPreviousSavedTokenEvenIfCredentialsFail() {
        fun coldStart() = DefaultStaffSessionCoordinator(readClient, sessionStore, denialCapture, testClock)
        coordinator.requestChallenge(appVersion, rememberSession = true)
        assertTrue(coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01") is CoordinatorResult.Success)
        assertTrue(sessionStore.hasSessionFile())

        // Next login attempts to opt out (rememberSession = false), challenge succeeds but credentials return 401
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = {
            TransportResponse(statusCode = 401, body = """{"error":{"code":"AUTH_FAILED","message":"Invalid credentials"}}""")
        }
        val optOutCoordinator = coldStart()
        val challengeResult = optOutCoordinator.requestChallenge(appVersion, rememberSession = false)
        assertTrue(challengeResult is CoordinatorResult.Success)
        assertFalse("Prior session token must be cleared before login attempt", sessionStore.hasSessionFile())

        val loginResult = optOutCoordinator.login("cashier@smalltrader.example", "WrongPassword", "Tablet-POS-01")
        assertTrue(loginResult is CoordinatorResult.AuthDenied)
        assertFalse(sessionStore.hasSessionFile())

        val restarted = coldStart()
        restarted.restoreSession()
        assertEquals(StaffAuthState.LoggedOut, restarted.authState)
        assertEquals(coordinator.installationId, restarted.installationId)
    }

    @Test
    fun mfaRetryPreservesRememberedPreferenceAndPersistsAfterSuccess() {
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = { req ->
            val obj = StrictJsonParser.parse(req.body!!).asObject()
            val mfa = obj["mfa_code"]
            if (mfa is com.example.data.mobile.contract.StrictJsonNull || mfa == null) {
                TransportResponse(statusCode = 200, body = """{"status":"MFA_REQUIRED","retry":"fresh_challenge"}""")
            } else {
                val loginJson = File(fixturesDir, "golden-auth-login.json").readText(Charsets.UTF_8)
                val loginRes = StrictJsonParser.parse(loginJson).asObject().require("response")
                TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(loginRes))
            }
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)
        val initialLogin = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Tablet-POS-01"
        )
        assertTrue(initialLogin is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.MfaRequired)
        assertFalse("Session not persisted while MFA is pending", sessionStore.hasSessionFile())

        val mfaRetry = coordinator.retryLoginWithMfa(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Tablet-POS-01",
            mfaCode = "123456"
        )
        assertTrue(mfaRetry is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertTrue("Session must be persisted after MFA success when rememberSession was true", sessionStore.hasSessionFile())
    }

    @Test
    fun companySwitchPreservesSessionOnlyWhenNotRemembered() {
        val secondBootstrapJson = loadBootstrapJson()
            .replace(testCompanyUlid.value, testSecondCompanyUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = secondBootstrapJson)
        }

        coordinator.requestChallenge(appVersion, rememberSession = false)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Tablet-POS-01"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertFalse(sessionStore.hasSessionFile())

        val switchRes = coordinator.switchCompany(testSecondCompanyUlid)
        assertTrue(switchRes is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertFalse("Session-only login must remain session-only across company switch", sessionStore.hasSessionFile())
    }

    @Test
    fun testLoginChallengeAndFreshMfaSequence() {
        // Mock login returning MFA_REQUIRED on first attempt
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = { req ->
            val obj = StrictJsonParser.parse(req.body!!).asObject()
            val mfa = obj["mfa_code"]
            if (mfa is com.example.data.mobile.contract.StrictJsonNull || mfa == null) {
                TransportResponse(statusCode = 200, body = """{"status":"MFA_REQUIRED","retry":"fresh_challenge"}""")
            } else {
                val loginJson = File(fixturesDir, "golden-auth-login.json").readText(Charsets.UTF_8)
                val loginRes = StrictJsonParser.parse(loginJson).asObject().require("response")
                TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(loginRes))
            }
        }

        coordinator.requestChallenge(appVersion)
        val initialLogin = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(initialLogin is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.MfaRequired)

        // Frozen rev2: Initial challenge was consumed; attempting to login again without fresh challenge fails
        val retryWithoutChallenge = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8",
            mfaCode = "123456"
        )
        assertTrue(retryWithoutChallenge is CoordinatorResult.Error)
        assertEquals("No active challenge found. Request challenge first.", (retryWithoutChallenge as CoordinatorResult.Error).message)

        // Retry via retryLoginWithMfa (which acquires fresh challenge automatically)
        val mfaRetry = coordinator.retryLoginWithMfa(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8",
            mfaCode = "123456"
        )
        assertTrue(mfaRetry is CoordinatorResult.Success)
        assertFalse(sessionStore.hasSessionFile())
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
    }

    @Test
    fun testLoginRejectsMutualExclusionOfMfaAndRecoveryCode() {
        coordinator.requestChallenge(appVersion)
        try {
            coordinator.login(
                email = "cashier@smalltrader.example",
                password = "CorrectHorseBatteryStaple123!",
                deviceName = "Samsung Galaxy Tab A8",
                mfaCode = "123456",
                recoveryCode = "ABCDEFGH-12345678"
            )
            fail("Expected IllegalArgumentException for mutually exclusive MFA and recovery code")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("mutually exclusive"))
        }

        // retryLoginWithMfa also enforces mutual exclusion
        try {
            coordinator.retryLoginWithMfa(
                email = "cashier@smalltrader.example",
                password = "CorrectHorseBatteryStaple123!",
                deviceName = "Samsung Galaxy Tab A8",
                mfaCode = "123456",
                recoveryCode = "ABCDEFGH-12345678"
            )
            fail("Expected IllegalArgumentException for mutually exclusive MFA and recovery code")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("mutually exclusive"))
        }
    }

    @Test
    fun testMultipleCompanySelectionWorkflow() {
        // Return login response with TWO companies
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = {
            val res = mapOf(
                "token" to testToken,
                "token_type" to "Bearer",
                "expires_at" to "2026-11-17T12:00:00Z",
                "actor" to mapOf(
                    "id" to testActorUlid.value,
                    "name" to "Ahmad Cashier",
                    "email" to "cashier@smalltrader.example",
                    "role" to "cashier",
                    "password_epoch" to "epoch-20261101-v1"
                ),
                "companies" to listOf(
                    mapOf(
                        "id" to testCompanyUlid.value,
                        "name" to "Al-Amal Retail Company",
                        "base_currency" to "ILS",
                        "is_default" to true
                    ),
                    mapOf(
                        "id" to testSecondCompanyUlid.value,
                        "name" to "Al-Amal Wholesale Company",
                        "base_currency" to "ILS",
                        "is_default" to false
                    )
                )
            )
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(res))
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)
        val loginRes = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.Success)

        // Multiple companies -> CompanySelectionRequired
        assertTrue(coordinator.authState is StaffAuthState.CompanySelectionRequired)
        val selectionState = coordinator.authState as StaffAuthState.CompanySelectionRequired
        assertEquals(2, selectionState.availableCompanies.size)

        // Session is NOT yet saved to disk before company selection
        assertFalse(sessionStore.hasSessionFile())

        // Selecting unlisted company ID is rejected
        val foreignCompanyId = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789Z")
        val invalidSelect = coordinator.selectCompany(foreignCompanyId)
        assertTrue(invalidSelect is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.CompanySelectionRequired)

        // A temporary bootstrap failure must leave the same membership picker retryable.
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 503, body = """{"error":{"code":"SERVICE_UNAVAILABLE","message":"Backend down"}}""")
        }
        val failed = coordinator.selectCompany(testSecondCompanyUlid)
        assertTrue(failed is CoordinatorResult.Error)
        assertEquals(AuthenticationFailure.SERVER, (failed as CoordinatorResult.Error).category)
        assertEquals(selectionState, coordinator.authState)
        assertFalse(sessionStore.hasSessionFile())
        assertTrue(coordinator.selectCompany(foreignCompanyId) is CoordinatorResult.Error)

        // Select second company
        val secondBootstrapJson = loadBootstrapJson()
            .replace(testCompanyUlid.value, testSecondCompanyUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = secondBootstrapJson)
        }

        val selectRes = coordinator.selectCompany(testSecondCompanyUlid)
        assertTrue(selectRes is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        val readReady = coordinator.authState as StaffAuthState.ReadReady
        assertEquals(testSecondCompanyUlid, readReady.session.selectedCompanyId)

        // Verified persisted on disk
        assertTrue(sessionStore.hasSessionFile())
    }

    @Test
    fun bootstrapMissingRequestedPrecisionIsInitializationFailureNotCredentialDenial() {
        val fields = StrictJsonParser.parse(loadBootstrapJson()).asObject().properties.toMutableMap()
        fields.remove("currency_minor_units")
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(StrictJsonObject(fields)))
        }
        coordinator.requestChallenge(appVersion, rememberSession = true)
        val result = coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01")
        assertTrue(result is CoordinatorResult.Error)
        assertEquals(AuthenticationFailure.CONTRACT, (result as CoordinatorResult.Error).category)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun bootstrapConfigurationFailureRetainsSafeCategoryWithoutPersistingSession() {
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 409, body = """{"error":{"code":"BOOTSTRAP_CONFIG_UNSUPPORTED","message":"private-company-configuration-secret"}}""")
        }
        coordinator.requestChallenge(appVersion, rememberSession = true)
        val result = coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Tablet-POS-01")
        assertTrue(result is CoordinatorResult.Error)
        assertEquals(AuthenticationFailure.COMPANY_CONFIGURATION, (result as CoordinatorResult.Error).category)
        assertFalse(result.message.contains("private-company"))
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun disabledApiAndTransportOutageHaveDifferentSafeChallengeCategories() {
        val key = Pair(HttpMethod.POST, "/api/mobile/v1/auth/challenge")
        transport.handlers[key] = {
            TransportResponse(statusCode = 404, body = """{"error":{"code":"MOBILE_API_DISABLED","message":"private-server-details"}}""")
        }
        val disabled = coordinator.requestChallenge(appVersion)
        assertEquals(AuthenticationFailure.SERVICE_DISABLED, (disabled as CoordinatorResult.Error).category)
        transport.handlers[key] = { throw java.io.IOException("private-connection-details") }
        val network = coordinator.requestChallenge(appVersion)
        assertEquals(AuthenticationFailure.NETWORK, (network as CoordinatorResult.Error).category)
        assertFalse(network.message.contains("private-connection"))
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun testBootstrapActorUlidMismatchFailsClosedWithLockedScopeMismatch() {
        // Return bootstrap with different staff actor ID
        val foreignActorUlid = ServerUlid.parse("01JCV8X9M8T1V2W3X4Y5Z67899")
        val mismatchedBootstrap = loadBootstrapJson()
            .replace(testActorUlid.value, foreignActorUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = mismatchedBootstrap)
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)
        val loginRes = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.ScopeMismatch)
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun testBootstrapCompanyMismatchFailsClosedWithLockedScopeMismatch() {
        // Return bootstrap with different company ID
        val foreignCompanyUlid = ServerUlid.parse("01JCV8X9M2NQW3TYZ4R5S6789Z")
        val mismatchedBootstrap = loadBootstrapJson()
            .replace(testCompanyUlid.value, foreignCompanyUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = mismatchedBootstrap)
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)
        val loginRes = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun testRestoreSessionRevalidatesWithServerBeforeGrantingReadReadiness() {
        // 1. Save valid session to disk
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        // 2. Fresh coordinator restores session
        val newCoordinator = DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = sessionStore,
            authDenialListener = denialCapture,
            clock = testClock
        )
        assertEquals(StaffAuthState.LoggedOut, newCoordinator.authState)

        val restoreRes = newCoordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Success)
        assertTrue(newCoordinator.authState is StaffAuthState.ReadReady)
        val ready = newCoordinator.authState as StaffAuthState.ReadReady
        assertEquals(testCompanyUlid, ready.session.selectedCompanyId)
        assertEquals(testActorUlid, ready.session.actorUlid)
    }

    @Test
    fun testRestoreSessionWithServer401LocksLifecycleAndEmitsAuthDenialHook() {
        // Save valid session to disk
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        // Server returns 401 on bootstrap revalidation
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 401, body = """{"error":{"code":"REVOKED_TOKEN","message":"Token has been revoked"}}""")
        }

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.AuthDenied)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.AuthDenied)

        // Verifies typed AuthDenialScope was emitted for outbox locking
        assertEquals(1, denialCapture.scopes.size)
        val denial = denialCapture.scopes[0]
        assertEquals(testCompanyUlid, denial.companyId)
        assertEquals(testActorUlid, denial.actorId)
        assertEquals(coordinator.installationId, denial.deviceId)
    }

    @Test
    fun testRestoreSessionWithServer403LocksLifecycleWithMembershipDenied() {
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 403, body = """{"error":{"code":"TENANT_FORBIDDEN","message":"Staff membership is inactive"}}""")
        }

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Forbidden)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.MembershipDenied)
    }

    @Test
    fun testRestoreSessionWithTransientNetworkErrorNeverFallsBackToDemo() {
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            throw java.io.IOException("Connection timeout")
        }

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.TransientError)
        // Proves NO silent read readiness or demo fallback
        assertFalse(coordinator.authState is StaffAuthState.ReadReady)
    }

    @Test
    fun testRestoreSessionScopeMismatchOnDeviceUuidFailsClosed() {
        val otherDeviceUuid = ClientUuid.parse("99999999-9999-4999-8999-999999999999")
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = otherDeviceUuid,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.ScopeMismatch)
    }

    @Test
    fun testRestoreExpiredSessionDeniesReadReadinessAndSetsLoggedOut() {
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-01T12:00:00Z", // Past date relative to testClock
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = "2026-11-01T00:00:00Z"
        )
        sessionStore.saveSession(record)

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Error)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
    }

    @Test
    fun testCorruptInstallationIdentityFailsClosedWithStorageFailed() {
        identityFile.writeBytes("corrupted bytes".toByteArray(Charsets.UTF_8))

        try {
            coordinator.installationId
            fail("Expected SessionStorageException on corrupt identity")
        } catch (e: SessionStorageException) {
            assertTrue(e.error is SessionStorageError.Corrupt)
        }
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
        assertTrue(coordinator.requestChallenge(appVersion) is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.StorageFailed)
        assertEquals("corrupted bytes", identityFile.readText())
        assertTrue(transport.requestsReceived.isEmpty())
    }

    @Test
    fun testKeyStoreUnavailableSurfacesTypedLockedKeyUnavailable() {
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        // Simulate missing key in keystore
        cryptoEngine.secretKey = null

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.KeyUnavailable)
    }

    @Test
    fun testKeyStoreLockedSurfacesTypedLockedKeyLocked() {
        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = coordinator.installationId,
            passwordEpoch = "epoch-20261101-v1",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            createdAt = testClock.nowIsoUtc()
        )
        sessionStore.saveSession(record)

        // Simulate key locked or invalidated
        cryptoEngine.isLocked = true

        val restoreRes = coordinator.restoreSession()
        assertTrue(restoreRes is CoordinatorResult.Error)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.KeyLocked)
    }

    @Test
    fun testGetProductsAndCustomersSucceedInReadReady() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val productsRes = coordinator.getProducts(PaginationQuery(limit = 10))
        assertTrue(productsRes is CoordinatorResult.Success)
        val catalog = (productsRes as CoordinatorResult.Success).value
        assertEquals(testCompanyUlid, catalog.companyId)
        assertTrue(catalog.products.isNotEmpty())

        val customersRes = coordinator.getCustomers(PaginationQuery(limit = 10))
        assertTrue(customersRes is CoordinatorResult.Success)
        val directory = (customersRes as CoordinatorResult.Success).value
        assertEquals(testCompanyUlid, directory.companyId)
        assertTrue(directory.customers.isNotEmpty())
    }

    @Test
    fun testGetProductsOnHttp401LocksLifecycleAndEmitsAuthDenialHook() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            TransportResponse(statusCode = 401, body = """{"error":{"code":"REVOKED_TOKEN","message":"Token expired or revoked"}}""")
        }

        val res = coordinator.getProducts()
        assertTrue(res is CoordinatorResult.AuthDenied)
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.AuthDenied)

        assertEquals(1, denialCapture.scopes.size)
        val denial = denialCapture.scopes[0]
        assertEquals(testCompanyUlid, denial.companyId)
        assertEquals(testActorUlid, denial.actorId)
    }

    @Test
    fun testGetProductsOnPermission403RetainsSessionWithoutRetry() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val callCount = java.util.concurrent.atomic.AtomicInteger(0)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            callCount.incrementAndGet()
            TransportResponse(statusCode = 403, body = """{"error":{"code":"FORBIDDEN","message":"Tenant access forbidden"}}""")
        }

        val res = coordinator.getProducts()
        assertTrue(res is CoordinatorResult.Forbidden)
        assertEquals(1, callCount.get()) // Proves zero busy retry loops
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertTrue(denialCapture.scopes.isEmpty())
    }

    @Test
    fun testGetProductsOnMembership403PersistsScopedDenialWithoutRetry() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val callCount = java.util.concurrent.atomic.AtomicInteger(0)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            callCount.incrementAndGet()
            TransportResponse(statusCode = 403, body = """{"error":{"code":"FORBIDDEN_TENANT_MISMATCH","message":"Tenant access forbidden"}}""")
        }

        val res = coordinator.getProducts()
        assertTrue(res is CoordinatorResult.Forbidden)
        assertEquals(1, callCount.get()) // Proves zero busy retry loops
        assertTrue(coordinator.authState is StaffAuthState.Locked)
        val locked = coordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.AuthDenied)
        assertEquals(1, denialCapture.scopes.size)
        assertEquals(testCompanyUlid, denialCapture.scopes.single().companyId)
    }

    @Test
    fun testGetProductsWhenSessionExpiredDeniesReadAndSetsLoggedOut() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        // Advance clock past session expiration (golden expiry is 2026-11-17T12:00:00Z)
        testClock.epochMs = 1795500000000L // past 2026-11-17

        val res = coordinator.getProducts()
        assertTrue(res is CoordinatorResult.Error)
        assertTrue((res as CoordinatorResult.Error).message.contains("expired"))
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
    }

    @Test
    fun testGetProductsWhenNotReadReadyReturnsError() {
        val res = coordinator.getProducts()
        assertTrue(res is CoordinatorResult.Error)
        assertEquals("Not in ReadReady state", (res as CoordinatorResult.Error).message)
    }

    @Test
    fun testRestrictedBootstrapInvalidationFollowsGenerationBarrier() {
        var invalidations = 0
        var previousGeneration: Long? = null
        coordinator = DefaultStaffSessionCoordinator(readClient, sessionStore, denialCapture, testClock,
            invalidateOfflineBootstrap = {
                invalidations++
                previousGeneration?.let { assertFalse(coordinator.isScopeActive(it, testCompanyUlid)) }
            })
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Samsung Galaxy Tab A8")
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        previousGeneration = coordinator.currentGeneration
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = loadBootstrapJson().replace(testCompanyUlid.value, testSecondCompanyUlid.value))
        }
        assertTrue(coordinator.switchCompany(testSecondCompanyUlid) is CoordinatorResult.Success)
        previousGeneration = coordinator.currentGeneration
        coordinator.logout()
        assertEquals(3, invalidations)
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun testSwitchCompanyAdvancesGenerationAndSavesUpdatedSession() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        val genBefore = coordinator.currentGeneration

        // Map second company bootstrap
        val secondBootstrapJson = loadBootstrapJson()
            .replace(testCompanyUlid.value, testSecondCompanyUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = secondBootstrapJson)
        }

        val switchRes = coordinator.switchCompany(testSecondCompanyUlid)
        assertTrue(switchRes is CoordinatorResult.Success)
        assertTrue(coordinator.currentGeneration > genBefore)

        val ready = coordinator.authState as StaffAuthState.ReadReady
        assertEquals(testSecondCompanyUlid, ready.session.selectedCompanyId)

        // Check disk record updated
        val diskRead = sessionStore.readSession(SessionReadScope(expectedDeviceUuid = coordinator.installationId), nowEpochMs = testClock.nowEpochMs())
        assertTrue(diskRead is SessionReadResult.Success)
        assertEquals(testSecondCompanyUlid, (diskRead as SessionReadResult.Success).session.selectedCompanyId)

        // Returning to the same company must never revive an earlier assistant approval.
        val secondGeneration = coordinator.currentGeneration
        assertTrue(coordinator.switchCompany(testCompanyUlid) is CoordinatorResult.Success)
        assertFalse(coordinator.isScopeActive(genBefore, testCompanyUlid))
        assertFalse(coordinator.isScopeActive(secondGeneration, testSecondCompanyUlid))
        assertTrue(coordinator.isScopeActive(coordinator.currentGeneration, testCompanyUlid))
    }

    @Test
    fun testLogoutImmediatelyDeniesLocalReadsRevokesRemoteTokenAndClearsCredentials() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(sessionStore.hasSessionFile())
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val logoutResult = coordinator.logout()
        assertTrue(logoutResult is LogoutResult.Success)
        assertEquals(RemoteRevocationStatus.Revoked, (logoutResult as LogoutResult.Success).remoteRevocation)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)

        // Credentials cleared from disk
        assertFalse(sessionStore.hasSessionFile())

        // Subsequent read attempts immediately denied
        val readAttempt = coordinator.getProducts()
        assertTrue(readAttempt is CoordinatorResult.Error)
        assertEquals("Not in ReadReady state", (readAttempt as CoordinatorResult.Error).message)
    }

    @Test
    fun testLogoutWithRemoteTimeoutReportsRemoteRevocationUnknownWithoutClaimingServerLogout() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )

        // Remote logout endpoint times out
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/logout")] = {
            throw java.net.SocketTimeoutException("Remote logout call timed out")
        }

        val logoutResult = coordinator.logout()
        assertTrue(logoutResult is LogoutResult.Success)
        // Reports Unknown revocation; does NOT falsely claim server logout
        assertEquals(RemoteRevocationStatus.Unknown, (logoutResult as LogoutResult.Success).remoteRevocation)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
        // Local credentials were still cleared
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun testLogoutWithServer401ReportsAlreadyRevokedOrExpired() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )

        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/logout")] = {
            TransportResponse(statusCode = 401, body = """{"error":{"code":"UNAUTHORIZED","message":"Token already revoked"}}""")
        }

        val logoutResult = coordinator.logout()
        assertTrue(logoutResult is LogoutResult.Success)
        assertEquals(RemoteRevocationStatus.AlreadyRevokedOrExpired, (logoutResult as LogoutResult.Success).remoteRevocation)
    }

    @Test
    fun testLogoutStorageClearFailureLeavesStateLockedAndNeverReportsSuccess() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(sessionStore.hasSessionFile())

        // Injected proxy store where clearSession throws
        val failingStore = object : SecureStaffSessionStore by sessionStore {
            override fun clearSession() {
                throw SessionStorageException(SessionStorageError.IoError("Simulated file deletion refusal"))
            }
        }
        val faultCoordinator = DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = failingStore,
            clock = testClock
        )
        faultCoordinator.restoreSession()
        assertTrue(faultCoordinator.authState is StaffAuthState.ReadReady)

        val logoutResult = faultCoordinator.logout()
        assertTrue(logoutResult is LogoutResult.StorageClearFailed)
        val failResult = logoutResult as LogoutResult.StorageClearFailed
        assertEquals(RemoteRevocationStatus.Revoked, failResult.remoteRevocation)

        // Storage clear failure MUST remain locked, never return signedout success while token usable
        assertTrue(faultCoordinator.authState is StaffAuthState.Locked)
        val locked = faultCoordinator.authState as StaffAuthState.Locked
        assertTrue(locked.reason is LockReason.StorageClearFailed)
    }

    @Test
    fun testLogoutPreservesStableInstallationIdentity() {
        val initialIdentity = coordinator.installationId
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        coordinator.logout()

        // Installation ID strictly preserved
        assertEquals(initialIdentity, coordinator.installationId)
        assertTrue(identityFile.exists())
    }

    @Test
    fun testGenerationBarrierLateLoginAfterLogoutDiscardsTokenAndPreventsResurrection() {
        val transportEntered = CountDownLatch(1)
        val allowTransportFinish = CountDownLatch(1)

        val loginJson = File(fixturesDir, "golden-auth-login.json").readText(Charsets.UTF_8)
        val loginRes = StrictJsonParser.parse(loginJson).asObject().require("response")

        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = {
            transportEntered.countDown()
            allowTransportFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(loginRes))
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)

        val loginThreadResult = AtomicReference<CoordinatorResult<StaffAuthState>>()
        val loginThread = Thread {
            val res = coordinator.login(
                email = "cashier@smalltrader.example",
                password = "CorrectHorseBatteryStaple123!",
                deviceName = "Samsung Galaxy Tab A8"
            )
            loginThreadResult.set(res)
        }
        loginThread.start()

        // Wait until login reaches transport (before response returns)
        assertTrue(transportEntered.await(5, TimeUnit.SECONDS))

        // Concurrent logout occurs in main thread!
        val logoutRes = coordinator.logout()
        assertTrue(logoutRes is LogoutResult.Success)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)

        // Allow late login response to complete
        allowTransportFinish.countDown()
        loginThread.join(5000)

        // Late login was discarded!
        val threadRes = loginThreadResult.get()
        assertTrue(threadRes is CoordinatorResult.StaleOperation)

        // Token was NOT saved to disk and session was NOT resurrected
        assertFalse(sessionStore.hasSessionFile())
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
    }

    @Test
    fun testGenerationBarrierConcurrentCompanySwitchInvalidatesOlderInFlightBootstrap() {
        val firstBootstrapEntered = CountDownLatch(1)
        val allowFirstBootstrapFinish = CountDownLatch(1)

        val bootstrapJson = loadBootstrapJson()
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            firstBootstrapEntered.countDown()
            allowFirstBootstrapFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 200, body = bootstrapJson)
        }

        val secondBootstrapJson = loadBootstrapJson()
            .replace(testCompanyUlid.value, testSecondCompanyUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = secondBootstrapJson)
        }

        // Return multiple companies on login
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = {
            val res = mapOf(
                "token" to testToken,
                "token_type" to "Bearer",
                "expires_at" to "2026-11-17T12:00:00Z",
                "actor" to mapOf(
                    "id" to testActorUlid.value,
                    "name" to "Ahmad Cashier",
                    "email" to "cashier@smalltrader.example",
                    "role" to "cashier",
                    "password_epoch" to "epoch-20261101-v1"
                ),
                "companies" to listOf(
                    mapOf("id" to testCompanyUlid.value, "name" to "Co A", "base_currency" to "ILS", "is_default" to true),
                    mapOf("id" to testSecondCompanyUlid.value, "name" to "Co B", "base_currency" to "ILS", "is_default" to false)
                )
            )
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(res))
        }

        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.CompanySelectionRequired)

        val selectCompany1Result = AtomicReference<CoordinatorResult<StaffAuthState>>()
        val thread1 = Thread {
            val res = coordinator.selectCompany(testCompanyUlid)
            selectCompany1Result.set(res)
        }
        thread1.start()

        // Wait until company 1 bootstrap starts
        assertTrue(firstBootstrapEntered.await(5, TimeUnit.SECONDS))

        // Main thread selects company 2 or switches, advancing generation
        val selectCompany2 = coordinator.selectCompany(testSecondCompanyUlid)
        assertTrue(selectCompany2 is CoordinatorResult.Success)
        assertEquals(testSecondCompanyUlid, (coordinator.authState as StaffAuthState.ReadReady).session.selectedCompanyId)

        // Now allow company 1 bootstrap to finish
        allowFirstBootstrapFinish.countDown()
        thread1.join(5000)

        // Company 1 selection was discarded as stale!
        assertTrue(selectCompany1Result.get() is CoordinatorResult.StaleOperation)

        // Current state remains company 2; no overwrite from stale thread 1
        assertEquals(testSecondCompanyUlid, (coordinator.authState as StaffAuthState.ReadReady).session.selectedCompanyId)
    }

    @Test
    fun testGenerationBarrierStaleReadResultAfterLogoutIsDiscarded() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val readEntered = CountDownLatch(1)
        val allowReadFinish = CountDownLatch(1)
        val productJson = File(fixturesDir, "golden-product-catalog.json").readText(Charsets.UTF_8)

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            readEntered.countDown()
            allowReadFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 200, body = productJson)
        }

        val readResult = AtomicReference<CoordinatorResult<ProductCatalogResponse>>()
        val readThread = Thread {
            val res = coordinator.getProducts()
            readResult.set(res)
        }
        readThread.start()

        // Wait until read enters transport
        assertTrue(readEntered.await(5, TimeUnit.SECONDS))

        // Logout in main thread
        coordinator.logout()
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)

        // Unblock read transport
        allowReadFinish.countDown()
        readThread.join(5000)

        // Result is discarded as StaleOperation, never leaking DTO after logout
        assertTrue(readResult.get() is CoordinatorResult.StaleOperation)
    }

    @Test
    fun testCancellationExceptionIsPreservedAndRethrown() {
        val cancellingTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                throw CancellationException("Simulated coroutine cancellation")
            }
        }
        val cancellingClient = SmallTraderReadClient(cancellingTransport, baseOrigin)
        val cancellingCoordinator = DefaultStaffSessionCoordinator(
            readClient = cancellingClient,
            sessionStore = sessionStore,
            clock = testClock
        )

        try {
            cancellingCoordinator.requestChallenge(appVersion)
            fail("Expected CancellationException to be rethrown")
        } catch (e: CancellationException) {
            assertEquals("Simulated coroutine cancellation", e.message)
        }
    }

    @Test
    fun testFatalJvmErrorIsPreservedAndRethrown() {
        val fatalTransport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                throw VirtualMachineErrorStub("Simulated JVM OOM")
            }
        }
        val fatalClient = SmallTraderReadClient(fatalTransport, baseOrigin)
        val fatalCoordinator = DefaultStaffSessionCoordinator(
            readClient = fatalClient,
            sessionStore = sessionStore,
            clock = testClock
        )

        try {
            fatalCoordinator.requestChallenge(appVersion)
            fail("Expected VirtualMachineError to be rethrown")
        } catch (e: VirtualMachineError) {
            assertEquals("Simulated JVM OOM", e.message)
        }
    }

    private class VirtualMachineErrorStub(message: String) : VirtualMachineError(message)

    @Test
    fun testDiagnosticToStringRedactsSecretsAcrossAllStatesAndResults() {
        val loggedOut = StaffAuthState.LoggedOut.toString()
        assertEquals("StaffAuthState.LoggedOut", loggedOut)

        val challenge = StaffAuthState.ChallengeActive(testChallengeId, "2026-11-12T12:00:00Z").toString()
        assertTrue(challenge.contains(testChallengeId.toString()))

        val mfa = StaffAuthState.MfaRequired("fresh_challenge").toString()
        assertTrue(mfa.contains("fresh_challenge"))

        val actor = ActorProfile(
            id = testActorUlid,
            name = "Secret Name",
            email = "secret@example.com",
            role = "cashier",
            passwordEpoch = "secret_epoch"
        )
        val company = CompanyMembership(
            id = testCompanyUlid,
            name = "Test Co",
            baseCurrency = "ILS",
            isDefault = true
        )
        val selection = StaffAuthState.CompanySelectionRequired(actor, listOf(company)).toString()
        assertTrue(selection.contains(testActorUlid.value))
        assertFalse(selection.contains("secret@example.com"))
        assertFalse(selection.contains("secret_epoch"))

        val record = StaffSessionRecord(
            token = testToken,
            actorUlid = testActorUlid,
            deviceUuid = testDeviceId,
            passwordEpoch = "secret_epoch",
            expiresAt = "2026-11-20T12:00:00Z",
            selectedCompanyId = testCompanyUlid,
            roleLabel = "cashier",
            actorName = "Secret Name",
            actorEmail = "secret@example.com",
            createdAt = testClock.nowIsoUtc()
        )
        val bootstrapJson = File(fixturesDir, "golden-bootstrap.json").readText(Charsets.UTF_8)
        val bootstrap = com.example.data.mobile.readclient.BootstrapResponse.fromStrictJson(
            StrictJsonParser.parse(bootstrapJson).asObject()
        )
        val ready = StaffAuthState.ReadReady(record, bootstrap).toString()
        assertTrue(ready.contains(testActorUlid.value))
        assertTrue(ready.contains(testCompanyUlid.value))
        assertFalse(ready.contains(testToken))

        val locked = StaffAuthState.Locked(LockReason.AuthDenied()).toString()
        assertTrue(locked.contains("AuthDenied"))

        val storage = StaffAuthState.StorageFailed("Disk full").toString()
        assertTrue(storage.contains("Disk full"))

        val denialScope = AuthDenialScope(testCompanyUlid, testActorUlid, testDeviceId, testClock.nowIsoUtc()).toString()
        assertTrue(denialScope.contains(testCompanyUlid.value))
        assertTrue(denialScope.contains(testActorUlid.value))
    }

    @Test
    fun testStaleCompareAndPersistVsLogoutOrNewLogin() {
        val bootstrapEntered = CountDownLatch(1)
        val allowBootstrapFinish = CountDownLatch(1)
        val bootstrapJson = loadBootstrapJson()

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            bootstrapEntered.countDown()
            allowBootstrapFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 200, body = bootstrapJson)
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)

        val loginResult = AtomicReference<CoordinatorResult<StaffAuthState>>()
        val loginThread = Thread {
            val res = coordinator.login(
                email = "cashier@smalltrader.example",
                password = "CorrectHorseBatteryStaple123!",
                deviceName = "Samsung Galaxy Tab A8"
            )
            loginResult.set(res)
        }
        loginThread.start()

        // Wait until login reaches bootstrap network execution (prior to compareAndPersist)
        assertTrue(bootstrapEntered.await(5, TimeUnit.SECONDS))

        // Concurrent logout occurs in main thread, advancing generation
        val logoutRes = coordinator.logout()
        assertTrue(logoutRes is LogoutResult.Success)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)

        // Allow late bootstrap to complete and attempt compareAndPersist
        allowBootstrapFinish.countDown()
        loginThread.join(5000)

        // Late compareAndPersist is aborted under stateLock; stale credentials never saved!
        assertTrue(loginResult.get() is CoordinatorResult.StaleOperation)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
        assertFalse(sessionStore.hasSessionFile())
    }

    @Test
    fun testDelayedRemoteLogoutDoesNotClobberNewLogin() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        val initialLogin = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(initialLogin is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val logoutEntered = CountDownLatch(1)
        val allowLogoutFinish = CountDownLatch(1)

        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/logout")] = {
            logoutEntered.countDown()
            allowLogoutFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 200, body = """{"status":"logged_out"}""")
        }

        val logoutResult = AtomicReference<LogoutResult>()
        val logoutThread = Thread {
            logoutResult.set(coordinator.logout())
        }
        logoutThread.start()

        // Wait until logout reaches remote transport (local session already cleared)
        assertTrue(logoutEntered.await(5, TimeUnit.SECONDS))
        assertFalse(sessionStore.hasSessionFile())

        // User B logs in while User A's remote logout is in flight
        coordinator.requestChallenge(appVersion, rememberSession = true)
        val userBLogin = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(userBLogin is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertTrue(sessionStore.hasSessionFile())

        // Now allow User A's remote logout to finish
        allowLogoutFinish.countDown()
        logoutThread.join(5000)

        // User A's remote logout completion did NOT clobber User B's state or delete User B's credentials!
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertTrue(sessionStore.hasSessionFile())
        val diskRecord = sessionStore.readSession(SessionReadScope(expectedDeviceUuid = coordinator.installationId), nowEpochMs = testClock.nowEpochMs())
        assertTrue(diskRecord is SessionReadResult.Success)
    }

    @Test
    fun testCancellationOnRemoteLogoutLeavesLocalDiskAbsent() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(sessionStore.hasSessionFile())

        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/logout")] = {
            throw CancellationException("Simulated coroutine cancellation during remote logout")
        }

        try {
            coordinator.logout()
            fail("Expected CancellationException to propagate")
        } catch (e: CancellationException) {
            assertEquals("Simulated coroutine cancellation during remote logout", e.message)
        }

        // Local credentials were purged atomically BEFORE remote call!
        assertFalse(sessionStore.hasSessionFile())
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
    }

    @Test
    fun testConcurrentRestoreSessionInvalidatedByNewGeneration() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(sessionStore.hasSessionFile())

        val bootstrapEntered = CountDownLatch(1)
        val allowBootstrapFinish = CountDownLatch(1)
        val bootstrapJson = loadBootstrapJson()

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            bootstrapEntered.countDown()
            allowBootstrapFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 200, body = bootstrapJson)
        }

        val restoreResult = AtomicReference<CoordinatorResult<StaffAuthState>>()
        val restoreThread = Thread {
            restoreResult.set(coordinator.restoreSession())
        }
        restoreThread.start()

        // Wait until restore reaches bootstrap network call
        assertTrue(bootstrapEntered.await(5, TimeUnit.SECONDS))

        // Concurrent logout advances generation
        coordinator.logout()
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)

        // Unblock bootstrap
        allowBootstrapFinish.countDown()
        restoreThread.join(5000)

        // Restore operation was discarded as stale; did not resurrect ReadReady
        assertTrue(restoreResult.get() is CoordinatorResult.StaleOperation)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
    }

    @Test
    fun testStale401HookAfterCompanySwitchDoesNotEmitDenialForNewScope() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val readEntered = CountDownLatch(1)
        val allowReadFinish = CountDownLatch(1)

        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            readEntered.countDown()
            allowReadFinish.await(5, TimeUnit.SECONDS)
            TransportResponse(statusCode = 401, body = """{"error":{"code":"REVOKED_TOKEN","message":"Token revoked"}}""")
        }

        val readResult = AtomicReference<CoordinatorResult<ProductCatalogResponse>>()
        val readThread = Thread {
            readResult.set(coordinator.getProducts())
        }
        readThread.start()

        // Wait until read enters transport
        assertTrue(readEntered.await(5, TimeUnit.SECONDS))

        // Set up second company bootstrap
        val secondBootstrapJson = loadBootstrapJson()
            .replace(testCompanyUlid.value, testSecondCompanyUlid.value)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testSecondCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = secondBootstrapJson)
        }

        // Switch company to Company B
        val switchRes = coordinator.switchCompany(testSecondCompanyUlid)
        assertTrue(switchRes is CoordinatorResult.Success)
        val currentCompany = (coordinator.authState as StaffAuthState.ReadReady).session.selectedCompanyId
        assertEquals(testSecondCompanyUlid, currentCompany)

        // Unblock delayed 401 on Company A
        allowReadFinish.countDown()
        readThread.join(5000)

        // Delayed 401 was discarded as stale!
        assertTrue(readResult.get() is CoordinatorResult.StaleOperation)
        // State remains ReadReady on Company B; not locked by old 401
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        assertEquals(testSecondCompanyUlid, (coordinator.authState as StaffAuthState.ReadReady).session.selectedCompanyId)
        // Outbox denial was NOT emitted for Company B
        assertTrue("No auth denial hook emitted for stale operation", denialCapture.scopes.isEmpty())
    }

    @Test
    fun testLoginCredential401DoesNotEmitQueueHook() {
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/login")] = {
            TransportResponse(statusCode = 401, body = """{"error":{"code":"INVALID_CREDENTIALS","message":"Invalid email or password"}}""")
        }

        coordinator.requestChallenge(appVersion)
        val loginRes = coordinator.login(
            email = "wrong@smalltrader.example",
            password = "WrongPassword123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.AuthDenied)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
        // Credential rejection on login MUST NOT emit outbox denial hook!
        assertTrue("Wrong password login must NOT emit auth denial scope", denialCapture.scopes.isEmpty())
    }

    @Test
    fun testChallengeRacesDelayedConcurrentAndExpiredTTL() {
        val firstChallengeEntered = CountDownLatch(1)
        val allowFirstChallengeFinish = CountDownLatch(1)

        val challengeJson = File(fixturesDir, "golden-auth-challenge.json").readText(Charsets.UTF_8)
        val challengeRes = StrictJsonParser.parse(challengeJson).asObject().require("response")

        var callCount = 0
        transport.handlers[Pair(HttpMethod.POST, "/api/mobile/v1/auth/challenge")] = {
            callCount++
            if (callCount == 1) {
                firstChallengeEntered.countDown()
                allowFirstChallengeFinish.await(5, TimeUnit.SECONDS)
            }
            TransportResponse(statusCode = 200, body = CanonicalJsonSerializer.serialize(challengeRes))
        }

        val thread1Res = AtomicReference<CoordinatorResult<AuthChallengeResponse>>()
        val thread1 = Thread {
            thread1Res.set(coordinator.requestChallenge(appVersion))
        }
        thread1.start()

        assertTrue(firstChallengeEntered.await(5, TimeUnit.SECONDS))

        // Main thread requests second challenge, advancing generation
        val secondChallengeRes = coordinator.requestChallenge(appVersion)
        assertTrue(secondChallengeRes is CoordinatorResult.Success)

        // Unblock first challenge
        allowFirstChallengeFinish.countDown()
        thread1.join(5000)

        // First challenge was discarded as stale
        assertTrue(thread1Res.get() is CoordinatorResult.StaleOperation)

        // Now test expired challenge TTL before login wire
        // Advance clock past golden challenge expiry (2026-11-10T12:05:00Z)
        testClock.epochMs = 1794312300000L + 1000L // 12:05:01Z
        transport.requestsReceived.clear()

        val loginRes = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.Error)
        assertEquals("Authentication challenge expired", (loginRes as CoordinatorResult.Error).message)
        // Wire request was NEVER sent
        assertTrue("No login wire call for expired challenge", transport.requestsReceived.none { it.path.endsWith("/login") })
    }

    @Test
    fun testRequestChallengeWhileReadReadyReturnsErrorWithoutClobbering() {
        coordinator.requestChallenge(appVersion)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val reqRes = coordinator.requestChallenge(appVersion)
        assertTrue(reqRes is CoordinatorResult.Error)
        assertEquals("Cannot request challenge: active session is ReadReady", (reqRes as CoordinatorResult.Error).message)
        // State remains intact
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
    }

    @Test
    fun testTokenExpiryAfterBootstrapAndQueryCompletion() {
        // Test 1: Clock advances during bootstrap
        val bootstrapJson = loadBootstrapJson()
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            // Advance clock past login token expiry (2026-11-17T12:00:00Z = 1794916800000L)
            testClock.epochMs = 1795000000000L
            TransportResponse(statusCode = 200, body = bootstrapJson)
        }

        coordinator.requestChallenge(appVersion, rememberSession = true)
        val loginRes = coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(loginRes is CoordinatorResult.Error)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
        assertFalse("Expired session never saved to disk", sessionStore.hasSessionFile())

        // Test 2: Clock advances during product query completion
        testClock.epochMs = 1794312000000L // Reset clock
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            TransportResponse(statusCode = 200, body = bootstrapJson)
        }
        coordinator.requestChallenge(appVersion, rememberSession = true)
        coordinator.login(
            email = "cashier@smalltrader.example",
            password = "CorrectHorseBatteryStaple123!",
            deviceName = "Samsung Galaxy Tab A8"
        )
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)

        val productJson = File(fixturesDir, "golden-product-catalog.json").readText(Charsets.UTF_8)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            testClock.epochMs = 1795000000000L // Expire during query
            TransportResponse(statusCode = 200, body = productJson)
        }

        val productsRes = coordinator.getProducts()
        assertTrue(productsRes is CoordinatorResult.Error)
        assertEquals(StaffAuthState.LoggedOut, coordinator.authState)
    }

    @Test
    fun testHostileStorageExceptionsDoNotLeakSecretsInDiagnostics() {
        val hostileSecret = "HOSTILE_BEARER_SECRET_KEY_NEVER_LEAK_998877"
        val hostileStore = object : SecureStaffSessionStore by sessionStore {
            override fun readSession(scope: SessionReadScope, nowEpochMs: Long): SessionReadResult {
                throw SessionStorageException(SessionStorageError.Corrupt(hostileSecret))
            }
        }
        val hostileCoord = DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = hostileStore,
            clock = testClock
        )

        val res = hostileCoord.restoreSession()
        assertTrue(res is CoordinatorResult.Error)
        assertFalse("Hostile secret must not leak in error message", (res as CoordinatorResult.Error).message.contains(hostileSecret))
        assertFalse("Hostile secret must not leak in error toString", res.toString().contains(hostileSecret))
        assertFalse("Hostile secret must not leak in authState toString", hostileCoord.authState.toString().contains(hostileSecret))
    }

    @Test
    fun testIdentityFailureHonestReportingZeroRandomUuid() {
        val failingIdentityStore = object : SecureStaffSessionStore by sessionStore {
            override val installationId: ClientUuid
                get() = throw SessionStorageException(SessionStorageError.Corrupt("Corrupt identity store"))
        }
        val failCoord = DefaultStaffSessionCoordinator(
            readClient = readClient,
            sessionStore = failingIdentityStore,
            clock = testClock
        )

        transport.requestsReceived.clear()
        val logoutRes = failCoord.logout()
        assertTrue(logoutRes is LogoutResult.Success)
        assertEquals(RemoteRevocationStatus.NotAttempted, (logoutRes as LogoutResult.Success).remoteRevocation)
        // Assert no random device UUID was fabricated for remote logout wire call
        assertTrue("No wire calls made with fabricated UUID", transport.requestsReceived.isEmpty())
    }

    @Test
    fun testProductionCompositionFactoryCreatesCoordinator() {
        val mockContext = object : android.content.ContextWrapper(null) {
            override fun getNoBackupFilesDir(): File = tempDir
            override fun getPackageName(): String = testPackageName
        }

        val createdCoordinator = StaffSessionCoordinator.create(
            context = mockContext,
            baseOrigin = baseOrigin,
            allowHttpLoopback = false
        )
        assertNotNull(createdCoordinator)
        assertEquals(StaffAuthState.LoggedOut, createdCoordinator.authState)
        assertNotNull(createdCoordinator.installationId)
    }
    private fun loginReadyForDelta() {
        coordinator.requestChallenge(appVersion, rememberSession = true)
        assertTrue(coordinator.login("cashier@smalltrader.example", "password", "Test device") is CoordinatorResult.Success)
    }

    @Test
    fun transientSingleCompanyBootstrapRetainsTokenForRevocation() {
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            throw java.io.IOException("network")
        }
        coordinator.requestChallenge(appVersion)
        coordinator.login("cashier@smalltrader.example", "password", "Test device")
        assertTrue(coordinator.authState is StaffAuthState.TransientError)
        val result = coordinator.logout() as LogoutResult.Success
        assertEquals(RemoteRevocationStatus.Revoked, result.remoteRevocation)
    }

    @Test
    fun transientRestoreBootstrapRetainsTokenForRevocation() {
        loginReadyForDelta()
        val restored = DefaultStaffSessionCoordinator(readClient, sessionStore, clock = testClock)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/bootstrap")] = {
            throw java.io.IOException("network")
        }
        restored.restoreSession()
        assertTrue(restored.authState is StaffAuthState.TransientError)
        assertEquals(RemoteRevocationStatus.Revoked, (restored.logout() as LogoutResult.Success).remoteRevocation)
    }

    @Test
    fun restorePreservesOriginalCiphertextAndCreationTime() {
        loginReadyForDelta()
        val original = sessionFile.readBytes()
        val created = (coordinator.authState as StaffAuthState.ReadReady).session.createdAt
        testClock.isoUtc = "2026-11-10T12:01:00Z"
        testClock.epochMs += 60000
        val restored = DefaultStaffSessionCoordinator(readClient, sessionStore, clock = testClock)
        assertTrue(restored.restoreSession() is CoordinatorResult.Success)
        assertEquals(created, (restored.authState as StaffAuthState.ReadReady).session.createdAt)
        org.junit.Assert.assertArrayEquals(original, sessionFile.readBytes())
    }

    @Test
    fun identityCancellationDuringLogoutHappensAfterCredentialPurge() {
        loginReadyForDelta()
        val cancellation = CancellationException("identity cancelled")
        val cancellingStore = object : SecureStaffSessionStore by sessionStore {
            override val installationId: ClientUuid get() = throw cancellation
        }
        val other = DefaultStaffSessionCoordinator(readClient, cancellingStore, clock = testClock)
        try {
            other.logout()
            fail("Cancellation must propagate")
        } catch (e: CancellationException) {
            assertTrue(e === cancellation)
        }
        assertFalse(sessionFile.exists())
        assertEquals(StaffAuthState.LoggedOut, other.authState)
    }

    @Test
    fun standaloneIdentityFailureDoesNotMutateLifecycleState() {
        loginReadyForDelta()
        val ready = coordinator.authState
        identityFile.writeText("{}")
        try {
            coordinator.installationId
            fail("Corrupt identity must fail closed")
        } catch (_: SessionStorageException) {
            assertTrue(ready === coordinator.authState)
        }
    }

    @Test
    fun denialListenerRunsWithoutCoordinatorMonitorAndOrdinaryFailuresAreSanitized() {
        loginReadyForDelta()
        lateinit var other: DefaultStaffSessionCoordinator
        var observedUnlocked = false
        val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
        val listener = object : AuthDenialListener {
            override fun onAuthDenied(scope: AuthDenialScope) {
                val result = pool.submit<Boolean> {
                    other.isScopeActive(other.currentGeneration, scope.companyId)
                }
                assertFalse(result.get(2, TimeUnit.SECONDS))
                observedUnlocked = true
                throw IllegalStateException("private-token-secret")
            }
        }
        other = DefaultStaffSessionCoordinator(readClient, sessionStore, listener, testClock)
        assertTrue(other.restoreSession() is CoordinatorResult.Success)
        transport.handlers[Pair(HttpMethod.GET, "/api/mobile/v1/companies/$testCompanyUlid/products")] = {
            TransportResponse(401, body = """{"error":{"code":"UNAUTHENTICATED","message":"denied"}}""")
        }
        try {
            val result = other.getProducts()
            assertTrue(observedUnlocked)
            assertTrue(other.authState is StaffAuthState.Locked)
            assertTrue(result is CoordinatorResult.Error)
            assertFalse(result.toString().contains("private-token-secret"))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun localPurgeCancellationKeepsCoordinatorLocked() {
        loginReadyForDelta()
        val cancellingStore = object : SecureStaffSessionStore by sessionStore {
            override fun clearSession() { throw CancellationException("purge cancelled") }
        }
        val other = DefaultStaffSessionCoordinator(readClient, cancellingStore, clock = testClock)
        assertTrue(other.restoreSession() is CoordinatorResult.Success)
        try {
            other.logout()
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertTrue(other.authState is StaffAuthState.Locked)
            assertTrue(sessionFile.exists())
            assertTrue(other.requestChallenge() is CoordinatorResult.Error)
            assertTrue(other.getProducts() is CoordinatorResult.Error)
        }
    }

    @Test
    fun bootstrap_explicitIncludeCurrencyMinorUnits_retainedInReadReady() {
        coordinator.requestChallenge(appVersion)
        val res = coordinator.login("cashier@smalltrader.example", "CorrectHorseBatteryStaple123!", "Test Tablet")
        assertTrue(res is CoordinatorResult.Success)
        assertTrue(coordinator.authState is StaffAuthState.ReadReady)
        val ready = coordinator.authState as StaffAuthState.ReadReady
        assertEquals(2, ready.bootstrap.currencyMinorUnits)
    }

}


package com.example.ui

import com.example.data.mobile.client.extractCompanyIdFromPath
import com.example.data.mobile.outbox.CommandStatus
import com.example.data.mobile.outbox.MerchantCommandStore
import com.example.data.mobile.readclient.EndpointSecurity
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.session.CoordinatorResult
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.SmallTraderApp
import com.example.data.mobile.offline.authorizesCapture
import com.example.data.CurrentAuthScope
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.contract.ClientUuid
import com.example.data.mobile.contract.ServerUlid
import com.example.data.mobile.integration.OutboxAuthDenialBridge
import com.example.data.mobile.sync.SaleWorkspaceLocked
import com.example.data.mobile.sync.membershipRevoked
import com.example.data.mobile.session.AndroidKeyStoreCryptoEngine
import com.example.data.mobile.outbox.OutboxDatabase
import com.example.data.mobile.outbox.OutboxRepositoryImpl
import com.example.data.mobile.outbox.RoomMerchantCommandStore
import com.example.data.mobile.session.AuthDenialListener
import com.example.data.mobile.session.StaffAuthState
import com.example.ui.staff.StaffCompanySelectScreen
import com.example.ui.staff.StaffLockedScreen
import com.example.ui.staff.StaffMfaScreen
import com.example.ui.staff.StaffOfflineScreen
import com.example.ui.staff.StaffOutboxRecoveryScreen
import com.example.ui.staff.StaffSignInScreen
import com.example.ui.staff.StaffStorageFailedScreen
import com.example.ui.staff.TraderRepositoryLoadFailedScreen
import com.example.ui.staff.StaffUnconfiguredScreen
import com.example.ui.staff.StaffWorkspacePhase
import com.example.ui.staff.StaffWorkspaceViewModel
import com.example.ui.theme.SmallTraderTheme
import com.example.viewmodel.TraderViewModel
import com.example.viewmodel.TraderViewModelFactory
import com.example.data.mobile.session.StaffSessionCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

/**
 * Root Composable for the Full Authenticated Small Trader App Shell.
 *
 * Drives the secure staff authentication flow (initializing, sign-in, MFA, company selection,
 * outbox health check, locked, storage recovery) and, upon reaching READ_READY, instantiates
 * the authoritative ProductionTraderRepository and renders the full SmallTraderApp with all
 * approved icon-focused merchant screens.
 */
@Composable
fun AuthenticatedTraderApp(
    configuredOrigin: String,
    allowHttpLoopback: Boolean = false,
    authDenialListener: AuthDenialListener? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val effectiveAuthListener = remember(context) {
        authDenialListener ?: OutboxAuthDenialBridge.create(context.applicationContext)
    }

    val staffViewModel: StaffWorkspaceViewModel = viewModel(
        factory = StaffWorkspaceViewModel.Factory(
            context = context,
            configuredOrigin = configuredOrigin,
            allowHttpLoopback = allowHttpLoopback,
            ioDispatcher = Dispatchers.IO,
            authDenialListener = effectiveAuthListener
        )
    )

    val uiState by staffViewModel.uiState.collectAsStateWithLifecycle()
    val workspace: TraderWorkspace = viewModel()
    val activity = LocalActivity.current
    val coord = staffViewModel.getCoordinator()?.takeIf { uiState.phase == StaffWorkspacePhase.READ_READY }
    val readyState = coord?.authState as? StaffAuthState.ReadReady
    val transport = coord?.transport
    val identity = if (coord != null && readyState != null && transport != null) {
        TraderIdentity(
            coord, coord.currentGeneration, readyState.bootstrap.companyId,
            readyState.session.actorUlid, readyState.session.deviceUuid
        )
    } else null
    DisposableEffect(workspace, identity, activity) {
        // A scope can change while there is no composition between activities.
        workspace.retainOnly(identity)
        onDispose {
            if (activity?.isChangingConfigurations != true) workspace.clearTrader()
        }
    }
    var enterRestrictedOffline by remember(uiState.phase) { androidx.compose.runtime.mutableStateOf(false) }

    SmallTraderTheme(
        darkTheme = uiState.isDarkTheme,
        isRtl = uiState.language.isRtl
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .then(if (com.example.BuildConfig.OFFLINE_OWNER_PILOT) {
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                } else Modifier)
                .background(MaterialTheme.colorScheme.background)
        ) {
            when (uiState.phase) {
                StaffWorkspacePhase.UNCONFIGURED -> {
                    StaffUnconfiguredScreen(lang = uiState.language)
                }
                StaffWorkspacePhase.INITIALIZING -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                StaffWorkspacePhase.OUTBOX_RECOVERY_REQUIRED -> {
                    StaffOutboxRecoveryScreen(
                        healthResult = uiState.outboxHealthResult,
                        lang = uiState.language,
                        onRetry = { staffViewModel.retryOutboxHealth() },
                        isRetrying = uiState.isOutboxRetrying
                    )
                }
                StaffWorkspacePhase.SIGN_IN -> {
                    if (enterRestrictedOffline) RestrictedOfflineScreen(configuredOrigin, uiState.language,
                        onRetry = { enterRestrictedOffline = false; staffViewModel.restoreSession() },
                        onLogout = { enterRestrictedOffline = false; staffViewModel.logout() })
                    else Column {
                        if (com.example.BuildConfig.OFFLINE_OWNER_PILOT) {
                            TextButton(
                                onClick = { enterRestrictedOffline = true },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            ) {
                                Text(uiState.language.tr("فتح المبيعات دون اتصال", "Open offline sales"))
                            }
                        }
                        StaffSignInScreen(
                            uiState = uiState,
                            onSignIn = { email, password, rememberSession ->
                                staffViewModel.signIn(email, password, rememberSession = rememberSession)
                            },
                            onToggleLanguage = { staffViewModel.toggleLanguage() },
                            onToggleTheme = { staffViewModel.toggleTheme() }
                        )
                    }
                }
                StaffWorkspacePhase.MFA_REQUIRED -> {
                    StaffMfaScreen(
                        uiState = uiState,
                        onRetryWithMfa = { code, isRecovery ->
                            staffViewModel.retryWithMfa(codeOverride = code, isRecovery = isRecovery)
                        },
                        onSetMfaMode = { staffViewModel.setMfaMode(it) },
                        onBackToSignIn = { staffViewModel.logout() }
                    )
                }
                StaffWorkspacePhase.COMPANY_SELECTION -> {
                    StaffCompanySelectScreen(
                        uiState = uiState,
                        onSelectCompany = { companyId ->
                            staffViewModel.selectCompany(companyId)
                        },
                        onCancel = { staffViewModel.cancelCompanySelection() }
                    )
                }
                StaffWorkspacePhase.READ_READY -> {
                    if (readyState != null && transport != null && identity != null) {
                        var loadAttempt by remember(identity) { androidx.compose.runtime.mutableIntStateOf(0) }
                        val repositoryLoad by androidx.compose.runtime.key(identity, loadAttempt) {
                            androidx.compose.runtime.produceState<Result<TraderWorkspace.Entry>?>(
                                initialValue = null
                            ) {
                                val retained = workspace.entry
                                if (retained != null) {
                                    value = Result.success(retained)
                                } else {
                                    openWorkspaceRepository(
                                        context.applicationContext, identity.coordinator, staffViewModel::getCoordinator,
                                        readyState, identity.generation, transport, configuredOrigin, allowHttpLoopback,
                                        onDenied = {
                                            staffViewModel.merchantRequestDenied(
                                                identity.coordinator, identity.generation, identity.company.value
                                            )
                                        }
                                    ) { result ->
                                        value = result.map { repository ->
                                            workspace.install(identity, repository, staffViewModel)
                                        }
                                    }
                                }
                            }
                        }
                        val trader = repositoryLoad?.getOrNull()
                        if (trader == null) {
                            if (repositoryLoad == null) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                            } else {
                                TraderRepositoryLoadFailedScreen(
                                    error = repositoryLoad?.exceptionOrNull(),
                                    lang = uiState.language,
                                    onRetry = { loadAttempt++ },
                                    onSignOut = { staffViewModel.logout() }
                                )
                            }
                            return@Box
                        }

                        ObserveTraderConnectivity(trader.model)
                        Column {
                            if (com.example.BuildConfig.OFFLINE_OWNER_PILOT) {
                                OfflinePilotControls(trader.repository, trader.model)
                            }
                            com.example.ui.assistant.AssistantHost(staffViewModel, true, trader.repository) {
                                SmallTraderApp(traderViewModel = trader.model, onSignOut = {
                                    if (workspace.entry === trader && !staffViewModel.uiState.value.isSubmitting &&
                                        staffViewModel.getCoordinator() === identity.coordinator &&
                                        identity.coordinator.currentGeneration == identity.generation
                                    ) {
                                        staffViewModel.logout()
                                    }
                                })
                            }
                        }
                    } else {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
                StaffWorkspacePhase.LOCKED -> {
                    StaffLockedScreen(
                        reason = uiState.lockedReason,
                        lang = uiState.language,
                        onReAuthenticate = { staffViewModel.logout() }
                    )
                }
                StaffWorkspacePhase.STORAGE_FAILED -> {
                    StaffStorageFailedScreen(
                        message = uiState.storageErrorMessage,
                        lang = uiState.language,
                        onRetry = { staffViewModel.restoreSession() },
                        onReAuthenticate = { staffViewModel.logout() }
                    )
                }
                StaffWorkspacePhase.OFFLINE_ERROR -> {
                    if (com.example.BuildConfig.OFFLINE_OWNER_PILOT) {
                        RestrictedOfflineScreen(configuredOrigin, uiState.language,
                            onRetry = { staffViewModel.restoreSession() }, onLogout = { staffViewModel.logout() })
                    } else StaffOfflineScreen(
                        category = uiState.offlineErrorMessage,
                        lang = uiState.language,
                        onRetry = { staffViewModel.restoreSession() }
                    )
                }
            }
        }
    }
}

internal data class TraderIdentity(
    val coordinator: StaffSessionCoordinator,
    val generation: Long,
    val company: ServerUlid,
    val actor: ServerUlid,
    val device: ClientUuid
)

/** Retain the pair across recreation. Clearing the child store lets TraderViewModel close its repository. */
internal class TraderWorkspace : ViewModel() {
    private val store = ViewModelStore()
    data class Entry(val repository: ProductionTraderRepository, val model: TraderViewModel)
    var entry: Entry? = null
        private set
    private var identity: TraderIdentity? = null

    fun retainOnly(current: TraderIdentity?) {
        if (identity != current || entry?.repository?.isScopeActive() == false) clearTrader()
    }

    fun install(
        current: TraderIdentity,
        repository: ProductionTraderRepository,
        staff: StaffWorkspaceViewModel
    ): Entry {
        check(entry == null)
        val factory = TraderViewModelFactory(repository, staff.uiState.value.language, staff::setLanguage)
        val model = ViewModelProvider.create(store, factory)[TraderViewModel::class]
        identity = current
        return Entry(repository, model).also { entry = it }
    }

    fun clearTrader() {
        entry = null
        identity = null
        store.clear()
    }

    override fun onCleared() = clearTrader()
}

/** Bind identity before suspension. Credentials may rotate inside this generation. */
internal class WorkspaceScope(
    private val original: StaffSessionCoordinator,
    private val coordinator: () -> StaffSessionCoordinator?,
    ready: StaffAuthState.ReadReady,
    private val generation: Long
) : () -> CurrentAuthScope? {
    private val company = ready.bootstrap.companyId
    private val actor = ready.session.actorUlid
    private val device = ready.session.deviceUuid

    override fun invoke(): CurrentAuthScope? {
        val current = original.authState as? StaffAuthState.ReadReady ?: return null
        if (coordinator() !== original || current.bootstrap.companyId != company ||
            current.session.selectedCompanyId != company || current.session.actorUlid != actor ||
            current.session.deviceUuid != device || original.currentGeneration != generation ||
            !original.isScopeActive(generation, company)) return null
        return CurrentAuthScope(company, actor, device, current.session.token, generation, current.session.expiresAtEpochMs)
    }

    fun guardSaleRequests(
        delegate: ReadClientTransport,
        origin: String,
        allowHttpLoopback: Boolean = false,
        onLockFailure: () -> Unit = {},
        onDenied: () -> Unit
    ): ReadClientTransport = object : ReadClientTransport {
        private val validatedOrigin = EndpointSecurity.validateBaseOrigin(origin, allowHttpLoopback)

        override fun execute(request: TransportRequest): TransportResponse {
            val ready = original.authState as? StaffAuthState.ReadReady
            check(ready != null && invoke() != null && extractCompanyIdFromPath(request.path) == company.value &&
                request.headers["Authorization"] == "Bearer ${ready.session.token}" &&
                EndpointSecurity.validateBaseOrigin(request.baseOrigin, allowHttpLoopback) == validatedOrigin)
            val response = delegate.execute(request.copy(baseOrigin = validatedOrigin))
            val revoked = response.statusCode == 403 && membershipRevoked(response.body)
            if (response.statusCode != 401 && !revoked) return response

            // Never forward a late denial to a newer credential's queue.
            check(invoke() != null)
            val result = if (revoked) original.denyMembership(generation, ready)
                else original.denyMerchantRequest(generation, ready)
            check(result !is CoordinatorResult.StaleOperation)
            try {
                // Staff custody is locked before the synchronous bridge writes
                // Room. If the bridge failed, use the retained scope to retry.
                if (result is CoordinatorResult.Error) onLockFailure()
            } finally {
                onDenied()
            }
            // No second Room write is safe once onDenied can tear down this workspace.
            throw SaleWorkspaceLocked()
        }
    }

    // Inspect the status before either merchant decoder handles a malformed denial.
    fun guardMerchantRequests(
        delegate: ReadClientTransport,
        origin: String,
        commands: MerchantCommandStore,
        allowHttpLoopback: Boolean = false,
        onLockFailure: () -> Unit = {},
        onDenied: () -> Unit
    ): ReadClientTransport = object : ReadClientTransport {
        private val validatedOrigin = EndpointSecurity.validateBaseOrigin(origin, allowHttpLoopback)

        override fun execute(request: TransportRequest): TransportResponse {
            // Merchant writes can carry the configured spelling while reads use the validated origin.
            val requestOrigin = EndpointSecurity.validateBaseOrigin(request.baseOrigin, allowHttpLoopback)
            val ready = original.authState as? StaffAuthState.ReadReady
            if (ready == null || requestOrigin != validatedOrigin ||
                extractCompanyIdFromPath(request.path) != company.value ||
                request.headers["Authorization"] != "Bearer ${ready.session.token}" || invoke() == null
            ) return delegate.execute(request)

            val response = delegate.execute(
                if (request.baseOrigin == validatedOrigin) request else request.copy(baseOrigin = validatedOrigin)
            )
            val revoked = response.statusCode == 403 && membershipRevoked(response.body)
            if ((response.statusCode == 401 || revoked) && invoke() != null) {
                val result = if (revoked) original.denyMembership(generation, ready)
                    else original.denyMerchantRequest(generation, ready)
                if (result is CoordinatorResult.StaleOperation) return response
                try {
                    // UI teardown can close Room before the caller regains control.
                    // If persistence fails, SUBMITTED still requires reconciliation.
                    val key = request.headers["Idempotency-Key"]
                    if (request.method != HttpMethod.GET && key != null) {
                        val record = commands.findCommand(company.value, actor.value, device.value, key)
                        if (record != null) commands.transitionStatus(
                            company.value, record.commandId, CommandStatus.SUBMITTED,
                            CommandStatus.UNKNOWN_ACK, "Authentication denied during submission"
                        )
                    }
                } finally {
                    try {
                        // Retry the scoped queue lock even if command persistence failed.
                        if (result is CoordinatorResult.Error) onLockFailure()
                    } finally {
                        onDenied()
                    }
                }
            }
            return response
        }
    }

    fun permitsCapture(
        companyId: com.example.data.mobile.contract.ServerUlid,
        actorId: com.example.data.mobile.contract.ServerUlid,
        deviceId: com.example.data.mobile.contract.ClientUuid
    ): Boolean = companyId == company && actorId == actor && deviceId == device && invoke() != null
}

internal suspend fun openWorkspaceRepository(
    context: android.content.Context,
    coord: StaffSessionCoordinator,
    coordinator: () -> StaffSessionCoordinator?,
    readyState: StaffAuthState.ReadReady,
    generation: Long,
    transport: com.example.data.mobile.readclient.ReadClientTransport,
    configuredOrigin: String,
    allowHttpLoopback: Boolean,
    onDenied: () -> Unit = {},
    publish: (Result<ProductionTraderRepository>) -> Unit
) {
    val authScopeProvider = WorkspaceScope(coord, coordinator, readyState, generation)
    var created: ProductionTraderRepository? = null
    try {
        val loaded = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val db = OutboxDatabase.buildDatabase(context.applicationContext)
            try {
                val leaseStore = OutboxDatabase.withWorkspaceWriter {
                    checkNotNull(authScopeProvider())
                    com.example.data.mobile.offline.SqliteOfflineLeaseStore(context.applicationContext) { db.openHelper.writableDatabase }
                }
                val cryptoEngine = AndroidKeyStoreCryptoEngine()
                val commandStore = RoomMerchantCommandStore(db, cryptoEngine)
                currentCoroutineContext().ensureActive()
                checkNotNull(authScopeProvider())
                val outboxRepo = OutboxRepositoryImpl(database = db, requireLeaseAuthorization = true,
                    leaseAuthority = { lease, event ->
                        authScopeProvider.permitsCapture(lease.companyId, lease.actorId, lease.deviceId) &&
                            leaseStore.authorizesCapture(lease, event)
                    })
                val retryQueueLock: () -> Unit = {
                    outboxRepo.lockQueueOnAuthDenied(
                        readyState.bootstrap.companyId, readyState.session.actorUlid,
                        readyState.session.deviceUuid, "AUTH_DENIED"
                    )
                }
                ProductionTraderRepository.fromReadReady(
                    readReady = readyState,
                    outboxRepository = outboxRepo,
                    transport = authScopeProvider.guardMerchantRequests(
                        transport, configuredOrigin, commandStore, allowHttpLoopback,
                        onLockFailure = retryQueueLock, onDenied = onDenied
                    ),
                    syncTransport = authScopeProvider.guardSaleRequests(
                        transport, configuredOrigin, allowHttpLoopback,
                        onLockFailure = retryQueueLock, onDenied = onDenied
                    ),
                    baseOrigin = configuredOrigin,
                    allowHttpLoopback = allowHttpLoopback,
                    commandStore = commandStore,
                    offlineLeaseStore = leaseStore,
                    authScopeProvider = authScopeProvider,
                    partialPaymentOnline = {
                        val manager = context.applicationContext.getSystemService(android.net.ConnectivityManager::class.java)
                        manager?.getNetworkCapabilities(manager.activeNetwork)
                            ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
                    },
                    onClose = { db.close() }
                ).also { created = it }
            } catch (error: Exception) {
                db.close()
                throw error
            }
        }
        currentCoroutineContext().ensureActive()
        if (authScopeProvider() == null) loaded.close() else publish(Result.success(loaded))
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        created?.close()
        throw cancelled
    } catch (error: Exception) {
        created?.close()
        currentCoroutineContext().ensureActive()
        if (authScopeProvider() != null) publish(Result.failure(error))
    }
}

package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.SmallTraderApp
import com.example.data.mobile.offline.authorizesCapture
import com.example.data.CurrentAuthScope
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.integration.OutboxAuthDenialBridge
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
    var enterRestrictedOffline by remember(uiState.phase) { androidx.compose.runtime.mutableStateOf(false) }

    SmallTraderTheme(
        darkTheme = uiState.isDarkTheme,
        isRtl = uiState.language.isRtl
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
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
                    if (enterRestrictedOffline) RestrictedOfflineScreen(configuredOrigin,
                        onRetry = { enterRestrictedOffline = false; staffViewModel.restoreSession() },
                        onLogout = { enterRestrictedOffline = false; staffViewModel.logout() })
                    else androidx.compose.foundation.layout.Column {
                        if (com.example.BuildConfig.OFFLINE_OWNER_PILOT) androidx.compose.material3.TextButton(
                            onClick = { enterRestrictedOffline = true }) {
                            androidx.compose.material3.Text("Restricted offline capture / البيع دون اتصال بصلاحية محدودة")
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
                    val coord = staffViewModel.getCoordinator()
                    val generation = coord?.currentGeneration
                    val readyState = coord?.authState as? StaffAuthState.ReadReady
                    val transport = coord?.transport
                    if (readyState != null && transport != null && generation != null) {
                        val companyId = readyState.bootstrap.companyId.value
                        val actorId = readyState.session.actorUlid.value
                        val deviceId = readyState.session.deviceUuid.value

                        var loadAttempt by remember(coord, companyId, actorId, deviceId, generation) { androidx.compose.runtime.mutableIntStateOf(0) }
                        val repositoryLoad by androidx.compose.runtime.key(coord, companyId, actorId, deviceId, generation, loadAttempt) {
                            androidx.compose.runtime.produceState<Result<ProductionTraderRepository>?>(
                                initialValue = null
                            ) {
                                openWorkspaceRepository(
                                    context.applicationContext, coord, staffViewModel::getCoordinator,
                                    readyState, generation, transport, configuredOrigin, allowHttpLoopback
                                ) { value = it }
                                // Own the repository even if disposed before the next composition.
                                val opened = value?.getOrNull()
                                awaitDispose { opened?.close() }
                            }
                        }
                        val repository = repositoryLoad?.getOrNull()
                        if (repository == null) {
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

                        val traderViewModel: TraderViewModel = viewModel(
                            key = "trader_${companyId}_${actorId}_${deviceId}_gen_${generation}",
                            factory = TraderViewModelFactory(repository, uiState.language, staffViewModel::setLanguage)
                        )
                        androidx.compose.foundation.layout.Column {
                            if (com.example.BuildConfig.OFFLINE_OWNER_PILOT) {
                                OfflinePilotControls(repository, traderViewModel)
                            }
                            SmallTraderApp(traderViewModel = traderViewModel)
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
                        RestrictedOfflineScreen(configuredOrigin,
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
        return CurrentAuthScope(company, actor, device, current.session.token, generation)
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
                ProductionTraderRepository.fromReadReady(
                    readReady = readyState,
                    outboxRepository = outboxRepo,
                    transport = transport,
                    baseOrigin = configuredOrigin,
                    allowHttpLoopback = allowHttpLoopback,
                    commandStore = commandStore,
                    offlineLeaseStore = leaseStore,
                    authScopeProvider = authScopeProvider,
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

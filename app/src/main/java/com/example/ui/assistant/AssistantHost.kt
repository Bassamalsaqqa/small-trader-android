package com.example.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.BuildConfig
import com.example.data.ProductionTraderRepository
import com.example.data.mobile.assistant.*
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.data.mobile.session.StaffAuthState
import com.example.model.AppLanguage
import com.example.ui.staff.StaffWorkspaceViewModel
import com.example.ui.theme.SmallTraderTheme
import kotlinx.coroutines.*

internal data class PartyHint(val id: String, val label: String, val supplier: Boolean) {
    val role get() = if (supplier) "vendor" else "customer"
    fun question(lang: AppLanguage) = (if (supplier) lang.tr("كم رصيد المورد ", "Balance for supplier ")
        else lang.tr("كم رصيد الزبون ", "Balance for customer ")) + label
}

internal typealias OpenAssistant = (AppLanguage, Boolean, PartyHint?) -> Unit
internal val LocalAssistant = staticCompositionLocalOf<OpenAssistant?> { null }

@Composable
internal fun AssistantButton(lang: AppLanguage, dark: Boolean, party: PartyHint? = null) {
    val open = LocalAssistant.current ?: return
    IconButton(onClick = { open(lang, dark, party) }, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Default.Chat, lang.tr("مساعد التاجر", "Merchant assistant"))
    }
}

@Composable
internal fun AssistantHost(model: StaffWorkspaceViewModel, merchant: Boolean, repository: ProductionTraderRepository? = null, content: @Composable () -> Unit) {
    val coordinator = model.getCoordinator() ?: return content()
    val ready = coordinator.authState as? StaffAuthState.ReadReady ?: return content()
    val transport = coordinator.transport as? OkHttpTransport ?: return content()
    val generation = coordinator.currentGeneration
    val company = ready.bootstrap.companyId
    val session = ready.session
    val directory = LocalContext.current.noBackupFilesDir
    val cache = LocalContext.current.cacheDir
    val photoInterrupted = rememberSaveable(company.value, session.actorUlid.value) { mutableStateOf(false) }
    key(coordinator, generation, ready) {
        val scope = rememberCoroutineScope()
        fun active() = scope.isActive && model.getCoordinator() === coordinator &&
            coordinator.isScopeActive(generation, company) && coordinator.authState === ready
        fun canReadCustomer() = active() && repository != null && repository.companyId == company && repository.actorId == session.actorUlid &&
                        repository.deviceId == session.deviceUuid && ready.bootstrap.staff.id == session.actorUlid &&
                        !repository.customerDirectoryAccess.value.denied && repository.getCurrentSession().canReadCustomerStatement() &&
                        session.expiresAtEpochMs > System.currentTimeMillis()
        fun balanceAccess(role: String): Long? {
            if (!active()) return null
            if (repository == null) return if (merchant) null else 0L
            if (repository.companyId != company || repository.actorId != session.actorUlid || repository.deviceId != session.deviceUuid) return null
            val access = if (role == "customer") repository.customerDirectoryAccess else repository.supplierDirectoryAccess
            return access.value.takeUnless { it.denied }?.revision
        }
        val machine = remember {
            val client = AssistantClient(transport, transport.validatedOrigin, company.value, session.actorUlid.value,
                receiptLifecycle = BuildConfig.ASSISTANT_RECEIPT_LIFECYCLE,
                token = {
                    if (!active() || session.expiresAtEpochMs <= System.currentTimeMillis()) throw AssistantFailure("DENIED")
                    session.token
                }, denied = {
                    coordinator.denyMerchantRequest(generation, ready)
                    model.merchantRequestDenied(coordinator, generation, company.value)
                })
            val recovery = AssistantRecovery(directory, transport.validatedOrigin, session.deviceUuid.value,
                session.actorUlid.value, company.value)
            AssistantSession(client, recovery, ready.bootstrap.baseCurrency,
                merchant && ready.bootstrap.currencyMinorUnits == 2,
                enabled = BuildConfig.ASSISTANT_V2, mediaQualified = BuildConfig.ASSISTANT_MEDIA,
                balanceChoicesEnabled = BuildConfig.ASSISTANT_BALANCE_CHOICES, balanceAccess = ::balanceAccess,
                handoffEnabled = BuildConfig.ASSISTANT_SALE_HANDOFF,
                aliasesEnabled = BuildConfig.ASSISTANT_ALIASES,
                followUpsEnabled = BuildConfig.ASSISTANT_FOLLOW_UPS,
                profilesEnabled = BuildConfig.ASSISTANT_PROFILES, documentsEnabled = BuildConfig.ASSISTANT_DOCUMENTS,
                workflowsEnabled = BuildConfig.ASSISTANT_WORKFLOWS,
                recordsEnabled = BuildConfig.ASSISTANT_RECORDS, updatesEnabled = BuildConfig.ASSISTANT_UPDATES,
                directoriesEnabled = BuildConfig.ASSISTANT_DIRECTORIES,
                quotesEnabled = BuildConfig.ASSISTANT_QUOTES,
                purchasesEnabled = BuildConfig.ASSISTANT_PURCHASES && "purchasing.cost.view" in ready.bootstrap.staff.permissions,
                cataloguePricesEnabled = BuildConfig.ASSISTANT_CATALOGUE_PRICES &&
                    ready.bootstrap.staff.id == session.actorUlid,
                catalogEnabled = BuildConfig.ASSISTANT_CATALOG,
                recordPricePermission = "sales.invoice.change_price" in ready.bootstrap.staff.permissions,
                draftsEnabled = BuildConfig.ASSISTANT_DRAFTS,
                openingsEnabled = BuildConfig.ASSISTANT_OPENINGS,
                postingScope = PostingScope(ready.bootstrap.walkInCustomerId.value, ready.bootstrap.defaultWarehouse.id.value,
                    ready.bootstrap.defaultWarehouse.code),
                postingEnabled = BuildConfig.ASSISTANT_POSTING,
                receivingEnabled = BuildConfig.ASSISTANT_RECEIVING,
                staffEnabled = BuildConfig.ASSISTANT_STAFF,
                payrollReversalsEnabled = BuildConfig.ASSISTANT_PAYROLL_REVERSALS,
                payrollEnabled = BuildConfig.ASSISTANT_PAYROLL,
                returnsEnabled = BuildConfig.ASSISTANT_RETURNS,
                purchaseReturnsEnabled = BuildConfig.ASSISTANT_PURCHASE_RETURNS,
                statementsEnabled = BuildConfig.ASSISTANT_STATEMENTS,
                sharingStore = if (merchant && repository != null && BuildConfig.ASSISTANT_V2 && BuildConfig.ASSISTANT_PROFILES &&
                    BuildConfig.ASSISTANT_STATEMENTS && BuildConfig.ASSISTANT_SHARING)
                    AssistantRecovery(directory, transport.validatedOrigin, session.deviceUuid.value, session.actorUlid.value,
                        company.value, sharing = true) else null,
                sharingAccess = ::canReadCustomer,
                aliasAccess = ::canReadCustomer,
                staffReportsEnabled = BuildConfig.ASSISTANT_STAFF_REPORTS,
                stockOpeningsEnabled = BuildConfig.ASSISTANT_STOCK_OPENINGS,
                correctionsEnabled = BuildConfig.ASSISTANT_CORRECTIONS,
                recordPermissions = ready.bootstrap.staff.permissions.toSet(),
                inventoryEnabled = BuildConfig.ASSISTANT_INVENTORY,
                amendmentsEnabled = BuildConfig.ASSISTANT_AMENDMENTS,
                amendmentStore = AssistantRecovery(directory, transport.validatedOrigin, session.deviceUuid.value,
                    session.actorUlid.value, company.value, amendments = true),
                draftStore = AssistantRecovery(directory, transport.validatedOrigin, session.deviceUuid.value,
                    session.actorUlid.value, company.value, drafts = true),
                recordStore = AssistantRecovery(directory, transport.validatedOrigin, session.deviceUuid.value,
                    session.actorUlid.value, company.value, records = true))
        }
        var state by remember { mutableStateOf(Workspace()) }
        var displayedAccess by remember { mutableStateOf<BalanceAccess?>(null) }
        fun directoryRevisions() = BalanceAccess(balanceAccess("customer"), balanceAccess("vendor"))
        var language by remember { mutableStateOf<AppLanguage?>(null) }
        var dialogGeneration by remember { mutableStateOf(0L) }
        var dark by remember { mutableStateOf(false) }
        var party by remember { mutableStateOf<PartyHint?>(null) }
        var expired by remember { mutableStateOf(false) }
        fun expire() {
            expired = true
            language = null
            state = Workspace()
        }
        var visibility by remember { mutableStateOf(0L) }
        fun endTurn() {
            visibility++
            if (!state.busy) {
                if (machine.history != null) machine.abandonSalesRead()
                if (machine.statements.history != null) machine.closeStatement()
                machine.discardSalesTurn()
                machine.discardBalanceList()
            }
            if (!state.busy && state.aliases.choice != null) machine.closeStatement()
            if (state.history != null) state = state.copy(card = null, prompt = null, balanceCode = null, balanceRole = null, history = null)
            if (state.statements.history != null) state = state.copy(statements = state.statements.reset(), sharing = if (state.busy) SharingState() else machine.sharingState)
            state = state.copy(salesTurn = null, balances = null, aliases = state.aliases.reset())
        }
        val continuity = state.history ?: state.statements.history
        LaunchedEffect(continuity, state.busy) {
            if (continuity != null && !state.busy) {
                delay((continuity.deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                if (!state.busy && (state.history === continuity || state.statements.history === continuity)) endTurn()
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { endTurn() }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            if (!active() || System.currentTimeMillis() >= session.expiresAtEpochMs) expire()
        }
        LaunchedEffect(session.expiresAtEpochMs) {
            delay((session.expiresAtEpochMs - System.currentTimeMillis()).coerceAtLeast(0L))
            expire()
        }
        fun run(task: AssistantSession.() -> Unit) {
            if (expired || state.busy || !active()) return
            val generation = dialogGeneration
            val visible = visibility
            val startedAccess = directoryRevisions()
            state = state.copy(busy = true, error = null, withdrawn = null)
            scope.launch {
                var error = withContext(Dispatchers.IO) {
                    try {
                        machine.task()
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: AssistantFailure) {
                        if (e.code == "DENIED") machine.clear()
                        e.code
                    } catch (_: Exception) {
                        "UNAVAILABLE"
                    }
                }
                if (!expired && active()) {
                    if (language == null || generation != dialogGeneration) {
                        machine.closeStatement()
                    }
                    if (visible != visibility || language == null) {
                        machine.abandonSalesRead()
                        machine.discardBalanceList()
                        if (state.aliases.enabled || machine.statements.history != null) machine.closeStatement()
                    }
                    if (machine.balanceList != null || machine.card?.optional("metric") == "record.balance") {
                        displayedAccess = startedAccess
                        error = machine.checkBalanceAccess(startedAccess, directoryRevisions()) ?: error
                    }
                    if (!canReadCustomer()) machine.restrictShortcuts()
                    state = Workspace(machine.actions, machine.card, machine.pending != null, machine.stale, false, error,
                        machine.retryReview, BuildConfig.ASSISTANT_V2, machine.profiles, machine.prompt, machine.paused,
                        machine.workflows, machine.form, machine.pending?.takeIf { it.workflow }?.moneyAction(), machine.canDiscoverWork,
                        ready.bootstrap.approvedCashAccount.takeIf { it.currency == "ILS" }?.name.orEmpty(), machine.revisionLost, machine.documentStatus,
                        machine.canWithdrawWhilePending, machine.withdrawals, machine.takeWithdrawalNotice(), machine.recordState, machine.statements, machine.sharingState, machine.salesTurn, machine.aliases, machine.balanceList, machine.canSwitch, machine.uncertainSwitch, machine.balanceCode, machine.balanceRole, machine.history, machine.negotiatedHistory)
                } else {
                    language = null
                    state = Workspace()
                }
            }
        }
        LaunchedEffect(machine) {
            run { open() }
            if (BuildConfig.ASSISTANT_MEDIA) withContext(Dispatchers.IO) {
                pruneAssistantMedia(cache, System.currentTimeMillis())
            }
        }
        val launcher: OpenAssistant? = if (!expired && (state.sharing.active || state.records.action != null || state.records.actions.isNotEmpty() || state.pending || state.workflows.isNotEmpty() || state.card != null || state.profiles != null || state.actions.isNotEmpty() ||
            (state.canReload && BuildConfig.ASSISTANT_V2))) {
            { lang, night, hint ->
                if (active()) {
                    party = hint?.takeIf { state.card == null && !state.pending && "record.balance" in state.actions }
                    dark = night
                    language = lang
                }
            }
        } else null
        CompositionLocalProvider(LocalAssistant provides launcher, content = content)
        fun dismiss() {
            photoInterrupted.value = false
            dialogGeneration++
            endTurn()
            language = null
            if (!state.busy) machine.closeStatement()
            state = state.copy(withdrawn = null, statements = state.statements.reset(), sharing = if (state.busy) SharingState() else machine.sharingState)
        }
        language?.let { lang ->
            Dialog(onDismissRequest = ::dismiss,
                properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
                SmallTraderTheme(darkTheme = dark, isRtl = lang.isRtl, navyHeader = true) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        val page = state.statements
                        val access = repository?.customerDirectoryAccess?.collectAsState()?.value
                        val supplier = repository?.supplierDirectoryAccess?.collectAsState()?.value
                        val balanceVisible = state.balances != null || state.card?.optional("metric") == "record.balance"
                        val observed = if (repository == null) directoryRevisions() else BalanceAccess(
                            access?.takeUnless { it.denied }?.revision, supplier?.takeUnless { it.denied }?.revision)
                        val revokedBalance = page.history?.let { it.revision != observed.customer } == true || balanceVisible &&
                            displayedAccess?.permits(state.balances?.role ?: state.balanceRole, observed) != true
                        val revoke = state.aliases.memory != null && !canReadCustomer()
                        LaunchedEffect(access, state.sharing.active, revoke, revokedBalance) {
                            if (revokedBalance) {
                                if (!state.busy) machine.abandonSalesRead()
                                dismiss()
                                state = state.copy(card = null, prompt = null, balanceCode = null, balanceRole = null, history = null)
                            }
                            if (revoke) {
                                if (!state.busy) machine.restrictShortcuts()
                                if (!balanceVisible || revokedBalance) dismiss()
                                state = state.copy(aliases = AliasState(enabled = true))
                            }
                            if (access?.denied == true && state.sharing.active) dismiss()
                        }
                        if (revokedBalance || revoke || access?.denied == true && state.sharing.active) return@Surface
                        val review: StatementReview? = if (merchant && repository != null && access?.denied == false &&
                            repository.companyId == company && repository.actorId == session.actorUlid &&
                            repository.deviceId == session.deviceUuid && ready.bootstrap.staff.id == session.actorUlid &&
                            repository.getCurrentSession().canReadCustomerStatement() &&
                            page.canReviewCustomer(ready.bootstrap.staff.permissions.toSet()) && !state.paused && !state.busy
                        ) remember(repository, access, page, dialogGeneration) {
                            val opened = dialogGeneration
                            suspend fun read(): ReviewedStatement {
                                fun authorized() = active() && !expired && language != null && opened == dialogGeneration &&
                                    state.statements === page && !state.busy && !state.paused &&
                                    page.history?.current(android.os.SystemClock.elapsedRealtime(), balanceAccess("customer")) != false &&
                                    repository.customerDirectoryAccess.value == access &&
                                    repository.getCurrentSession().canReadCustomerStatement() &&
                                    System.currentTimeMillis() < session.expiresAtEpochMs
                                check(authorized())
                                val result = withContext(Dispatchers.Default) {
                                    page.readCustomerReview(repository::getCustomerStatement)
                                }
                                check(authorized())
                                return result
                            }
                            suspend { read() }
                        } else null
                        val codes = rememberSaleCodes(state, repository, company.value, ready.bootstrap.defaultWarehouse.id.value,
                            access?.denied == false && "customers.view" in ready.bootstrap.staff.permissions) {
                            merchant && active() && repository != null && repository.actorId == session.actorUlid &&
                                repository.deviceId == session.deviceUuid && ready.bootstrap.staff.id == session.actorUlid &&
                                System.currentTimeMillis() < session.expiresAtEpochMs
                        }
                        CompositionLocalProvider(LocalSaleCodes provides codes, LocalPhotoInterrupted provides photoInterrupted) {
                            AssistantScreen(lang, ready.bootstrap.companyName, ready.bootstrap.staff.name, state, ::run, party, review, ::dismiss)
                        }
                    }
                }
            }
        }
    }
}

internal data class Workspace(
    val actions: List<String> = emptyList(), val card: Json? = null,
    val pending: Boolean = false, val stale: Boolean = false,
    val busy: Boolean = false, val error: String? = null,
    val retryReview: Json? = null, val enabled: Boolean = true, val profiles: Json? = null,
    val prompt: String? = null, val paused: Boolean = false,
    val workflows: List<MoneyAction> = emptyList(), val form: MoneyForm? = null,
    val pendingWork: MoneyAction? = null, val workEnabled: Boolean = false, val cashAccount: String = "",
    val revisionLost: Boolean = false, val documentStatus: DocumentStatus? = null,
    val canWithdrawWhilePending: Boolean = false, val withdrawals: List<Json>? = null,
    val withdrawn: String? = null, val records: RecordState = RecordState(),
    val statements: StatementState = StatementState(),
    val sharing: SharingState = SharingState(),
    val salesTurn: SalesTurn? = null,
    val aliases: AliasState = AliasState(),
    val balances: BalanceList? = null,
    val canSwitch: Boolean = false, val uncertainSwitch: Boolean = false, val balanceCode: String? = null, val balanceRole: String? = null,
    val history: CustomerHistory? = null, val historyEnabled: Boolean = false
) {
    val canReload get() = error != null && error != "DENIED" && error != "STOPPED"
}

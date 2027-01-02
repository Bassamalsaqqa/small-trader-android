package com.example.data.mobile.assistant

import android.os.SystemClock
import com.example.data.mobile.readclient.http.HttpTransportException
import java.io.IOException
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.StrictJsonString

/** Called serially off the UI thread. Only confirm() can send an approval. */
internal class AssistantSession(
    private val api: AssistantClient,
    private val store: Recovery,
    private val currency: String,
    private val allowSale: Boolean,
    private val enabled: Boolean = true,
    private val mediaQualified: Boolean = false,
    private val profilesEnabled: Boolean = false,
    private val documentsEnabled: Boolean = false,
    private val workflowsEnabled: Boolean = false,
    private val recordsEnabled: Boolean = false,
    private val updatesEnabled: Boolean = false,
    private val directoriesEnabled: Boolean = false,
    private val quotesEnabled: Boolean = false,
    private val purchasesEnabled: Boolean = false,
    private val catalogEnabled: Boolean = false,
    private val inventoryEnabled: Boolean = false,
    amendmentsEnabled: Boolean = false,
    amendmentStore: Recovery? = null,
    draftsEnabled: Boolean = false,
    draftStore: Recovery? = null,
    recordStore: Recovery? = null,
    postingScope: PostingScope? = null,
    postingEnabled: Boolean = false,
    receivingEnabled: Boolean = false,
    private val openingsEnabled: Boolean = false,
    private val staffEnabled: Boolean = false,
    private val payrollReversalsEnabled: Boolean = false,
    private val payrollEnabled: Boolean = false,
    private val returnsEnabled: Boolean = false,
    purchaseReturnsEnabled: Boolean = false,
    private val statementsEnabled: Boolean = false,
    private val staffReportsEnabled: Boolean = false,
    private val stockOpeningsEnabled: Boolean = false,
    private val correctionsEnabled: Boolean = false,
    recordPermissions: Set<String> = emptySet(),
    recordPricePermission: Boolean = false,
    cataloguePricesEnabled: Boolean = false,
    sharingStore: Recovery? = null,
    sharingAccess: () -> Boolean = { false },
    private val aliasesEnabled: Boolean = false,
    private val aliasAccess: () -> Boolean = { false },
    followUpsEnabled: Boolean = false,
    balanceChoicesEnabled: Boolean = false,
    private val balanceAccess: (String) -> Long? = { 0L },
    private val handoffEnabled: Boolean = false,
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val sharing = sharingStore?.let { StatementSharing(api, it, recordPermissions, elapsed, sharingAccess) }
    val sharingState get() = sharing?.state ?: SharingState()

    private fun checkHistoryAccess() {
        val turn = statements.history ?: return
        if (!turn.current(elapsed(), balanceAccess("customer"))) {
            closeStatement()
            throw AssistantFailure("RESELECT_BALANCE")
        }
    }

    fun reviewSharing(selection: StatementState) {
        checkHistoryAccess()
        check(enabled && !paused && statements === selection && pending == null && card == null && recordState.action == null)
        val flow = checkNotNull(sharing)
        try {
            flow.review(selection)
            checkHistoryAccess()
        } catch (failure: AssistantFailure) {
            if (!failure.scopedDenial) throw failure
            // A closed refusal can mean missing consent or revoked access. Reauthorize both reads.
            val page = checkNotNull(selection.result)
            try {
                flow.discover()
                check(flow.state.available)
                val request = checkNotNull(selection.query).request(page.require("page").asInt(), checkNotNull(selection.partyId), uuid())
                val reply = api.statement(Statement.Read, request)
                reply.card.verifyStatement(recordJson(request + ("protocol_version" to 1)), reply.started, reply.observed)
                check(reply.card.obj("party") == page.obj("party"))
                statements = selection.copy(result = reply.card)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                throw failure
            }
            throw AssistantFailure("NO_SIMULATION")
        }
    }

    fun approveSharing(review: Json) {
        checkHistoryAccess()
        check(enabled && !paused && statements.result != null)
        checkNotNull(sharing).approve(review)
    }

    fun cancelSharing() {
        val flow = checkNotNull(sharing)
        val review = flow.state.review ?: return
        if (negotiatedHistory) stopCustomerReview(review, changeCustomer = false) else flow.cancel()
    }

    fun stopCustomerReview(review: Json, changeCustomer: Boolean) {
        val flow = checkNotNull(sharing)
        check(negotiatedHistory && flow.state.review === review)
        val previous = statements
        try {
            flow.stop(review)
        } finally {
            if (flow.state.review == null) statements = statements.reset()
        }
        check(flow.state.receipt?.str("state") == "not_simulated")
        flow.finish()
        if (changeCustomer) {
            statements = statements.copy(query = previous.query?.copy(code = ""))
        } else if (previous.result != null && balanceAccess("customer") != null) {
            statements = previous.copy(result = null)
            showStatement(checkNotNull(previous.query))
        }
        flow.discover()
    }
    fun reconcileSharing() = checkNotNull(sharing).reconcile()

    fun finishSharing() {
        checkNotNull(sharing).finish()
        open()
    }

    private val shortcuts = CustomerAliases(api, aliasAccess)
    val aliases get() = shortcuts.state
    private var aliasMode: String? = null

    private fun requireAliasAccess() {
        check(aliases.enabled && profiles != null && card == null && pending == null &&
            recordState.action == null && !sharingState.active && form == null)
    }

    fun restrictShortcuts() {
        if (!aliases.enabled || aliases.memory == null) return
        shortcuts.restrict()
        if (statements.query?.metric == "customers.statement") closeStatement()
    }

    fun findShortcut(name: String, deleting: Boolean = false) {
        requireAliasAccess()
        check(statements.query == null && statements.search == null)
        shortcuts.find(name, deleting)
    }

    fun requestForget(text: String) {
        val previous = aliases.choice
        val name = ForgetShortcut.resolve(text, previous?.name)
        if (previous != null && previous.name == name) {
            shortcuts.reviewForget(previous)
        } else findShortcut(name, true)
    }

    fun forgetShortcut(previous: AliasChoice) {
        requireAliasAccess()
        shortcuts.forget(previous)
    }

    fun saveShortcut(input: String, selection: StatementState) {
        requireAliasAccess()
        check(!paused && selection === statements)
        shortcuts.save(input, checkNotNull(selection.result))
    }

    fun selectShortcut(previous: AliasChoice, query: StatementQuery) {
        requireAliasAccess()
        check(!paused && query.metric == "customers.statement" && query.metric in statements.metrics)
        val match = shortcuts.confirmChoice(previous)
        require(query.code == match.str("party_code"))
        statements = statements.reset().copy(query = query, partyId = match.obj("party").str("id"))
        try {
            check(aliasAccess())
            showStatement(query)
            check(aliasAccess())
            require(statements.result?.obj("party") == match.obj("party"))
        } catch (e: Exception) {
            closeStatement()
            throw e
        }
    }

    private val offerHandoff = handoffEnabled && workflowsEnabled && recordsEnabled && postingEnabled &&
        draftsEnabled && postingScope != null && RecordAction.CreditSale.canPostDraft(recordPermissions)
    private var negotiatedHandoff = false
    private var switching: Body? = null
    val uncertainSwitch get() = switching != null
    val canSwitch get() = negotiatedHandoff && !stale && pending == null && card?.let {
        it.str("kind") == "review" && recordSession?.canHandoff(it) == true
    } == true

    private val grants = recordPermissions
    private val offerChoices = balanceChoicesEnabled && "ai.assistant.use" in grants
    private val offerHistory = offerChoices && grants.containsAll(historyPermissions)
    var negotiatedHistory = false
        private set
    var history: CustomerHistory? = null
        private set

    private fun historyFor(reply: Reply, revision: Long?, selectedCode: String? = null): CustomerHistory? {
        val payment = reply.lastPayment ?: return null
        check(negotiatedHistory && revision != null && balanceAccess("customer") == revision)
        require(reply.balanceRole == "customer" && reply.card.str("currency") == currency)
        require(selectedCode == null || reply.customerCode == null || selectedCode == reply.customerCode)
        return CustomerHistory(payment, reply.customerCode, reply.card.obj("record"), currency, revision,
            elapsed() + HISTORY_DURATION)
    }

    fun previousCustomerMonth(turn: CustomerHistory, changeCustomer: Boolean = false) {
        check(history === turn && card?.obj("record") == turn.customer && !paused && pending == null)
        abandonSalesRead()
        check("customers.statement" in statements.metrics)
        fun valid() = turn.current(elapsed(), balanceAccess("customer"))
        if (!valid()) throw AssistantFailure("RESELECT_BALANCE")
        val fresh = api.statement(Statement.Capabilities)
        check(valid() && "customers.statement" in fresh.card.strings("metrics"))
        val code = if (changeCustomer) null else turn.code
        val query = previousStatement(checkNotNull(fresh.shopDate), code.orEmpty(), turn.currency)
        statements = statements.reset().copy(query = query, partyId = if (code == null) null else turn.customer.str("id"))
        if (code == null) return
        statements = statements.copy(history = turn)
        try {
            showStatement(query)
            check(valid() && statements.result?.obj("party") == turn.customer)
        } catch (e: Exception) {
            statements = statements.reset()
            throw e
        }
    }

    private var negotiatedChoices = false
    private var selection: BalanceSelection? = null
    private var choiceRevision: Long? = null
    var balanceRole: String? = null
        private set
    var balanceCode: String? = null
        private set
    val balanceList get() = selection?.visible

    fun discardBalanceList() { selection = null }

    // Check the snapshot taken before dispatch again before exposing any answer.
    fun checkBalanceAccess(started: BalanceAccess, current: BalanceAccess): String? {
        val role = balanceList?.role ?: balanceRole
        if (started.permits(role, current)) return null
        discardBalanceList()
        abandonSalesRead()
        return if (role == null) "SELECT_BALANCE_RECORD" else "RESELECT_BALANCE"
    }

    fun chooseBalance(list: BalanceList, option: BalanceOption) {
        val current = checkNotNull(selection)
        check(current.visible === list)
        discardBalanceList()
        try {
            check(negotiatedChoices && card == null && !paused && "record.balance" in actions)
            requireProfile(Profile.Ask)
            val revision = checkNotNull(choiceRevision)
            check(balanceAccess(list.role) == revision)
            val reply = current.select(api, option, elapsed())
            check(balanceAccess(list.role) == revision)
            check(elapsed() < list.deadline)
            val turn = historyFor(reply, revision, option.code)
            accept(reply, null, list.role)
            history = turn
            balanceCode = turn?.code ?: option.code
            prompt = current.question
        } catch (e: Exception) {
            negotiatedChoices = false
            if (e is kotlinx.coroutines.CancellationException || e is AssistantFailure && e.code == "DENIED" && !e.scopedDenial) throw e
            throw AssistantFailure("RESELECT_BALANCE")
        }
    }

    private val offerFollowUps = followUpsEnabled && recordPermissions.containsAll(listOf("ai.assistant.use", "reports.sales.view"))
    private var negotiatedFollowUps = false
    var salesTurn: SalesTurn? = null
        private set

    fun discardSalesTurn() { salesTurn = null }

    // Called after serialized work completes if its dialog lost visibility while reading.
    fun abandonSalesRead() {
        discardSalesTurn()
        history = null
        balanceRole = null
        balanceCode = null
        if (card?.optional("metric") == "record.balance" ||
            (card?.optional("metric") == "sales.summary" && card?.optional("kind") == "insight")) {
            card = null
            prompt = null
        }
    }

    private val cataloguePrices = cataloguePricesEnabled && "ai.assistant.use" in recordPermissions &&
        ("inventory.stock.view" in recordPermissions || "inventory.product.manage" in recordPermissions)
    private val recordSession = recordStore?.let { RecordSession(api, it, recordPricePermission,
        draftStore, draftsEnabled && recordsEnabled && canDiscoverWork, amendmentStore,
        amendmentsEnabled && purchasesEnabled && recordsEnabled && canDiscoverWork, recordPermissions, postingEnabled, receivingEnabled, postingScope, purchaseReturnsEnabled, elapsed) }
    val records get() = checkNotNull(recordSession)
    val recordState get() = recordSession?.state ?: RecordState()

    fun finishRecord() {
        records.finish()
        open()
    }

    private val acknowledged = mutableMapOf<String, Json>()
    var prompt: String? = null
        private set
    var paused = false
        private set
    val canWithdrawWhilePending get() = enabled && profilesEnabled && pending != null
    var withdrawals: List<Json>? = null
        private set
    var profiles: Json? = null
        private set
    var workflows = emptyList<MoneyAction>()
        private set
    var form: MoneyForm? = null
        private set
    var actions = emptyList<String>()
        private set
    var documentStatus: DocumentStatus? = null
        private set
    var card: Json? = null
        private set
    var pending: Json? = null
        private set
    var stale = false
        private set
    private data class Revision(val parent: Json, val input: MoneyForm, val payload: Body)
    private var revision: Revision? = null
    val revisionLost get() = revision != null
    private var retained: Pair<Json, Body>? = null
    var retryReview: Json? = null
        private set
    private var anchor = 0L
    private var received = 0L

    fun open() {
        check(card == null)
        pending = store.read()
        if (pending != null || recordSession?.restore() == true || sharing?.restore() == true || !enabled) return
        capabilities()
    }

    private fun capabilities() {
        discardBalanceList()
        history = null
        balanceRole = null
        balanceCode = null
        discardSalesTurn()
        recordSession?.clear()
        statements = StatementState(currency = currency)
        shortcuts.clear()
        profiles = null
        workflows = emptyList()
        actions = emptyList()
        if (!enabled) return
        paused = false
        negotiatedHandoff = false
        var reply = try {
            api.post(Endpoint.Capabilities, mapOf("card_versions" to listOf(1)), saleHandoff = offerHandoff)
                .also { negotiatedHandoff = offerHandoff && it.saleHandoff }
        } catch (e: AssistantFailure) {
            if (!(profilesEnabled && e.code == "STOPPED") &&
                !(e.scopedDenial && (profilesEnabled || canDiscoverWork))) throw e
            paused = e.code == "STOPPED"
            null
        }
        val work = try {
            if (canDiscoverWork && !paused) workGrants() else emptyList()
        } catch (e: AssistantFailure) {
            if (e.code != "STOPPED" || !profilesEnabled) throw e
            paused = true
            reply = null
            emptyList()
        }
        val profileReply = try {
            for (profile in RecordProfile.entries) {
                if (paused || !canDiscoverWork || !recordsEnabled) break
                // Draft editing is discovered only from a current saved receipt.
                if (profile == RecordProfile.Posting || profile == RecordProfile.Receiving) continue
                if (profile == RecordProfile.Drafts || profile == RecordProfile.Amendments) continue
                if (profile == RecordProfile.Staff && !staffEnabled) continue
                if (profile == RecordProfile.PayrollReversal && !(payrollEnabled && payrollReversalsEnabled)) continue
                if (profile == RecordProfile.Payroll && !payrollEnabled) continue
                if (profile == RecordProfile.Returns && !returnsEnabled) continue
                if (profile == RecordProfile.Openings && !openingsEnabled) continue
                if (profile == RecordProfile.StockOpenings && !(inventoryEnabled && stockOpeningsEnabled)) continue
                if (profile == RecordProfile.Corrections && !(inventoryEnabled && correctionsEnabled)) continue
                if (profile == RecordProfile.Inventory && !inventoryEnabled) continue
                if (profile == RecordProfile.Change && !updatesEnabled) continue
                if (profile == RecordProfile.Directories && !directoriesEnabled) continue
                if (profile == RecordProfile.Quotes && !quotesEnabled) continue
                if (profile == RecordProfile.Purchases && !purchasesEnabled) continue
                if (profile == RecordProfile.Catalog && !catalogEnabled) continue
                try {
                    records.discover(profile)
                } catch (e: AssistantFailure) {
                    if (e.code == "STOPPED") {
                        records.clear()
                        paused = true
                        reply = null
                    } else if (!e.scopedDenial && e.code !in setOf("UNAVAILABLE", "RATE_LIMITED")) throw e
                } catch (e: HttpTransportException) {
                    if (e.category !in setOf(HttpTransportException.CATEGORY_NETWORK_IO, HttpTransportException.CATEGORY_TIMEOUT,
                            HttpTransportException.CATEGORY_READ_TIMEOUT, HttpTransportException.CATEGORY_CONNECT_TIMEOUT)) throw e
                } catch (_: IOException) {
                    // Optional discovery outage. Existing actions retain only their own grants.
                }
            }
            if (profilesEnabled) readProfiles() else null
        } catch (e: Exception) {
            recordSession?.clear()
            throw e
        }
        profileReply?.let { result ->
            if (!paused && statementsEnabled) {
                val trade = if (permittedStatements.isEmpty()) emptyList() else discoverMetrics(permittedStatements) {
                    api.statement(Statement.Capabilities).card
                }
                if ("customers.statement" in trade && sharing != null) optionalDiscovery { sharing.discover() }
                var discovery: Json? = null
                val staff = if (!payrollReports) emptyList() else discoverMetrics(listOf(PAYROLL_STATEMENT)) {
                    api.staffReport(StaffReport.Capabilities).card.also { discovery = it }
                }
                statements = statements.copy(metrics = trade + staff, staffScope = discovery.takeIf { staff.isNotEmpty() })
            }

            if (reply == null) {
                val grants = result.strings("actions")
                require(grants.all { it in setOf("consent", "forget", "ask", "media/review", "media/accept") })
                if (paused) require(grants.all { it == "consent" || it == "forget" })
                paused = paused || (statements.metrics.isEmpty() && "ask" !in grants && work.isEmpty() && recordState.actions.isEmpty())
            }
            shortcuts.discover(aliasMode, result, !paused && "customers.statement" in statements.metrics)
            profiles = result
        }
        if (!paused) workflows = work
        if (reply == null) return
        actions = reply.card.strings("actions").filter {
            when (it) {
                "sale.cash.partial" -> allowSale
                "media.prepare" -> mediaQualified && profiles?.let {
                    it.permitsMedia("audio") || (documentsEnabled && it.permitsMedia("vision"))
                } == true
                else -> true
            }
        }
    }

    val canDiscoverWork get() = workflowsEnabled && enabled && allowSale && currency == "ILS"

    private fun workGrants(): List<MoneyAction> {
        check(canDiscoverWork)
        return try {
            api.work(Workflow.Capabilities).card.strings("actions").map { MoneyAction.from(it) }
        } catch (e: AssistantFailure) {
            if (!e.scopedDenial && e.code !in setOf("UNAVAILABLE", "RATE_LIMITED")) throw e
            emptyList()
        } catch (e: HttpTransportException) {
            if (e.category !in setOf(HttpTransportException.CATEGORY_NETWORK_IO, HttpTransportException.CATEGORY_TIMEOUT,
                    HttpTransportException.CATEGORY_READ_TIMEOUT, HttpTransportException.CATEGORY_CONNECT_TIMEOUT)) throw e
            emptyList()
        } catch (_: IOException) {
            emptyList()
        }
    }

    fun prepareShort(statement: ShortCashStatement) {
        check(canDiscoverWork && statement.action in workflows && card == null && revision == null)
        check(pending == null && store.read() == null)
        val reply = api.work(Workflow.Prepare, mapOf("request_key" to uuid(), "text" to statement.text))
        if (reply.shopDate == null) throw AssistantFailure("STALE_REVIEW")
        acceptWork(reply, statement.resolvedForm(reply.card), null)
        prompt = statement.text
    }

    fun prepareWork(input: MoneyForm, arabic: Boolean, parent: Json? = null) {
        check(canDiscoverWork && card === parent && revision == null)
        val prior = pending
        if (prior != null) {
            check(prior.workflow && parent != null && parent.workflow && parent.str("state") == "known_absent")
            check(prior.moneyAction() == input.action && store.read() == prior)
            workflows = workGrants()
        } else {
            check(store.read() == null)
            if (parent != null) check(parent.str("kind") == "work_review" && parent.moneyAction() == input.action)
        }
        check(input.action in workflows)
        val text = requireNotNull(input.instruction(arabic))
        val payload = mapOf("request_key" to uuid(), "text" to text)
        if (parent != null) {
            stale = true
            retryReview = null
            retained = null
        }
        if (parent == null) {
            acceptWork(api.work(Workflow.Prepare, payload), input, null)
        } else {
            revision = Revision(parent, input, parent.parent() + payload)
            recoverRevision()
        }
    }

    /** A lost reply may have rotated the review. Only replay its exact non-posting revision. */
    fun recoverRevision() {
        val attempt = checkNotNull(revision)
        check(canDiscoverWork && card === attempt.parent && stale && store.read() == pending)
        val reply = try {
            api.work(Workflow.Revise, attempt.payload)
        } catch (e: AssistantFailure) {
            if (e.code in setOf("CANNOT_PREPARE", "STALE_REVIEW", "CONFLICT")) revision = null
            throw e
        }
        acceptWork(reply, attempt.input, attempt.parent)
        revision = null
    }

    private fun acceptWork(reply: Reply, input: MoneyForm, parent: Json?) {
        val prior = pending
        val next = reply.card
        require(next.str("kind") == "work_review" && instant(next.str("expires_at")) > reply.observed)
        input.verify(next)
        // Bootstrap does not carry a shop timezone. Reject dates impossible in any UTC offset.
        val day = instant(next.obj("terms").str("date") + "T00:00:00Z")
        require(day <= reply.observed + 14 * 3600000L && day + 86400000L > reply.started - 12 * 3600000L)
        if (parent != null) {
            require(next["operation_ref"] == parent["operation_ref"] && next["review_ref"] != parent["review_ref"] &&
                next["action_ref"] != parent["action_ref"] &&
                next.require("revision").asLong() == parent.require("revision").asLong() + 1)
        }
        if (prior != null) store.replace(prior, null)
        pending = null
        withdrawals = null
        card = next
        form = input
        prompt = null
        stale = false
        anchor = reply.observed
        received = elapsed()
    }

    private fun discoverMetrics(allowed: List<String>, fetch: () -> Json): List<String> =
        optionalDiscovery {
            val scope = fetch()
            require(scope.obj("company")["id"] != scope.obj("actor")["id"])
            scope.strings("metrics").filter { it in allowed }
        }.orEmpty()

    private fun <T> optionalDiscovery(fetch: () -> T): T? =
        try {
            fetch()
        } catch (e: AssistantFailure) {
            if (!e.scopedDenial && e.code !in setOf("UNAVAILABLE", "RATE_LIMITED")) throw e
            null
        } catch (e: HttpTransportException) {
            if (e.category !in setOf(HttpTransportException.CATEGORY_NETWORK_IO, HttpTransportException.CATEGORY_TIMEOUT,
                    HttpTransportException.CATEGORY_READ_TIMEOUT, HttpTransportException.CATEGORY_CONNECT_TIMEOUT)) throw e
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private val payrollReports = staffReportsEnabled && canReadPayroll(recordPermissions)
    private val permittedStatements = statementMetrics(recordPermissions)
    var statements = StatementState(currency = currency)
        private set

    fun findEmployee(prefix: String) {
        check(PAYROLL_STATEMENT in statements.metrics && !paused && pending == null && card == null && recordState.action == null)
        statements = statements.reset()
        require(prefix.reportText(64, 2))
        val key = uuid()
        val result = api.staffReport(StaffReport.Search, mapOf("query" to prefix, "request_key" to key)).card
        result.verifyStaffScope(checkNotNull(statements.staffScope))
        result.verifyStaffSearch(prefix, key)
        statements = statements.copy(search = result)
    }

    fun selectEmployee(match: Json, input: StatementQuery) {
        check(input.metric == PAYROLL_STATEMENT && checkNotNull(statements.search).rows("matches").contains(match))
        statements = statements.reset().copy(query = input.copy(code = match.str("code")),
            partyId = match.str("id"), employeeLabel = match.str("label"))
    }

    fun showStatement(query: StatementQuery, page: Int = 1) {
        checkHistoryAccess()
        val current = statements
        check(query.metric in current.metrics && !paused && pending == null && card == null && recordState.action == null)
        check(current.search == null)
        statements = current.begin(query, page)
        val request = query.request(page, statements.partyId, uuid())
        if (query.metric == PAYROLL_STATEMENT) {
            val reply = api.staffReport(StaffReport.Read, request)
            reply.card.verifyStaffScope(checkNotNull(statements.staffScope))
            reply.verifyPayrollPage(recordJson(request + ("protocol_version" to 1)), statements.employeeLabel)
            val party = reply.card.obj("party")
            statements = statements.copy(result = reply.card, partyId = party.str("id"), employeeLabel = party.str("label"))
            return
        }
        val reply = api.statement(Statement.Read, request)
        reply.card.verifyStatement(recordJson(request + ("protocol_version" to 1)), reply.started, reply.observed)
        checkHistoryAccess()
        statements.history?.let { require(reply.card.obj("party") == it.customer) }
        statements = statements.copy(result = reply.card, partyId = reply.card.obj("party").str("id"))
    }

    fun closeStatement() {
        shortcuts.cancel()
        sharing?.cancel()
        statements = statements.reset()
    }

    private fun readProfiles(): Json? {
        negotiatedChoices = false
        negotiatedHistory = false
        aliasMode = null
        negotiatedFollowUps = false
        val result = try {
            api.profile(Profile.Capabilities, cataloguePrices = cataloguePrices, followUp = offerFollowUps, aliases = aliasesEnabled, balanceChoices = offerChoices,
                history = offerHistory).also {
                negotiatedHistory = offerHistory && it.history
                negotiatedChoices = offerChoices && it.balanceChoices
                if (aliasesEnabled) aliasMode = it.aliases
                negotiatedFollowUps = offerFollowUps && it.followUps
            }.card
        } catch (e: AssistantFailure) {
            if (e.code != "NO_PROFILES" && !e.scopedDenial) throw e
            return null
        }
        require(cataloguePrices || "catalogue.sale-price" !in result.strings("metrics"))
        val choices = result.rows("consent")
        require(choices.distinctBy { it.str("purpose") }.size == choices.size)
        for ((purpose, expected) in acknowledged) {
            val current = choices.singleOrNull { it.str("purpose") == purpose }
            // A stopped account omits withdrawn purposes. Omission grants no capability.
            if (current == null && (paused || !expected.require("allowed").asBoolean())) continue
            require(current != null && current["allowed"] == expected["allowed"] &&
                current["revision"] == expected["revision"])
        }
        return result
    }

    // Never make original-event lookup depend on profile discovery or grant new permissions here.
    fun loadWithdrawals() {
        check(canWithdrawWhilePending && store.read() == pending)
        withdrawals = null
        val current = readProfiles()
        check(store.read() == pending)
        withdrawals = if (current?.allows(Profile.Consent) == true)
            current.rows("consent").filter { it.require("allowed").asBoolean() } else emptyList()
    }

    private fun requireProfile(profile: Profile): Json {
        check(enabled && profilesEnabled && pending == null && store.read() == null)
        return checkNotNull(profiles).also { check(it.allows(profile)) }
    }

    fun workspace() {
        requireProfile(Profile.Workspace)
        check(card == null || card?.str("kind") == "workspace")
        card = null
        val reply = api.profile(Profile.Workspace)
        val items = reply.card.rows("pending")
        require(items.distinctBy { it.str("operation_ref") }.size == items.size)
        require(items.all { instant(it.str("expires_at")) > reply.observed })
        card = reply.card
    }

    fun resume(item: Json) {
        requireProfile(Profile.Handoff)
        requireProfile(Profile.Resume)
        check(card?.str("kind") == "workspace" && card!!.rows("pending").any { it === item })
        card = null
        val ticket = api.profile(Profile.Handoff, item.parent() + ("destination" to "native"))
        require(ticket.card["operation_ref"] == item["operation_ref"] && ticket.card.str("destination") == "native" &&
            instant(ticket.card.str("expires_at")) > ticket.observed)
        val reply = api.profile(Profile.Resume, ticket.card.pick("operation_ref", "handoff_ref"))
        require(reply.card["operation_ref"] == item["operation_ref"] && reply.card["review_ref"] != item["review_ref"] &&
            reply.card.require("revision").asLong() > item.require("revision").asLong())
        // A freshly authorized workspace handoff can recalculate a choice into a review or vice versa.
        require(reply.card["review_ref"] != item["operation_ref"])
        accept(reply, null)
    }

    private var withdrawalNotice: String? = null
    fun takeWithdrawalNotice(): String? = withdrawalNotice.also { withdrawalNotice = null }

    fun consent(item: Json) {
        val recovering = pending != null
        val allowed = !item.require("allowed").asBoolean()
        if (recovering) {
            check(!allowed && canWithdrawWhilePending && store.read() == pending && withdrawals?.any { it === item } == true)
            withdrawals = null
        } else {
            check(card == null && requireProfile(Profile.Consent).rows("consent").any { it === item })
            check(!paused || !allowed)
        }
        recordSession?.clear()
        statements = StatementState(currency = currency)
        shortcuts.clear()
        profiles = null
        workflows = emptyList()
        actions = emptyList()
        val reply = api.profile(Profile.Consent, item.pick("purpose", "revision") + ("allowed" to allowed))
        require(reply.card["purpose"] == item["purpose"] && reply.card["revision"] != item["revision"] &&
            reply.card.require("allowed").asBoolean() == allowed)
        acknowledged[item.str("purpose")] = reply.card
        if (recovering) loadWithdrawals() else capabilities()
        // A successful final withdrawal can legitimately leave no profile endpoint.
        if (!allowed) withdrawalNotice = item.str("purpose")
    }

    fun forget() {
        discardSalesTurn()
        requireProfile(Profile.Forget)
        check(card == null)
        recordSession?.clear()
        statements = StatementState(currency = currency)
        shortcuts.clear()
        profiles = null
        workflows = emptyList()
        actions = emptyList()
        card = api.profile(Profile.Forget).card
    }

    fun followUp(previous: SalesTurn, text: String) {
        val active = salesTurn
        discardSalesTurn()
        if (active !== previous || previous.source !== card || paused || !negotiatedFollowUps) SalesTurn.unavailable()
        card = null
        prompt = null
        val question = previous.resolve(text.trim(), elapsed(), wallClock())
        val grants = requireProfile(Profile.Ask)
        if ("sales.summary" !in grants.strings("metrics")) SalesTurn.unavailable()
        val reply = api.profile(Profile.Ask, mapOf("text" to question), followUp = true)
        require(reply.card.str("kind") == "insight" && reply.card.str("metric") == "sales.summary" &&
            instant(reply.card.str("as_of")) <= reply.observed && previous.matchesCurrency(reply.card))
        card = reply.card
        prompt = question
    }

    fun ask(text: String) {
        discardSalesTurn()
        require(missingFact(text) == null && !ForgetShortcut.matches(text))
        SalesTurn.requireIndependent(text)
        require(!privatePayrollText(text))
        val grants = requireProfile(Profile.Ask)
        check(card == null)
        val prices = cataloguePrices && "catalogue.sale-price" in grants.strings("metrics")
        check(selection == null)
        val choices = negotiatedChoices && !paused && "record.balance" in actions
        val compound = negotiatedHistory && historyQuestion(text)
        val access = when {
            compound -> mapOf("customer" to balanceAccess("customer"))
            choices -> listOf("customer", "vendor").associateWith(balanceAccess)
            else -> emptyMap()
        }
        if (compound) check(!paused && "record.balance" in actions && access["customer"] != null)
        val reply = api.profile(Profile.Ask, mapOf("text" to text), cataloguePrices = prices, balanceChoices = choices,
            history = compound)
        if (reply.card.str("kind") == "balance_choices") {
            check(choices)
            val list = BalanceSelection(text, reply, elapsed(), this.grants, compound)
            val role = list.visible.role
            require(!compound || role == "customer")
            val revision = access[role]
            if (revision == null || balanceAccess(role) != revision) throw AssistantFailure("RESELECT_BALANCE")
            choiceRevision = revision
            selection = list
            return
        }
        if (reply.card.str("kind") != "insight") {
            require(actions.isNotEmpty())
            val turn = historyFor(reply, access["customer"])
            accept(reply, null)
            history = turn
            balanceCode = turn?.code
            prompt = text
            return
        }
        require(reply.card.str("metric") in grants.strings("metrics") && instant(reply.card.str("as_of")) <= reply.observed)
        if (reply.card.str("metric") == "catalogue.sale-price") {
            require(prices)
            reply.card.validateCataloguePrice(currency)
        }
        card = reply.card
        prompt = text
        if (negotiatedFollowUps && !paused) salesTurn = SalesTurn.from(text, reply.card, elapsed(), wallClock(), currency)
    }

    fun media(type: String, bytes: ByteArray) {
        val grants = requireProfile(Profile.MediaReview)
        check(card == null && "media.prepare" in actions)
        val audio = type == "audio/mp4"
        check(if (audio) grants.permitsMedia("audio") else documentsEnabled && type == "image/jpeg" && grants.permitsMedia("vision"))
        val input = api.upload(type, bytes)
        val reply = api.profile(Profile.MediaReview, input - "kind")
        require(reply.card.str("operation_ref") == input["operation_ref"] && instant(reply.card.str("expires_at")) > reply.observed)
        require(reply.card.str("kind") == if (audio) "transcript" else "invoice_document")
        card = reply.card
        anchor = reply.observed
        received = elapsed()
        stale = false
    }

    fun acceptTranscript(parent: Json, text: String) {
        check(requireProfile(Profile.MediaAccept).permitsMedia("audio"))
        check(card === parent && !stale && parent.str("kind") == "transcript" && text.isNotBlank())
        require(validTranscript(parent, text))
        stale = true
        if (anchor + (elapsed() - received) >= instant(parent.str("expires_at"))) throw AssistantFailure("STALE_REVIEW")
        val reply = api.profile(Profile.MediaAccept, parent.parent() + ("text" to text.trim()))
        if (reply.card.str("kind") != "answer") require(reply.card["operation_ref"] == parent["operation_ref"])
        accept(reply, null)
        prompt = text.trim()
    }

    fun turn(input: Body, expectedRecord: String? = null, expectedRole: String? = null) {
        require(expectedRole == null || (expectedRecord != null && expectedRole in setOf("customer", "vendor")))
        check(pending == null && card == null && actions.isNotEmpty() && input["kind"] == "text")
        require(missingFact(input["text"] as String) == null && !ForgetShortcut.matches(input["text"] as String))
        SalesTurn.requireIndependent(input["text"] as String)
        require(!privatePayrollText(input["text"] as String))
        val reply = api.post(Endpoint.Turn, mapOf("request_key" to uuid(), "input" to input))
        if (expectedRecord != null) {
            require(reply.card.str("kind") == "answer" && reply.card.obj("record").str("id") == expectedRecord)
        }
        accept(reply, null, expectedRole)
        prompt = input["text"] as String
    }

    private fun accept(reply: Reply, parent: Json?, selectedRole: String? = null) {
        val next = reply.proposal(parent, actions)
        // Only a server role or an ID-checked selection can identify the directory.
        // The sign of a balance and the wording of the question cannot.
        require(selectedRole == null || reply.balanceRole == null || selectedRole == reply.balanceRole)
        next["terms"]?.let { require(it.asObject().str("currency") == currency) }
        if (pending != null) store.replace(pending, null)
        pending = null
        withdrawals = null
        retained = null
        retryReview = null
        balanceRole = if (next.str("kind") == "answer") selectedRole ?: reply.balanceRole else null
        balanceCode = null
        card = next
        stale = false
        anchor = reply.observed
        received = elapsed()
    }

    fun revise(parent: Json, change: Body) {
        check(!parent.workflow && switching == null)
        val refresh = change["kind"] == "refresh"
        check(parent === card && (refresh || (!stale && pending == null)))
        check(enabled)
        if (pending != null) check(parent.str("state") == "known_absent")
        if (parent.str("kind") == "choice" && !refresh) {
            require(change["kind"] == "choose" && parent.rows("options").any { it.str("choice_ref") == change["choice_ref"] })
        }
        retryReview = null
        retained = null
        stale = true // even a lost revision response may have consumed the old action
        if (refresh) capabilities()
        val request = parent.parent() + mapOf("request_key" to uuid(), "change" to change)
        val reply = api.post(Endpoint.Revise, request)
        if (refresh && parent.str("kind") == "choice") require(reply.card.str("kind") == "choice")
        accept(reply, parent)
    }

    fun switchToCredit(parent: Json) {
        check(parent === card && pending == null && store.read() == null && enabled && !paused)
        val retry = switching
        val request = retry ?: run {
            check(canSwitch && authorized(parent))
            if (anchor + (elapsed() - received) >= instant(parent.str("expires_at"))) {
                stale = true
                throw AssistantFailure("STALE_REVIEW")
            }
            parent.parent() + parent.pick("review_digest") + ("request_key" to uuid())
        }
        stale = true
        switching = request
        val reply = try {
            api.handoff(request)
        } catch (failure: AssistantFailure) {
            if (failure.code in setOf("STALE_REVIEW", "CANNOT_PREPARE", "CONFLICT")) switching = null
            throw failure
        }
        if (reply.card.str("kind") == "receipt") {
            require(reply.documentStatus != null)
            winningReceipt(parent, reply)
        } else {
            records.acceptHandoff(parent, reply)
            card = null
            prompt = null
            stale = false
        }
        switching = null
    }

    private fun winningReceipt(parent: Json, reply: Reply) {
        require(parent.str("kind") in setOf("review", "work_review") && reply.card["operation_ref"] == parent["operation_ref"])
        val command = confirmation(parent, reply.card.str("request_key"), reply.card.str("client_event_id"))
        val record = evidence(parent, command, anchor)
        reply.outcome(record, null)
        store.replace(null, record)
        pending = record
        resolve(reply, record, null)
    }

    fun cancel(parent: Json) {
        check(switching == null)
        check(parent === card && pending == null && revision == null)
        stale = true
        val payload = parent.parent() + ("request_key" to uuid())
        val reply = if (parent.workflow) api.work(Workflow.Cancel, payload) else api.post(Endpoint.Cancel, payload)
        if (reply.card.str("kind") in setOf("receipt", "work_receipt")) {
            // A different channel may have won. Trust only the matching authorized original.
            winningReceipt(parent, reply)
            return
        }
        require(reply.card.str("state") == "cancelled" && reply.card.parent() == parent.parent())
        card = null
        prompt = null
        form = null
        stale = false
    }

    private fun authorized(review: Json) = if (review.workflow)
        review.str("kind") == "work_review" && review.moneyAction() in workflows
    else review.str("kind") == "review" && "sale.cash.partial" in actions

    private fun dispatch(command: Body) = if ("workflow_version" in command)
        api.work(Workflow.Confirm, command) else api.post(Endpoint.Confirm, command)

    fun confirm(review: Json) {
        check(review === card && !stale && pending == null && authorized(review))
        val sent = anchor + (elapsed() - received).coerceAtLeast(0) / 1000 * 1000
        stale = true
        if (sent >= instant(review.str("expires_at"))) throw AssistantFailure("STALE_REVIEW")
        val command = confirmation(review)
        val record = evidence(review, command, sent)
        store.replace(null, record)
        pending = record
        retained = review to command
        card = null
        try {
            resolve(dispatch(command), record, null)
        } catch (e: AssistantFailure) {
            if (e.code == "STALE_REVIEW" && !review.workflow) {
                store.replace(record, null)
                pending = null
                withdrawals = null
                retained = null
                card = review
            }
            throw e
        }
    }

    fun lookup() {
        check(revision == null)
        val record = checkNotNull(pending)
        check(card?.get("state")?.asString() !in terminal)
        retryReview = null
        val lookup = uuid()
        card = null
        val payload = record.event() + ("lookup_id" to lookup)
        val reply = if (record.workflow) api.work(Workflow.Status, payload) else api.post(Endpoint.Status, payload)
        resolve(reply, record, lookup)
    }

    private fun resolve(reply: Reply, record: Json, lookup: String?) {
        val result = reply.outcome(record, lookup)
        check(store.read() == record)
        val state = result.str("state")
        val previous = record["terminal"]?.asString()
        if (previous != null) {
            require(previous == state)
            if (state == "committed") require(record.str("receipt_digest") == CanonicalJsonSerializer.computeDigest(result).value)
        } else if (state in terminal) {
            val fields = record.properties.toMutableMap()
            fields["terminal"] = StrictJsonString(state)
            if (state == "committed") fields["receipt_digest"] = StrictJsonString(CanonicalJsonSerializer.computeDigest(result).value)
            val updated = Json(fields)
            store.replace(record, updated)
            pending = updated
            retained = null
        }
        if (state == "known_absent" && retained != null && reply.observed < instant(record.str("expires_at"))) {
            anchor = reply.observed
            received = elapsed()
            retryReview = retained?.first
        }
        documentStatus = reply.documentStatus
        card = result
        stale = false
    }

    fun retry(visible: Json) {
        val record = checkNotNull(pending)
        val (review, command) = checkNotNull(retained)
        check(visible === retryReview && visible === review && card?.str("state") == "known_absent")
        retryReview = null
        if (record.workflow) workflows = workGrants() else capabilities()
        check(authorized(review) && store.read() == record)
        check(anchor + (elapsed() - received) < instant(record.str("expires_at")))
        card = null
        resolve(dispatch(command), record, null)
    }

    private val terminal = setOf("committed", "cancelled", "rejected")

    /** Dismiss only a local, unusable draft. Never claim a server cancellation. */
    fun dismissStaleWork(review: Json) {
        check(review === card && review.str("kind") == "work_review" && stale && revision == null)
        check(pending == null && store.read() == null)
        card = null
        form = null
        stale = false
        capabilities()
    }

    fun done() {
        discardSalesTurn()
        val current = checkNotNull(card)
        check(current.str("kind") in setOf("answer", "receipt", "work_receipt", "status", "workspace", "forgotten",
            "transcript", "invoice_document", "insight"))
        if (pending != null) {
            check(current.str("state") in setOf("committed", "rejected", "cancelled"))
            store.replace(pending, null)
            pending = null
            withdrawals = null
        }
        card = null
        documentStatus = null
        prompt = null
        form = null
        stale = false
        open()
    }

    fun clear() {
        switching = null
        discardBalanceList()
        history = null
        balanceRole = null
        balanceCode = null
        discardSalesTurn()
        sharing?.clear()
        documentStatus = null
        revision = null
        form = null
        prompt = null
        acknowledged.clear()
        withdrawalNotice = null
        retained = null
        retryReview = null
        card = null
        recordSession?.clear()
        statements = StatementState(currency = currency)
        shortcuts.clear()
        profiles = null
        workflows = emptyList()
        actions = emptyList()
        pending = null
        withdrawals = null
        stale = true
    }
}

package com.example.data.mobile.assistant

import java.math.BigDecimal
import java.util.Currency

private val destination = mapOf("channel" to "synthetic_whatsapp", "scope" to "all_currencies")
private val versions = mapOf("protocol_version" to 1, "sharing_version" to 1)

internal class SharingState(
    val available: Boolean = false,
    val review: Json? = null,
    val selectedName: String? = null,
    val deadline: Long = 0L,
    val pending: Boolean = false,
    val receipt: Json? = null
) {
    val active get() = review != null || pending || receipt != null
}

internal fun Reply.verifySnapshot(request: Json, page: Json) {
    require(Sharing.Review.response(card))
    for (field in request.properties.keys) require(card[field] == request[field])
    require(card.obj("party").str("id") == page.obj("party").str("id") && card.obj("party").str("id") == card.str("party_id"))
    for (field in listOf("company", "actor")) require(card[field] == page[field])
    require(setOf(card.obj("company").str("id"), card.obj("actor").str("id"), card.obj("party").str("id"),
        card.str("share_id")).size == 4)
    val issued = instant(card.str("issued_at"))
    val until = instant(card.str("review_expires_at"))
    require(issued <= observed && until > observed && until <= observed + 300_000 && until <= instant(card.str("expires_at")))
    val ledgers = card.rows("currencies")
    val codes = ledgers.map { it.str("currency") }
    require(codes == codes.distinct().sorted() && page.str("currency") in codes)
    require(ledgers.sumOf { it.rows("rows").size } <= 100)
    for (ledger in ledgers) {
        Currency.getInstance(ledger.str("currency"))
        var date = card.str("from")
        var balance = ledger.dec("opening")
        var debits = BigDecimal.ZERO
        var credits = BigDecimal.ZERO
        for (entry in ledger.rows("rows")) {
            val next = entry.str("date")
            businessDay(next)
            require(next in date..card.str("to") && entry.str("number").reportText(120))
            date = next
            debits += entry.dec("debit")
            credits += entry.dec("credit")
            balance += entry.dec("debit") - entry.dec("credit")
            require(balance == entry.dec("balance"))
        }
        require(debits.compareTo(ledger.dec("debits")) == 0 && credits.compareTo(ledger.dec("credits")) == 0 &&
            balance == ledger.dec("closing"))
    }
}

/** Never persist the snapshot, destination details, or permission to approve. Only status can use the saved proof. */
internal class StatementSharing(
    private val api: AssistantClient,
    private val store: Recovery,
    private val grants: Set<String>,
    private val elapsed: () -> Long,
    private val active: () -> Boolean
) {
    var state = SharingState()
        private set
    private var proof: Json? = null
    private var unsavedStop = false

    private fun authorized() = active() && "sales.document.share" in grants && "sales.statement.view" in grants &&
        "customers.statement" in statementMetrics(grants)

    fun restore(): Boolean {
        if (!authorized()) return false
        proof = store.read()
        state = SharingState(pending = proof != null)
        return state.pending
    }

    fun discover() {
        check(!state.active)
        state = SharingState()
        if (!authorized()) return
        val result = try {
            api.sharing(Sharing.Capabilities).card
        } catch (_: NoSuchElementException) {
            return
        } catch (_: com.example.data.mobile.contract.CanonicalSerializationException) {
            return
        }
        if (!authorized()) return
        state = SharingState(available = result.require("available").asBoolean())
    }

    fun review(selection: StatementState) {
        check(state.available && !state.active && selection.canReviewCustomer(grants) && authorized())
        val page = checkNotNull(selection.result)
        val query = checkNotNull(selection.query)
        require(page.obj("party").str("id") == selection.partyId && page.str("metric") == query.metric &&
            page.str("party_code") == query.code && page.str("currency") == query.currency &&
            page.str("from") == query.from && page.str("to") == query.to)
        val request = destination + page.pick("party_code", "from", "to") +
            mapOf("party_id" to checkNotNull(selection.partyId), "request_key" to uuid())
        val start = elapsed()
        val reply = api.sharing(Sharing.Review, request)
        reply.verifySnapshot(recordJson(versions + request), page)
        val deadline = start + (instant(reply.card.str("review_expires_at")) - reply.observed)
        check(authorized() && elapsed() < deadline)
        state = SharingState(review = reply.card, selectedName = page.obj("party").str("label"), deadline = deadline)
    }

    fun cancel() {
        if (state.review != null) state = SharingState(available = true)
    }

    fun approve(review: Json) = resolve(review, approve = true)

    fun stop(review: Json) = resolve(review, approve = false)

    private fun resolve(review: Json, approve: Boolean) {
        check(state.review === review && authorized())
        if (approve && elapsed() >= state.deadline) {
            cancel()
            throw AssistantFailure("STALE_REVIEW")
        }
        val key = uuid()
        val identity = destination + review.pick("share_id", "review_digest") +
            mapOf("request_key" to key, "review_ref" to review.str("request_key"))
        val lookup = recordJson(versions + identity)
        require(Sharing.Status.request(lookup) && key != review.str("request_key"))
        if (approve) store.replace(null, lookup)
        else unsavedStop = true
        proof = lookup
        val deadline = state.deadline
        state = SharingState(pending = true)
        if (!approve) {
            reconcile()
            return
        }
        check(authorized() && elapsed() < deadline)
        val reply = api.sharing(Sharing.Approve, identity + ("approved" to true))
        accept(reply, lookup)
    }

    fun reconcile() {
        check(state.pending && authorized())
        val lookup = checkNotNull(proof)
        require(Sharing.Status.request(lookup))
        // A failed local write must never restore the old approval button. Retry only
        // the same closure proof, including after an ambiguous write acknowledgement.
        if (unsavedStop) {
            if (store.read() == null) store.replace(null, lookup)
            check(store.read() == lookup)
            unsavedStop = false
        }
        check(store.read() == lookup)
        accept(api.sharing(Sharing.Status, lookup.pick("request_key", "review_ref", "share_id", "review_digest", "channel", "scope")), lookup)
    }

    private fun accept(reply: Reply, lookup: Json) {
        check(authorized())
        val card = reply.card
        for (key in lookup.properties.keys) require(card[key] == lookup[key])
        if (card.str("state") == "simulated") require(instant(card.str("simulated_at")) <= reply.observed)
        else require(card.str("state") == "not_simulated" && card["simulated_at"] === com.example.data.mobile.contract.StrictJsonNull)
        state = SharingState(receipt = card)
    }

    fun finish() {
        check(state.receipt != null)
        store.replace(checkNotNull(proof), null)
        proof = null
        unsavedStop = false
        state = SharingState()
    }

    fun clear() {
        state = SharingState()
        proof = null
        unsavedStop = false
    }
}

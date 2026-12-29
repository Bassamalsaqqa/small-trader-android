package com.example.data.mobile.assistant

import android.os.SystemClock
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
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() }
) {
    var actions = emptyList<String>()
        private set
    var card: Json? = null
        private set
    var pending: Json? = null
        private set
    var stale = false
        private set
    private var retained: Pair<Json, Body>? = null
    var retryReview: Json? = null
        private set
    private var anchor = 0L
    private var received = 0L

    fun open() {
        pending = store.read()
        if (pending != null || !enabled) return
        capabilities()
    }

    private fun capabilities() {
        actions = emptyList()
        if (!enabled) return
        val reply = api.post(Endpoint.Capabilities, mapOf("card_versions" to listOf(1)))
        actions = reply.card.strings("actions").filter {
            when (it) {
                "sale.cash.partial" -> allowSale
                "media.prepare" -> mediaQualified
                else -> true
            }
        }
    }

    fun media(type: String, bytes: ByteArray) {
        check(pending == null && card == null && "media.prepare" in actions)
        val input = api.upload(type, bytes)
        val reply = api.post(Endpoint.Turn, mapOf("request_key" to uuid(), "input" to input))
        // A read-only Answer has no operation handle. Only operation-bearing cards can advance.
        if (reply.card.str("kind") != "answer") require(reply.card.str("operation_ref") == input["operation_ref"])
        accept(reply, null)
    }

    fun turn(input: Body, expectedRecord: String? = null) {
        check(pending == null && card == null && actions.isNotEmpty() && input["kind"] == "text")
        val reply = api.post(Endpoint.Turn, mapOf("request_key" to uuid(), "input" to input))
        if (expectedRecord != null) {
            require(reply.card.str("kind") == "answer" && reply.card.obj("record").str("id") == expectedRecord)
        }
        accept(reply, null)
    }

    private fun accept(reply: Reply, parent: Json?) {
        val next = reply.proposal(parent, actions)
        next["terms"]?.let { require(it.asObject().str("currency") == currency) }
        if (pending != null) store.replace(pending, null)
        pending = null
        retained = null
        retryReview = null
        card = next
        stale = false
        anchor = reply.observed
        received = elapsed()
    }

    fun revise(parent: Json, change: Body) {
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

    fun cancel(parent: Json) {
        check(parent === card && pending == null)
        stale = true
        val reply = api.post(Endpoint.Cancel, parent.parent() + ("request_key" to uuid()))
        if (reply.card.str("kind") == "receipt") {
            // A different channel may have won. Trust only the matching authorized original.
            require(parent.str("kind") == "review" && reply.card["operation_ref"] == parent["operation_ref"])
            val command = confirmation(parent, reply.card.str("request_key"), reply.card.str("client_event_id"))
            val record = evidence(parent, command, anchor)
            reply.outcome(record, null)
            store.replace(null, record)
            pending = record
            resolve(reply, record, null)
            return
        }
        require(reply.card.str("state") == "cancelled" && reply.card.parent() == parent.parent())
        card = null
        stale = false
    }

    fun confirm(review: Json) {
        check(review === card && !stale && pending == null && "sale.cash.partial" in actions)
        check(review.str("kind") == "review")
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
            resolve(api.post(Endpoint.Confirm, command), record, null)
        } catch (e: AssistantFailure) {
            if (e.code == "STALE_REVIEW") {
                store.replace(record, null)
                pending = null
                retained = null
                card = review
            }
            throw e
        }
    }

    fun lookup() {
        val record = checkNotNull(pending)
        check(card?.get("state")?.asString() !in terminal)
        retryReview = null
        val lookup = uuid()
        card = null
        resolve(api.post(Endpoint.Status, record.event() + ("lookup_id" to lookup)), record, lookup)
    }

    private fun resolve(reply: Reply, record: Json, lookup: String?) {
        val result = reply.outcome(record, lookup)
        check(store.read() == record)
        val state = result.str("state")
        val previous = record["terminal"]?.asString()
        if (previous != null) {
            require(previous == state)
            if (state == "committed") require(record.str("receipt_digest") == CanonicalJsonSerializer.computeDigest(result.plain()).value)
        } else if (state in terminal) {
            val fields = record.properties.toMutableMap()
            fields["terminal"] = StrictJsonString(state)
            if (state == "committed") fields["receipt_digest"] = StrictJsonString(CanonicalJsonSerializer.computeDigest(result.plain()).value)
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
        card = result
        stale = false
    }

    fun retry(visible: Json) {
        val record = checkNotNull(pending)
        val (review, command) = checkNotNull(retained)
        check(visible === retryReview && visible === review && card?.str("state") == "known_absent")
        retryReview = null
        capabilities()
        check("sale.cash.partial" in actions && store.read() == record)
        check(anchor + (elapsed() - received) < instant(record.str("expires_at")))
        card = null
        resolve(api.post(Endpoint.Confirm, command), record, null)
    }

    private val terminal = setOf("committed", "cancelled", "rejected")

    fun done() {
        val current = checkNotNull(card)
        check(current["terms"] == null && current["options"] == null)
        if (pending != null) {
            check(current.str("state") in setOf("committed", "rejected", "cancelled"))
            store.replace(pending, null)
            pending = null
        }
        card = null
        capabilities()
    }

    fun clear() {
        retained = null
        retryReview = null
        card = null
        actions = emptyList()
        pending = null
        stale = true
    }
}

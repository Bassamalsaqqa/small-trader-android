package com.example.data.mobile.assistant

import android.os.SystemClock

/** Called serially off the UI thread. Only confirm() can send an approval. */
internal class AssistantSession(
    private val api: AssistantClient,
    private val store: Recovery,
    private val currency: String,
    private val allowSale: Boolean,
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
    private var anchor = 0L
    private var received = 0L

    fun open() {
        pending = store.read()
        if (pending != null) return
        capabilities()
    }

    private fun capabilities() {
        actions = emptyList()
        val reply = api.post(Endpoint.Capabilities, mapOf("card_versions" to listOf(1)))
        actions = reply.card.strings("actions").filter { allowSale || it != "sale.cash.partial" }
    }

    fun media(type: String, bytes: ByteArray) {
        check(pending == null && card == null && "media.prepare" in actions)
        turn(api.upload(type, bytes))
    }

    fun turn(input: Body) {
        check(pending == null && card == null && actions.isNotEmpty())
        accept(api.post(Endpoint.Turn, mapOf("request_key" to uuid(), "input" to input)), null)
    }

    private fun accept(reply: Reply, parent: Json?) {
        val next = reply.proposal(parent, actions)
        next["terms"]?.let { require(it.asObject().str("currency") == currency) }
        if (pending != null) store.replace(pending, null)
        pending = null
        card = next
        stale = false
        anchor = reply.observed
        received = elapsed()
    }

    fun revise(parent: Json, change: Body) {
        val refresh = change["kind"] == "refresh"
        check(parent === card && (refresh || (!stale && pending == null)))
        if (pending != null) check(parent.str("state") == "known_absent")
        stale = true // even a lost revision response may have consumed the old action
        if (refresh) capabilities()
        val request = parent.parent() + mapOf("request_key" to uuid(), "change" to change)
        accept(api.post(Endpoint.Revise, request), parent)
    }

    fun cancel(parent: Json) {
        check(parent === card && pending == null)
        stale = true
        val reply = api.post(Endpoint.Cancel, parent.parent() + ("request_key" to uuid()))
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
        card = null
        try {
            resolve(api.post(Endpoint.Confirm, command), record, null)
        } catch (e: AssistantFailure) {
            if (e.code == "STALE_REVIEW") {
                store.replace(record, null)
                pending = null
                card = review
            }
            throw e
        }
    }

    fun lookup() {
        val record = checkNotNull(pending)
        val lookup = uuid()
        card = null
        resolve(api.post(Endpoint.Status, record.event() + ("lookup_id" to lookup)), record, lookup)
    }

    private fun resolve(reply: Reply, record: Json, lookup: String?) {
        val result = reply.outcome(record, lookup)
        check(store.read() == record)
        card = result
        stale = false
    }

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
        card = null
        actions = emptyList()
        pending = null
        stale = true
    }
}

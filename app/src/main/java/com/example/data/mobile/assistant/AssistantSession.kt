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
    private val profilesEnabled: Boolean = false,
    private val documentsEnabled: Boolean = false,
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val acknowledged = mutableMapOf<String, Json>()
    var prompt: String? = null
        private set
    var paused = false
        private set
    var profiles: Json? = null
        private set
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
        check(card == null)
        pending = store.read()
        if (pending != null || !enabled) return
        capabilities()
    }

    private fun capabilities() {
        profiles = null
        actions = emptyList()
        if (!enabled) return
        paused = false
        val reply = try {
            api.post(Endpoint.Capabilities, mapOf("card_versions" to listOf(1)))
        } catch (e: AssistantFailure) {
            if (!profilesEnabled || (e.code != "STOPPED" && !e.scopedDenial)) throw e
            paused = e.code == "STOPPED"
            null
        }
        if (profilesEnabled) {
            val result = api.profile(Profile.Capabilities).card
            val choices = result.rows("consent")
            require(choices.distinctBy { it.str("purpose") }.size == choices.size)
            if (reply == null) {
                val grants = result.strings("actions")
                require(grants.all { it in setOf("consent", "forget", "ask", "media/review", "media/accept") })
                if (paused) require(grants.all { it == "consent" || it == "forget" })
                paused = "ask" !in grants
            }
            for ((purpose, expected) in acknowledged) {
                val current = choices.singleOrNull { it.str("purpose") == purpose }
                // A stopped account omits withdrawn purposes. Omission grants no capability.
                if (current == null && (paused || !expected.require("allowed").asBoolean())) continue
                require(current != null && current["allowed"] == expected["allowed"] &&
                    current["revision"] == expected["revision"])
            }
            profiles = result
        }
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
        if (item.str("state") == "needs_choice") require(reply.card.str("kind") == "choice")
        accept(reply, null)
    }

    fun consent(item: Json) {
        check(card == null && requireProfile(Profile.Consent).rows("consent").any { it === item })
        val allowed = !item.require("allowed").asBoolean()
        check(!paused || !allowed)
        profiles = null
        actions = emptyList()
        val reply = api.profile(Profile.Consent, item.pick("purpose", "revision") + ("allowed" to allowed))
        require(reply.card["purpose"] == item["purpose"] && reply.card["revision"] != item["revision"] &&
            reply.card.require("allowed").asBoolean() == allowed)
        acknowledged[item.str("purpose")] = reply.card
        capabilities()
    }

    fun forget() {
        requireProfile(Profile.Forget)
        check(card == null)
        profiles = null
        actions = emptyList()
        card = api.profile(Profile.Forget).card
    }

    fun ask(text: String) {
        val grants = requireProfile(Profile.Ask)
        check(card == null)
        val reply = api.profile(Profile.Ask, mapOf("text" to text))
        if (reply.card.str("kind") != "insight") {
            require(actions.isNotEmpty())
            accept(reply, null)
            prompt = text
            return
        }
        require(reply.card.str("metric") in grants.strings("metrics") && instant(reply.card.str("as_of")) <= reply.observed)
        card = reply.card
        prompt = text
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

    fun turn(input: Body, expectedRecord: String? = null) {
        check(pending == null && card == null && actions.isNotEmpty() && input["kind"] == "text")
        val reply = api.post(Endpoint.Turn, mapOf("request_key" to uuid(), "input" to input))
        if (expectedRecord != null) {
            require(reply.card.str("kind") == "answer" && reply.card.obj("record").str("id") == expectedRecord)
        }
        accept(reply, null)
        prompt = input["text"] as String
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
        prompt = null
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
        check(current.str("kind") in setOf("answer", "receipt", "status", "workspace", "forgotten",
            "transcript", "invoice_document", "insight"))
        if (pending != null) {
            check(current.str("state") in setOf("committed", "rejected", "cancelled"))
            store.replace(pending, null)
            pending = null
        }
        card = null
        prompt = null
        stale = false
        capabilities()
    }

    fun clear() {
        prompt = null
        acknowledged.clear()
        retained = null
        retryReview = null
        card = null
        profiles = null
        actions = emptyList()
        pending = null
        stale = true
    }
}

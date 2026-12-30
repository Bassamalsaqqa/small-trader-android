package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.contract.StrictJsonNull

internal data class RecordState(
    val actions: List<RecordAction> = emptyList(),
    val action: RecordAction? = null,
    val card: Json? = null,
    val stale: Boolean = false,
    val revisionLost: Boolean = false,
    val lifecycle: String? = null,
    val manualPrice: Boolean = false
)

internal fun recordCommand(review: Json, key: String = uuid(), event: String = uuid()): Body {
    val body = review.parent() + review.pick("action_ref", "review_digest") +
        mapOf("protocol_version" to 1, RecordAction.from(review.str("action")).version to 1, "request_key" to key, "client_event_id" to event)
    return body + ("payload_digest" to Canonical.computeDigest(body).value)
}

/** Serialized by AssistantHost. Status and cancellation do not need new-work grants. */
internal class RecordSession(
    private val api: AssistantClient, private val store: Recovery,
    private val manualPrice: Boolean = false, private val clock: () -> Long
) {
    var state = RecordState()
        private set
    private data class Revision(val action: RecordAction, val form: Json, val parent: Json, val payload: Body)
    private var attempt: Revision? = null
    private var pending: Json? = null
    private var anchor = 0L
    private var received = 0L

    fun clear() {
        state = RecordState()
        attempt = null
        pending = null
    }

    fun restore(): Boolean {
        val saved = store.read() ?: return false
        val action = RecordAction.from(saved.str("action"))
        require(saved.str("company_id") == api.company && saved.require(action.version).asInt() == 1)
        require(saved[if (action.update) "record_version" else "update_version"] == null)
        if (action.update) require(AssistantSchema.Digest(saved.require("target_digest")))
        pending = saved
        state = RecordState(action = action)
        return true
    }

    fun discover(update: Boolean = false) {
        check(pending == null)
        val reply = api.record(Record.Capabilities, update = update)
        val offered = reply.card.strings("actions").map(RecordAction::from)
        require(offered.all { it.update == update })
        state = RecordState(actions = state.actions.filter { it.update != update } + offered, manualPrice = manualPrice)
    }

    fun prepare(action: RecordAction, form: Json, parent: Json? = null) {
        check(action in state.actions && parent === state.card && pending == null && store.read() == null)
        check(attempt == null)
        if (action == RecordAction.Product) require(!form.optional("sku").isNullOrBlank())
        if (action.draft && !action.update && !manualPrice) check(form.rows("lines").all { it["unit_price"] === StrictJsonNull })
        val payload = mapOf("action" to action.key, "form" to form, "request_key" to uuid())
        if (parent == null) {
            accept(api.record(Record.Prepare, payload, action.update), action, form, null)
        } else {
            check(parent.str("kind") == "record_review" && state.action == action)
            attempt = Revision(action, form, parent, payload + parent.parent())
            state = state.copy(stale = true, revisionLost = true)
            recoverRevision()
        }
    }

    // A revision never authorizes a save. Forget both reviews without issuing a cancellation.
    fun leaveRevision() {
        check(attempt != null && state.revisionLost && pending == null)
        attempt = null
        state = RecordState(actions = state.actions, manualPrice = manualPrice)
    }

    fun recoverRevision() {
        val revision = checkNotNull(attempt)
        check(state.card === revision.parent && state.revisionLost && store.read() == null)
        val reply = try {
            api.record(Record.Revise, revision.payload, revision.action.update)
        } catch (e: AssistantFailure) {
            if (e.code in setOf("CANNOT_PREPARE", "STALE_REVIEW", "CONFLICT")) {
                attempt = null
                state = state.copy(revisionLost = false)
            }
            throw e
        }
        accept(reply, revision.action, revision.form, revision.parent)
        attempt = null
    }

    private fun accept(reply: Reply, action: RecordAction, form: Json, parent: Json?) {
        val card = reply.card
        card.verifyRecord(action, form)
        card.verifyRecordIdentities(parent, action)
        var expired = instant(card.str("expires_at")) <= reply.observed
        if (action.draft) {
            val today = reply.shopDate ?: throw AssistantFailure("STALE_REVIEW")
            val day = instant(today + "T00:00:00Z")
            val issued = card.obj("terms").str("issue_date")
            if (issued > today) throw AssistantFailure("STALE_REVIEW")
            require(day <= reply.observed + 14 * 3600000L && day + 86400000L > reply.started - 12 * 3600000L)
            expired = expired || issued < today
        }
        val revision = card.require("revision").asLong()
        if (parent == null) require(revision == 1L) else {
            require(parent["operation_ref"] == card["operation_ref"] && parent["review_ref"] != card["review_ref"] &&
                parent["action_ref"] != card["action_ref"] && revision == parent.require("revision").asLong() + 1)
        }
        require(card.str("operation_ref") != card.str("review_ref"))
        if (parent != null) require(reply.started >= anchor)
        if (expired && parent == null) throw AssistantFailure("STALE_REVIEW")
        anchor = reply.observed
        received = clock()
        state = RecordState(state.actions, action, card, stale = expired, manualPrice = manualPrice)
    }

    fun save(review: Json) {
        check(review === state.card && !state.stale && state.action in state.actions && pending == null)
        check(review.str("kind") == "record_review")
        state = state.copy(stale = true)
        val sent = anchor + (clock() - received).coerceAtLeast(0)
        if (sent >= instant(review.str("expires_at"))) throw AssistantFailure("STALE_REVIEW")
        val action = checkNotNull(state.action)
        val target = if (action.update) mapOf("target_digest" to review.obj("terms").targetDigest(action)) else emptyMap()
        val command = recordCommand(review)
        val proof = recordJson((command - "action_ref") + target + review.pick("action", "expires_at") +
            mapOf("company_id" to api.company, "dispatched" to sent / 1000 * 1000))
        store.replace(null, proof)
        pending = proof
        state = RecordState(action = state.action)
        resolve(api.record(Record.Confirm, command, action.update), proof)
    }

    fun lookup() {
        val proof = checkNotNull(pending)
        val lookup = uuid()
        require(lookup != proof.str("review_ref"))
        state = RecordState(action = state.action)
        resolve(api.record(Record.Status, proof.event() + ("lookup_id" to lookup), checkNotNull(state.action).update), proof, lookup)
    }

    fun cancel(review: Json) {
        check(state.card === review && attempt == null)
        val proof = pending
        if (proof == null) check(review.str("kind") == "record_review")
        else check(review.str("state") == "known_absent")
        state = state.copy(stale = true)
        val action = checkNotNull(state.action)
        val reply = api.record(Record.Cancel, review.parent() + ("request_key" to uuid()), action.update)
        val result = reply.card
        require(review.parent() == result.parent())
        require(reply.started >= (proof?.require("dispatched")?.asLong() ?: anchor))
        if (result.str("state") == "saved") {
            if (proof != null) return resolve(reply, proof)
            val expected = recordCommand(review, result.str("request_key"), result.str("client_event_id"))
            require(expected["payload_digest"] == result.str("payload_digest") &&
                result["review_digest"] == review["review_digest"] && result["action"] == review["action"])
            if (action.update) result.verifyTarget(action, review.obj("terms").targetDigest(action))
            verifySaved(reply, anchor)
        } else if (proof != null) {
            store.replace(proof, null)
            pending = null
        }
        show(reply)
    }

    private fun verifySaved(reply: Reply, earliest: Long) {
        val card = reply.card
        require(instant(card.str("saved_at")) in earliest..reply.observed)
        if (state.action == RecordAction.Quote) require(!card.obj("record").optional("number").isNullOrBlank())
    }

    private fun resolve(reply: Reply, proof: Json, lookup: String? = null) {
        val card = reply.card
        val sent = proof.require("dispatched").asLong()
        require(sent <= reply.started && proof.event() == card.event() && proof["company_id"] == card["company_id"])
        check(store.read() == proof)
        val outcome = card.str("state")
        if (outcome == "saved") {
            require(proof.parent() == card.parent() && proof["review_digest"] == card["review_digest"] &&
                proof["action"] == card["action"])
            val action = checkNotNull(state.action)
            if (action.update) card.verifyTarget(action, proof.str("target_digest"))
            verifySaved(reply, sent)
        } else {
            require(instant(card.str("checked_at")) in reply.started..reply.observed)
            if (outcome == "known_absent") require(card.str("lookup_id") == lookup &&
                proof.parent() == card.parent() && proof["review_digest"] == card["review_digest"] &&
                proof["expires_at"] == card["expires_at"])
        }
        val terminal = proof.optional("terminal")
        if (terminal != null) {
            require(terminal == outcome)
            if (terminal == "saved") require(proof.str("result_digest") == Canonical.computeDigest(card).value)
        } else if (outcome == "saved" || outcome == "cancelled") {
            val fields = proof.properties.toMutableMap()
            fields["terminal"] = StrictJsonString(outcome)
            if (outcome == "saved") fields["result_digest"] = StrictJsonString(Canonical.computeDigest(card).value)
            val updated = Json(fields)
            store.replace(proof, updated)
            pending = updated
        }
        show(reply)
    }

    private fun show(reply: Reply) {
        val supported = if (state.action == RecordAction.Convert) setOf("draft", "changed", "posted", "cancelled")
        else if (state.action?.draft == true)
            setOf("draft", "changed", "converted", "posted", "cancelled", "expired", "accepted", "rejected", "sent")
        else setOf("active", "changed", "inactive")
        state = RecordState(action = state.action, card = reply.card, lifecycle = reply.lifecycle?.takeIf { it in supported })
    }

    fun finish() {
        val card = checkNotNull(state.card)
        check(card.str("state") in setOf("saved", "cancelled"))
        pending?.let { store.replace(it, null) }
        clear()
    }
}

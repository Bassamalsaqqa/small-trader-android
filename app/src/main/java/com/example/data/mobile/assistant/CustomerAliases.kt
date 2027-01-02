package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonNull
import com.example.data.mobile.contract.StrictJsonString
import java.text.Normalizer

internal fun nickname(input: String) = Normalizer.normalize(input.trim(), Normalizer.Form.NFC)
internal fun validNickname(input: String) = nicknameText(StrictJsonString(nickname(input)))

internal object ForgetShortcut {
    private val intent = Regex("""^(?:forget|انسَ?)(?:\s|$)""", RegexOption.IGNORE_CASE)
    private val named = Regex("""(?:forget\s+shortcut|انسَ?\s+اختصار)\s+(.+)""", RegexOption.IGNORE_CASE)
    private val current = Regex("""forget this shortcut|انسَ? هالاختصار""", RegexOption.IGNORE_CASE)
    fun matches(input: String) = intent.containsMatchIn(input.trim())
    fun resolve(input: String, visible: String?): String {
        val text = input.trim()
        val name = if (current.matches(text)) visible else named.matchEntire(text)?.groupValues?.get(1)
        if (name == null || !validNickname(name)) throw AssistantFailure("NAME_REQUIRED")
        return nickname(name)
    }
}

internal data class AliasChoice(val name: String, val revision: String?, val match: Json?, val observed: Long)
internal data class AliasState(
    val enabled: Boolean = false,
    val memory: String? = null,
    val choice: AliasChoice? = null,
    val deleting: Boolean = false,
    val notice: String? = null,
    val saveRefused: Boolean = false
) {
    fun reset() = AliasState(enabled, memory)
}

internal class CustomerAliases(private val api: AssistantClient, private val canRead: () -> Boolean) {
    private var pendingSave: Body? = null
    fun restrict() {
        pendingSave = null
        state = AliasState(enabled = state.enabled)
    }
    var state = AliasState()
        private set

    fun discover(mode: String?, profiles: Json, customer: Boolean) {
        clear()
        val memory = profiles.rows("consent").singleOrNull {
            it.str("purpose") == "memory" && it.require("allowed").asBoolean()
        }?.optional("revision")
        state = when {
            mode == "erase" -> AliasState(true)
            mode == "1" && customer && memory != null -> AliasState(true, memory.takeIf { canRead() })
            else -> AliasState()
        }
    }

    fun clear() {
        pendingSave = null
        state = AliasState()
    }
    fun cancel() {
        pendingSave = null
        state = state.reset()
    }

    private fun lookup(name: String): AliasChoice {
        check(state.enabled && validNickname(name))
        val reply = api.alias(Alias.Lookup, mapOf("request_key" to uuid(), "nickname" to name))
        val result = reply.card
        require(result.str("nickname") == name)
        val revision = result.optional("revision")
        val match = if (result["match"] === StrictJsonNull) null else result.obj("match")
        if (match != null) {
            require(revision != null && instant(match.str("confirmed_at")) <= reply.observed &&
                reply.observed < instant(match.str("expires_at")))
        }
        if (!canRead()) restrict()
        return AliasChoice(name, revision, match.takeIf { state.memory != null }, reply.observed)
    }

    fun find(input: String, deleting: Boolean) {
        cancel()
        val choice = lookup(nickname(input))
        state = state.copy(choice = choice, deleting = deleting && choice.revision != null)
    }

    fun confirmChoice(previous: AliasChoice): Json {
        check(canRead() && state.choice === previous && !state.deleting && previous.match != null)
        cancel()
        val current = lookup(previous.name)
        if (current.revision != previous.revision || current.match != previous.match) {
            // Keep only a newly verified erase option, never the old customer or dates.
            if (current.revision != null && current.match == null && state.memory != null) {
                state = state.copy(choice = current)
            }
            throw AssistantFailure("STALE_REVIEW")
        }
        return previous.match
    }

    fun save(input: String, statement: Json) {
        val name = nickname(input)
        check(canRead() && state.memory != null && statement.str("metric") == "customers.statement" && validNickname(name))
        state = state.reset()
        val fields = mapOf("nickname" to name,
            "party_label" to statement.obj("party").str("label"),
            "party_id" to statement.obj("party").str("id"), "party_code" to statement.str("party_code"),
            "memory_revision" to checkNotNull(state.memory))
        val request = pendingSave?.takeIf { it - "request_key" == fields } ?: fields + ("request_key" to uuid())
        pendingSave = request
        try {
            api.alias(Alias.Remember, request)
        } catch (failure: AssistantFailure) {
            if (failure.code in setOf("CONFLICT", "CANNOT_PREPARE", "STALE_REVIEW")) {
                pendingSave = null
                if (canRead()) state = state.copy(saveRefused = true)
                if (failure.code == "CONFLICT" && canRead()) throw AssistantFailure("NAME_UNAVAILABLE")
            }
            throw failure
        }
        pendingSave = null
        if (canRead()) state = state.copy(notice = "saved") else restrict()
    }

    fun reviewForget(previous: AliasChoice) {
        check(previous === state.choice && previous.revision != null)
        state = state.copy(deleting = true)
    }

    fun forget(previous: AliasChoice) {
        check(state.choice === previous && state.deleting && previous.revision != null)
        cancel()
        api.alias(Alias.Forget, mapOf("request_key" to uuid(), "nickname" to previous.name, "revision" to previous.revision))
        state = state.copy(notice = "forgotten")
    }
}

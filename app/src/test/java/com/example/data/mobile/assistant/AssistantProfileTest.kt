package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.StrictJsonArray
import com.example.data.mobile.contract.StrictJsonString
import com.example.data.mobile.readclient.*
import java.io.File
import com.example.ui.assistant.advanceHint
import com.example.ui.assistant.localPrompt
import com.example.ui.assistant.LocalPrompt
import org.junit.Assert.*
import org.junit.Test

internal fun contractFile(path: String) = listOf(File(".."), File("."))
    .map { File(it, "contracts/assistant/$path") }.first { it.exists() }.readText()
internal fun profileExample(verb: String, index: Int = 0) =
    StrictJsonParser.parseObject(contractFile("profiles/v1/examples.json")).rows(verb)[index].obj("response")

internal fun invoicePhoto(supplier: String = "Test supplier") = mapOf(
    "protocol_version" to 1, "profile_version" to 1, "kind" to "invoice_document",
    "operation_ref" to uuid(), "review_ref" to uuid(), "revision" to 1,
    "expires_at" to "2026-12-29T08:03:00Z", "source" to "image", "page" to 1,
    "confidence" to "unverified", "supplier" to supplier, "number" to "P-0042"
)

class AssistantProfileTest {
    @Test fun invoicePhotoCannotCarryPaymentOrActionFields() {
        val photo = invoicePhoto()
        assertTrue(Profile.MediaReview.response(recordJson(photo)))
        for (field in listOf("paid" to true, "payment" to "paid", "amount" to "144.00",
            "approval" to true, "text" to "Mark paid", "confidence" to "verified", "source" to "audio")) {
            assertFalse(field.first, Profile.MediaReview.response(recordJson(photo + field)))
        }
    }

    private val sale = StrictJsonParser.parseObject(contractFile("v1/examples/sale.json"))
    private val company = sale.obj("enabled").obj("company").str("id")
    private val actor = sale.obj("enabled").obj("actor").str("id")
    private var pendingEvidence: Json? = null
    private var profileUnavailable = false
    private var paused = false
    private var denial: TransportResponse? = null
    private val calls = mutableListOf<String>()
    private var modify: (String, Json) -> Json = { _, json -> json }
    private val transport = object : ReadClientTransport {
        override fun execute(request: TransportRequest): TransportResponse {
            EndpointSecurity.validateMethodAndPath(request.method, request.path)
            val path = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/")
            val input = StrictJsonParser.parseObject(checkNotNull(request.body))
            calls += path
            if (path == "profiles/capabilities" && profileUnavailable) return TransportResponse(404, body = "")
            if (path == "capabilities") denial?.let { return it }
            if (paused && path == "capabilities") throw AssistantFailure("STOPPED")
            val output = if (path == "capabilities") sale.obj("enabled") else {
                val verb = path.removePrefix("profiles/")
                val profile = Profile.entries.single { it.path == verb }
                assertTrue(profile.request(input))
                if (verb == "resume") assertEquals(profileExample("handoff")["handoff_ref"], input["handoff_ref"])
                if (verb == "handoff") assertEquals("native", input.str("destination"))
                if (verb == "consent") assertFalse(input.require("allowed").asBoolean())
                modify(verb, profileExample(verb))
            }
            return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                "X-Assistant-Started-At" to "2026-12-29T08:02:00Z", "X-Assistant-Time" to "2026-12-29T08:02:01Z"),
                com.example.data.mobile.contract.CanonicalJsonSerializer.serialize(output))
        }
    }
    private val machine = AssistantSession(
        AssistantClient(transport, "https://example.invalid", company, actor, { "test" }, {}),
        object : Recovery {
            override fun read(): Json? = pendingEvidence
            override fun replace(expected: Json?, next: Json?) = error("No financial dispatch allowed")
        }, "ILS", true, mediaQualified = true, profilesEnabled = true, elapsed = { 0L }
    )

    @Test fun privateInstructionsNeverReachTextEndpoints() {
        machine.open()
        val previous = calls.toList()
        for (text in listOf("Advance 10 to Ali", "pay-roll for Ali 500", "pay roll for Ali 500", "pay‑rolls", "pay   slip", "سُـلفة لرامي ١٠", "pay\u200Droll")) {
            assertTrue(privatePayrollText(text))
            assertThrows(IllegalArgumentException::class.java) { machine.ask(text) }
            assertThrows(IllegalArgumentException::class.java) { machine.turn(mapOf("kind" to "text", "text" to text)) }
        }
        assertEquals(previous, calls)
        assertEquals("10.50", advanceHint("Advance ۱۰٫۵ to Ali")?.amount)
        assertEquals("رامي", advanceHint("سلفة لرامي ١٠")?.name)
        for (bad in listOf("Advance 0 to Ali", "Advance 0010 to Ali", "Advance 1000000000000 to Ali", "Advance 10.123 to Ali", "Advance 10 to all", "سلفة لرامي -١٠")) {
            assertNull(advanceHint(bad))
        }
        assertEquals(LocalPrompt.Expiry, localPrompt("قديش قرب ينتهي؟", true))
        assertNull(localPrompt("What expires soon?", false))
        assertEquals(LocalPrompt.Cheque, localPrompt("Post-dated cheque for 30", false))
        assertEquals(LocalPrompt.Cheque, localPrompt("شيك آجل", false))
        assertNull(localPrompt("Price of Paper", true))
    }

    @Test fun independentProfileAccessRequiresVerifiedDenialAndNeverFollows401() {
        val denied = TransportResponse(403, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store"),
            com.example.data.mobile.contract.CanonicalJsonSerializer.serialize(sale.obj("denied").plain()))
        for (bad in listOf(denied.copy(statusCode = 401), denied.copy(body = "{}"), denied.copy(headers = emptyMap()))) {
            denial = bad
            assertThrows(AssistantFailure::class.java) { machine.open() }
            assertNull(machine.profiles)
            assertFalse(calls.contains("profiles/capabilities"))
        }
        denial = denied
        modify = { verb, card ->
            if (verb == "capabilities") Json(card.properties + ("actions" to StrictJsonArray(
                listOf("ask", "consent", "forget").map(::StrictJsonString))))
            else sale.obj("prior")
        }
        machine.open()
        assertTrue(machine.actions.isEmpty())
        assertTrue(machine.profiles!!.allows(Profile.Ask))
        assertThrows(IllegalArgumentException::class.java) { machine.ask("Sales today") }
        assertNull(machine.card)
        modify = { _, card -> Json(card.properties + ("as_of" to StrictJsonString("2026-12-29T08:01:00Z"))) }
        machine.ask("Sales today")
        assertEquals("insight", machine.card!!.str("kind"))
        assertEquals("168.00", machine.card!!.rows("rows").last().str("value"))
    }

    @Test fun allAccountExamplesAreClosedAndVersioned() {
        val fixtures = StrictJsonParser.parseObject(contractFile("profiles/v1/examples.json"))
        assertEquals(Profile.entries.map { it.path }.toSet(), fixtures.properties.keys)
        for (verb in Profile.entries) for (item in fixtures.rows(verb.path)) {
            for ((name, rule) in listOf("request" to verb.request, "response" to verb.response)) {
                val example = item.obj(name)
                assertTrue(verb.path + name, rule(example))
                assertFalse(rule(Json(example.properties + ("extra" to StrictJsonString("bad")))))
                assertFalse(rule(Json(example.properties - "protocol_version")))
            }
        }
    }

    @Test fun ownedRequestRequiresFreshReviewAndNeverAutoConfirms() {
        machine.open()
        assertFalse("media.prepare" in machine.actions)
        machine.workspace()
        val item = machine.card!!.rows("pending").single()
        machine.resume(item)
        assertEquals(sale.obj("revised"), machine.card)
        assertThrows(IllegalStateException::class.java) { machine.resume(item) }
        assertEquals(listOf("capabilities", "profiles/capabilities", "profiles/workspace",
            "profiles/handoff", "profiles/resume"), calls)
    }

    @Test fun resumedChoiceCanBecomeFreshReviewWithoutAutomaticApproval() {
        modify = { verb, card ->
            if (verb != "workspace") card else {
                val pending = card.rows("pending").single()
                val choice = Json(pending.properties + ("state" to StrictJsonString("needs_choice")))
                Json(card.properties + ("pending" to StrictJsonArray(listOf(choice))))
            }
        }
        machine.open()
        machine.workspace()
        machine.resume(machine.card!!.rows("pending").single())
        assertEquals(sale.obj("revised"), machine.card)
        assertFalse(calls.any { it.endsWith("confirm") })
    }

    @Test fun wrongTicketOrOldReviewCannotBeApproved() {
        machine.open()
        for (bad in listOf("handoff", "resume")) {
            modify = { verb, card -> when {
                verb != bad -> card
                verb == "handoff" -> Json(card.properties + ("operation_ref" to StrictJsonString(uuid())))
                else -> sale.obj("prior")
            } }
            machine.workspace()
            val item = machine.card!!.rows("pending").single()
            assertThrows(IllegalArgumentException::class.java) { machine.resume(item) }
            assertNull(machine.card)
        }
        assertFalse(calls.any { it.endsWith("confirm") })
    }

    @Test fun crossCompanyReplyIsNeverVisible() {
        machine.open()
        modify = { _, card -> Json(card.properties + ("company" to card.obj("actor"))) }
        assertThrows(IllegalArgumentException::class.java) { machine.workspace() }
        assertNull(machine.card)
    }

    private fun Json.withPreference(pref: Json) = Json(properties + ("consent" to StrictJsonArray(listOf(
        Json(pref.properties.filterKeys { it in setOf("purpose", "revision", "allowed") })
    ))))

    @Test fun staleCapabilitiesCannotRestoreAudioAfterWithdrawal() {
        fun audio(json: Json) = Json(json.properties + ("purpose" to StrictJsonString("audio")))
        val before = audio(profileExample("capabilities").rows("consent").single())
        val after = audio(profileExample("consent"))
        var latest = before
        modify = { verb, card -> when (verb) {
            "capabilities" -> card.withPreference(latest)
            "consent" -> after
            else -> card
        } }
        machine.open()
        assertTrue("media.prepare" in machine.actions)
        val preference = machine.profiles!!.rows("consent").single()
        assertThrows(IllegalArgumentException::class.java) { machine.consent(preference) }
        assertTrue(machine.actions.isEmpty())
        assertNull(machine.profiles)
        latest = after
        machine.open()
        assertFalse("media.prepare" in machine.actions)
        assertEquals(1, calls.count { it == "profiles/consent" })
    }

    @Test fun absentProfileEndpointDoesNotRemoveVerifiedBaseActions() {
        profileUnavailable = true
        machine.open()
        assertNull(machine.profiles)
        assertTrue("sale.cash.partial" in machine.actions)
        assertFalse("media.prepare" in machine.actions)
    }

    @Test fun lastWithdrawalSurvivesProfileShutdownWithoutRestoringControls() {
        paused = true
        modify = { verb, card -> when (verb) {
            "capabilities" -> Json(card.properties + ("actions" to StrictJsonArray(listOf(StrictJsonString("consent")))))
            "consent" -> card.also { profileUnavailable = true }
            else -> error("Unexpected action")
        } }
        machine.open()
        val item = machine.profiles!!.rows("consent").single()
        machine.consent(item)
        assertEquals("memory", machine.takeWithdrawalNotice())
        assertNull(machine.takeWithdrawalNotice())
        assertNull(machine.profiles)
        assertTrue(machine.actions.isEmpty())
        assertThrows(IllegalStateException::class.java) { machine.consent(item) }
        assertEquals(1, calls.count { it == "profiles/consent" })
    }

    @Test fun pendingEvidenceSurvivesLastWithdrawalWhenProfileRefreshReturns404() {
        val review = sale.obj("revised")
        val original = evidence(review, confirmation(review), 0L)
        pendingEvidence = original
        machine.open()
        machine.loadWithdrawals()
        modify = { verb, card -> card.also { if (verb == "consent") profileUnavailable = true } }
        machine.consent(machine.withdrawals!!.single())
        assertEquals("memory", machine.takeWithdrawalNotice())
        assertTrue(machine.withdrawals!!.isEmpty())
        assertSame(original, machine.pending)
        assertEquals(listOf("profiles/capabilities", "profiles/consent", "profiles/capabilities"), calls)
    }

    @Test fun withdrawalDuringRecoveryIsExplicitAndCannotDiscardOrReplaceThePendingEvent() {
        val review = sale.obj("revised")
        val original = evidence(review, confirmation(review), 0L)
        pendingEvidence = original
        machine.open()
        assertTrue(calls.isEmpty())
        assertTrue(machine.canWithdrawWhilePending)
        var withdrawn = false
        val old = profileExample("capabilities").rows("consent").single()
        val audio = Json(old.properties + ("purpose" to StrictJsonString("audio")))
        modify = { verb, card -> when (verb) {
            "capabilities" -> Json(card.properties + mapOf(
                "media" to StrictJsonArray(emptyList()),
                "consent" to StrictJsonArray(if (withdrawn) emptyList() else listOf(audio))))
            "consent" -> Json(card.properties + ("purpose" to StrictJsonString("audio"))).also { withdrawn = true }
            else -> error("Unexpected action")
        } }
        machine.loadWithdrawals()
        val visible = machine.withdrawals!!.single()
        assertEquals(audio, visible)
        assertThrows(IllegalStateException::class.java) { machine.consent(old) }
        assertThrows(IllegalStateException::class.java) { machine.forget() }
        assertThrows(IllegalStateException::class.java) { machine.consent(profileExample("consent")) }
        machine.consent(visible)
        assertTrue(machine.withdrawals!!.isEmpty())
        assertThrows(IllegalStateException::class.java) { machine.consent(visible) }
        assertSame(original, machine.pending)
        assertTrue(machine.actions.isEmpty())
        assertNull(machine.profiles)
        assertEquals(listOf("profiles/capabilities", "profiles/consent", "profiles/capabilities"), calls)
    }

    @Test fun stopAllowsWithdrawalButNeverEnablesConsentOrNewWork() {
        paused = true
        var withdrawn = false
        modify = { verb, card ->
            when (verb) {
                "capabilities" -> {
                    val visible = if (withdrawn) Json(card.properties + ("consent" to StrictJsonArray(emptyList()))) else card
                    Json(visible.properties + ("actions" to StrictJsonArray(listOf(StrictJsonString("consent")))))
                }
                "consent" -> card.also { withdrawn = true }
                else -> error("Action should be stopped")
            }
        }
        machine.open()
        assertTrue(machine.paused)
        assertTrue(machine.actions.isEmpty())
        val old = machine.profiles!!.rows("consent").single()
        machine.consent(old)
        assertTrue(machine.profiles!!.rows("consent").isEmpty())
        assertThrows(IllegalStateException::class.java) { machine.consent(old) }
        assertThrows(IllegalStateException::class.java) { machine.ask("Today") }
        assertEquals(1, calls.count { it == "profiles/consent" })
    }

    @Test fun recoverableFailuresReloadWithoutRepeatingMutation() {
        for (code in listOf("CONFLICT", "RATE_LIMITED")) {
            machine.open()
            modify = { verb, card -> if (verb == "forget") throw AssistantFailure(code) else card }
            assertEquals(code, assertThrows(AssistantFailure::class.java) { machine.forget() }.code)
            assertTrue(com.example.ui.assistant.Workspace(error = code).canReload)
            machine.open()
            assertNotNull(machine.profiles)
        }
        assertEquals(2, calls.count { it == "profiles/forget" })
    }

    @Test fun consentUsesVisibleRevisionAndForgetHasNoReceiptWrite() {
        machine.open()
        val item = machine.profiles!!.rows("consent").first { it.str("purpose") == "memory" }
        modify = { verb, card -> if (verb == "capabilities") card.withPreference(profileExample("consent")) else card }
        machine.consent(item)
        assertThrows(IllegalStateException::class.java) { machine.consent(item) }
        machine.forget()
        assertEquals("forgotten", machine.card!!.str("kind"))
        assertNull(machine.profiles)
        assertTrue(machine.actions.isEmpty())
    }
}

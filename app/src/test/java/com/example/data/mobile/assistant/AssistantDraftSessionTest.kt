package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AssistantDraftSessionTest {
    private val samples = StrictJsonParser.parseObject(contractFile("drafts/v1/examples.json"))

    private class Slot(var value: Json? = null) : Recovery {
        var interruptDelete = false
        override fun read() = value
        override fun replace(expected: Json?, next: Json?) {
            check(value == expected)
            if (interruptDelete && next == null) throw IOException("interrupted cleanup")
            value = next
        }
    }

    @Test fun strictDraftRoutesRejectMixedVersions() {
        for (route in Draft.entries) for (row in samples.rows(route.path)) {
            val request = row.obj("request")
            assertTrue(route.request(request))
            assertTrue(route.response(row.obj("response")))
            assertFalse(route.request(Json(request.properties + ("record_version" to request.require("draft_version")))))
            assertFalse(route.response(Json(row.obj("response").properties - "draft_version")))
        }
    }

    @Test fun onlyReceiptCanStartEditAndRecoveryWinsAcrossNamespaces() = checkRecovery("records", "drafts")

    @Test fun amendedSupplierDraftRecoversWithoutApprovalOrCostsOnDisk() = checkRecovery("purchases", "amendments")

    @Test fun recoveredEditRetainsUnrelatedReceipt() = both(Case.Other)
    @Test fun interruptedFinishRetainsReplacementOnRestart() = both(Case.Interrupted)
    @Test fun legacyEditCannotRetireUnboundReceipt() = both(Case.Legacy)
    @Test fun staleFinisherCannotRemoveParent() = both(Case.Stale)

    @Test fun revokedSharingSlotIsNotReadAfterEdit() = both(Case.Revoked)

    @Test fun cancelledEditLeavesLaterReceiptAlone() = both(Case.Cancelled)

    @Test fun secondEditRetainsTheFirstParentBinding() = both(Case.Repeat)
    @Test fun savedResponseToCancellationKeepsParentBinding() = both(Case.LateSave)

    private enum class Case { Matched, Repeat, LateSave, Cancelled, Revoked, Other, Interrupted, Legacy, Stale }
    private fun both(case: Case) {
        checkRecovery("records", "drafts", case)
        checkRecovery("purchases", "amendments", case)
    }

    private fun checkRecovery(create: String, edit: String, case: Case = Case.Matched) {
        val samples = StrictJsonParser.parseObject(contractFile("$edit/v1/examples.json"))
        val sources = StrictJsonParser.parseObject(contractFile("$create/v1/examples.json"))
        for ((i, row) in samples.rows("open").withIndex()) {
            val opened = row.obj("response")
            val source = opened.obj("source")
            val company = opened.str("company_id")
            val action = RecordAction.from(opened.str("action"))
            fun sample(name: String) = samples.rows(name)[i].obj("response")
            val caps = samples.rows("capabilities").first().obj("response")
            val base = sources.rows("confirm").first {
                it.obj("response").str("action") == action.documentType.key
            }.obj("response")
            val original = Json(base.properties + mapOf("operation_ref" to (if (case == Case.Repeat) base else source).require("operation_ref"),
                "record" to Json(source.properties - "operation_ref"), "company_id" to opened.require("company_id")))
            val initial = recordJson(original.event() + original.parent() + original.pick("action", "company_id", "review_digest") +
                mapOf(action.documentType.version to 1, "protocol_version" to 1, "terminal" to "saved",
                    "result_digest" to CanonicalJsonSerializer.computeDigest(original).value,
                    "dispatched" to instant(original.str("saved_at")) - 60000))
            val records = Slot(initial)
            // A recovered edit may itself be the source of the next edit. Its original
            // create receipt survived the first cross-slot write.
            val previous = Json(sample("confirm").properties + mapOf("operation_ref" to source.require("operation_ref"),
                "review_ref" to StrictJsonString(uuid()), "request_key" to StrictJsonString(uuid()),
                "client_event_id" to StrictJsonString(uuid())))
            val previousProof = if (case == Case.Repeat) recordJson(previous.event() + previous.parent() +
                previous.pick("action", "company_id", "review_digest") + mapOf(
                    action.version to 1, "protocol_version" to 1, "terminal" to "saved",
                    "target_digest" to CanonicalJsonSerializer.computeDigest(previous.obj("record")).value,
                    "result_digest" to CanonicalJsonSerializer.computeDigest(previous).value,
                    "edit_parent_digest" to CanonicalJsonSerializer.computeDigest(initial).value,
                    "dispatched" to instant(previous.str("saved_at")) - 60000)) else null
            val drafts = Slot(previousProof)
            var allowed = false
            val paths = mutableListOf<String>()
            var deleted = false
            var conflicting = false
            val transport = object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    EndpointSecurity.validateMethodAndPath(request.method, request.path)
                    val path = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/")
                    paths += path
                    val input = StrictJsonParser.parseObject(checkNotNull(request.body))
                    val response = when (path) {
                        "$create/status" -> original
                        "$edit/capabilities" -> if (allowed) caps else Json(caps.properties + ("actions" to StrictJsonArray(emptyList())))
                        "$edit/open" -> {
                            assertEquals(row.obj("request"), input)
                            opened
                        }
                        "$edit/prepare", "$edit/revise" -> {
                            val name = path.substringAfter('/')
                            assertEquals(samples.rows(name)[i].obj("request").obj("form"), input.obj("form"))
                            assertEquals(initial, records.read())
                            assertEquals(previousProof, drafts.read())
                            sample(name)
                        }
                        "$edit/confirm" -> {
                            assertEquals(initial.takeIf { case == Case.Repeat }, records.read())
                            val proof = checkNotNull(drafts.read())
                            assertEquals(input.event(), proof.event())
                            for (key in listOf("action_ref", "source", "form", "terms", "record_version", "purchase_version", "vendor_invoice_number", "unit_cost")) assertNull(proof[key])
                            throw IOException()
                        }
                        "$edit/cancel" -> if (case == Case.LateSave) sample("confirm") else {
                            val cancelled = samples.rows("cancel").first().obj("response")
                            Json(cancelled.properties + input.parent().mapValues { input.require(it.key) })
                        }
                        "$edit/status" -> if (case == Case.Repeat && input["operation_ref"] == previous["operation_ref"]) previous else {
                            val result = if (case == Case.Cancelled) {
                                val absent = samples.rows("status").first { it.obj("response").str("state") == "known_absent" }.obj("response")
                                Json(absent.properties + checkNotNull(drafts.read()).properties.filterKeys { it in absent.properties })
                            } else sample("confirm")
                            assertEquals(drafts.read()!!.event(), input.event())
                            Json(result.properties + input.properties.filterKeys { it in result.properties })
                        }
                        else -> error(path)
                    }
                    val now = if (case == Case.Cancelled && (path == "$edit/status" || path == "$edit/cancel"))
                        samples.rows("status").first { it.obj("response").str("state") == "known_absent" }.obj("response").str("checked_at")
                    else sample("confirm").str("saved_at")
                    return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                        "X-Assistant-Started-At" to now, "X-Assistant-Time" to now, "X-Assistant-Shop-Date" to now.substringBefore("T"),
                        "X-Assistant-Record-Status" to when {
                            conflicting -> "removed, draft"
                            deleted -> "removed"
                            else -> "draft"
                        }) + (if (deleted) mapOf("X-Assistant-Receipt-Lifecycle" to "1") else emptyMap()),
                        CanonicalJsonSerializer.serialize(response))
                }
            }
            val api = AssistantClient(transport, "https://example.invalid", company, caps.obj("actor").str("id"), { "synthetic" }, {}, receiptLifecycle = action == RecordAction.EditSale)
            fun worker(enabled: Boolean) = if (action.purchase)
                RecordSession(api, records, amendments = drafts, amendmentsEnabled = enabled) { 0L }
            else RecordSession(api, records, true, drafts, enabled) { 0L }
            val machine = worker(true)
            assertTrue(machine.restore())
            machine.lookup()
            assertEquals(listOf(if (case == Case.Repeat) "$edit/status" else "$create/status"), paths)
            val denial = assertThrows(AssistantFailure::class.java) { machine.openDraft(checkNotNull(machine.state.card)) }
            assertEquals("DRAFT_EDIT_DENIED", denial.code)
            assertFalse(machine.state.canOpenDraft)
            assertEquals(if (case == Case.Repeat) previous else original, machine.state.card)
            assertEquals(initial, records.read())
            allowed = true
            machine.lookup()
            machine.openDraft(checkNotNull(machine.state.card))
            val unchanged = checkNotNull(machine.state.origin).before.obj("form")
            assertThrows(IllegalArgumentException::class.java) { machine.prepare(action, unchanged) }
            machine.returnToReceipt()
            assertEquals(if (case == Case.Repeat) previous else original, machine.state.card)
            machine.openDraft(checkNotNull(machine.state.card))
            for (name in listOf("prepare", "revise")) {
                machine.prepare(action, samples.rows(name)[i].obj("request").obj("form").obj("proposed"), machine.state.card)
            }
            if (case == Case.LateSave) {
                machine.cancel(checkNotNull(machine.state.card))
                assertEquals(sample("confirm"), machine.state.card)
                assertNull(records.read())
                assertFalse("$edit/confirm" in paths)
            } else assertThrows(IOException::class.java) { machine.save(checkNotNull(machine.state.card)) }
            // Simulate a competing process still seeing the previous saved receipt.
            val other = sources.rows("confirm").map { it.obj("response") }.first {
                it.str("action") == action.documentType.key && it.str("operation_ref") != source.str("operation_ref") &&
                    it.str("company_id") == company && it.obj("record").str("id") != original.obj("record").str("id")
            }
            val unrelated = recordJson(other.event() + other.parent() + other.pick("action", "company_id", "review_digest") +
                mapOf(action.documentType.version to 1, "protocol_version" to 1, "terminal" to "saved",
                    "result_digest" to CanonicalJsonSerializer.computeDigest(other).value,
                    "dispatched" to instant(other.str("saved_at")) - 60000))
            records.value = if (case == Case.Other) unrelated else initial
            if (case == Case.Legacy) drafts.value = Json(checkNotNull(drafts.value).properties - "edit_parent_digest")
            val paused = worker(false)
            assertTrue(paused.restore())
            paused.lookup()
            if (case == Case.Cancelled) {
                paused.cancel(checkNotNull(paused.state.card))
                assertTrue(paused.state.canFinish)
                assertNull(drafts.read())
                assertNull(records.read())
                records.replace(null, unrelated)
                paused.finish()
                assertEquals(unrelated, records.read())
                continue
            }
            assertEquals(sample("confirm").obj("record"), paused.state.card!!.obj("record"))
            assertFalse(paused.state.canOpenDraft)
            assertEquals("$edit/status", paths.last())
            assertEquals(if (case == Case.LateSave) 0 else 1, paths.count { it == "$edit/confirm" })
            if (action == RecordAction.EditSale) {
                val proof = drafts.read()
                conflicting = true
                assertThrows(IllegalArgumentException::class.java) { paused.lookup() }
                assertEquals(proof, drafts.read())
                assertFalse(paused.state.canFinish)
                conflicting = false
                deleted = true
                paused.lookup()
                assertEquals("removed", paused.state.lifecycle)
                assertFalse(paused.state.canOpenDraft)
                assertNull(paused.state.postCandidate)
                assertEquals(sample("confirm").obj("record"), paused.state.card!!.obj("record"))
            }
            if (case == Case.Stale) {
                val second = worker(false)
                assertTrue(second.restore())
                second.lookup()
                second.finish()
                records.replace(null, unrelated)
                assertThrows(IllegalStateException::class.java) { paused.finish() }
                assertEquals(unrelated, records.read())
                continue
            }
            if (case == Case.Interrupted) {
                drafts.interruptDelete = true
                assertThrows(IOException::class.java) { paused.finish() }
                assertNull(records.read())
                assertNotNull(drafts.read())
                drafts.interruptDelete = false
                records.value = unrelated
            }
            var sharingReads = 0
            val sharing = object : Recovery {
                override fun read(): Json {
                    sharingReads++
                    return StrictJsonParser.parseObject(contractFile("sharing/v1/examples.json")).rows("status").first().obj("request")
                }
                override fun replace(expected: Json?, next: Json?) = error("unexpected sharing mutation")
            }
            val host = AssistantSession(api, Slot(), "ILS", true, enabled = false, recordStore = records,
                sharingStore = sharing, sharingAccess = { case != Case.Revoked },
                recordPermissions = setOf("ai.assistant.use", "customers.statement.view", "customers.view",
                    "reports.sales.view", "sales.document.share", "sales.statement.view"),
                draftStore = if (action.purchase) null else drafts, amendmentStore = if (action.purchase) drafts else null,
                elapsed = { 0L })
            host.open()
            assertEquals(action, host.recordState.action)
            assertEquals(0, sharingReads)
            host.records.lookup()
            host.finishRecord()
            assertNull(drafts.read())
            val retained = when (case) {
                Case.Matched, Case.Repeat, Case.LateSave, Case.Revoked -> null
                Case.Legacy -> initial
                else -> unrelated
            }
            assertEquals(retained, records.read())
            val sharingResumed = retained == null && case != Case.Revoked
            assertEquals(if (sharingResumed) 1 else 0, sharingReads)
            assertEquals(sharingResumed, host.sharingState.pending)
            assertEquals(retained?.let { action.documentType }, host.recordState.action)
            assertEquals(if (case == Case.LateSave) 0 else 1, paths.count { it == "$edit/confirm" })
        }
    }
}

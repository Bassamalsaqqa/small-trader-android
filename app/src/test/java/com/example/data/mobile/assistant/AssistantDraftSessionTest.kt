package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AssistantDraftSessionTest {
    private val samples = StrictJsonParser.parseObject(contractFile("drafts/v1/examples.json"))

    private class Slot(var value: Json? = null) : Recovery {
        override fun read() = value
        override fun replace(expected: Json?, next: Json?) {
            check(value == expected)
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

    @Test fun onlyReceiptCanStartEditAndRecoveryWinsAcrossNamespaces() {
        for ((i, row) in samples.rows("open").withIndex()) {
            val opened = row.obj("response")
            val source = opened.obj("source")
            val company = opened.str("company_id")
            val action = RecordAction.from(opened.str("action"))
            fun sample(name: String) = samples.rows(name)[i].obj("response")
            val caps = samples.rows("capabilities").first().obj("response")
            val base = recordExamples().rows("confirm").first {
                it.obj("response").str("action") == action.documentType.key
            }.obj("response")
            val original = Json(base.properties + mapOf("operation_ref" to source.require("operation_ref"),
                "record" to Json(source.properties - "operation_ref"), "company_id" to opened.require("company_id")))
            val initial = recordJson(original.event() + original.parent() + original.pick("action", "company_id", "review_digest") +
                mapOf("record_version" to 1, "protocol_version" to 1, "terminal" to "saved",
                    "result_digest" to CanonicalJsonSerializer.computeDigest(original).value,
                    "dispatched" to instant(original.str("saved_at")) - 60000))
            val records = Slot(initial)
            val drafts = Slot()
            var allowed = false
            val paths = mutableListOf<String>()
            val transport = object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    EndpointSecurity.validateMethodAndPath(request.method, request.path)
                    val path = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/")
                    paths += path
                    val input = StrictJsonParser.parseObject(checkNotNull(request.body))
                    val response = when (path) {
                        "records/status" -> original
                        "drafts/capabilities" -> if (allowed) caps else Json(caps.properties + ("actions" to StrictJsonArray(emptyList())))
                        "drafts/open" -> {
                            assertEquals(row.obj("request"), input)
                            opened
                        }
                        "drafts/prepare", "drafts/revise" -> {
                            val name = path.substringAfter('/')
                            assertEquals(samples.rows(name)[i].obj("request").obj("form"), input.obj("form"))
                            assertEquals(initial, records.read())
                            assertNull(drafts.read())
                            sample(name)
                        }
                        "drafts/confirm" -> {
                            assertNull(records.read())
                            val proof = checkNotNull(drafts.read())
                            assertEquals(input.event(), proof.event())
                            for (key in listOf("action_ref", "source", "form", "terms", "record_version")) assertNull(proof[key])
                            throw IOException()
                        }
                        "drafts/status" -> {
                            val result = sample("confirm")
                            assertEquals(drafts.read()!!.event(), input.event())
                            Json(result.properties + input.properties.filterKeys { it in result.properties })
                        }
                        else -> error(path)
                    }
                    val now = sample("confirm").str("saved_at")
                    return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                        "X-Assistant-Started-At" to now, "X-Assistant-Time" to now, "X-Assistant-Shop-Date" to now.substringBefore("T"),
                        "X-Assistant-Record-Status" to "draft"), CanonicalJsonSerializer.serialize(response))
                }
            }
            val api = AssistantClient(transport, "https://example.invalid", company, caps.obj("actor").str("id"), { "synthetic" }, {})
            fun worker(enabled: Boolean) = RecordSession(api, records, true, drafts, enabled) { 0L }
            val machine = worker(true)
            assertTrue(machine.restore())
            machine.lookup()
            assertEquals(listOf("records/status"), paths)
            val denial = assertThrows(AssistantFailure::class.java) { machine.openDraft(checkNotNull(machine.state.card)) }
            assertEquals("DRAFT_EDIT_DENIED", denial.code)
            assertFalse(machine.state.canOpenDraft)
            assertEquals(original, machine.state.card)
            assertEquals(initial, records.read())
            allowed = true
            machine.lookup()
            machine.openDraft(checkNotNull(machine.state.card))
            val unchanged = checkNotNull(machine.state.origin).before.obj("form")
            assertThrows(IllegalArgumentException::class.java) { machine.prepare(action, unchanged) }
            machine.returnToReceipt()
            assertEquals(original, machine.state.card)
            machine.openDraft(checkNotNull(machine.state.card))
            for (name in listOf("prepare", "revise")) {
                machine.prepare(action, samples.rows(name)[i].obj("request").obj("form").obj("proposed"), machine.state.card)
            }
            assertThrows(IOException::class.java) { machine.save(checkNotNull(machine.state.card)) }
            // Simulate a competing process still seeing the previous saved receipt.
            records.value = initial
            val paused = worker(false)
            assertTrue(paused.restore())
            paused.lookup()
            assertEquals(sample("confirm").obj("record"), paused.state.card!!.obj("record"))
            assertFalse(paused.state.canOpenDraft)
            assertEquals("drafts/status", paths.last())
            assertEquals(1, paths.count { it == "drafts/confirm" })
            paused.finish()
            assertNull(drafts.read())
            assertNull(records.read())
        }
    }
}

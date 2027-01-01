package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.http.OkHttpTransport
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AssistantReselectTest {
    private val cases = StrictJsonParser.parseObject(contractFile("sale_reselect/v1/cases.json"))
    private val drafts = StrictJsonParser.parseObject(contractFile("drafts/v1/examples.json"))

    @Test fun sharedMasksAreStrictAndScoped() {
        assertEquals(SALE_RESELECT, cases.str("header"))
        assertEquals(reselectDiscovery, cases.strings("discovery").toSet())
        assertEquals(reselectActions, cases.obj("actions").properties.mapValues { it.value.asString() })
        for ((route, action) in reselectActions) {
            fun body(count: Int): Json {
                val form = recordJson(mapOf("lines" to List(count) { emptyMap<String, String>() }))
                return recordJson(mapOf("action" to action, "form" to
                    if (action == "sale.edit") recordJson(mapOf("proposed" to form)) else form))
            }
            for (valid in cases.rows("valid")) {
                val base = body(valid.require("count").asInt())
                val flagged = Json(base.properties + (cases.str("field") to valid.require("mask")))
                assertEquals(base, flagged.withoutReselection(route))
                assertTrue(runCatching { flagged.withoutReselection("records/prepare") }.isFailure)
                val quote = recordJson(mapOf("action" to "quotation.draft"))
                assertTrue(runCatching { Json(flagged.properties + quote.properties).withoutReselection(route) }.isFailure)
            }
            for (invalid in cases.require("invalidForTwoLines").asArray().elements) {
                val flagged = Json(body(2).properties + ("reselect_lines" to invalid))
                assertTrue(runCatching { flagged.withoutReselection(route) }.isFailure)
            }
        }
    }

    @Test fun exactLegacyAndNegotiatedHttp() {
        MockWebServer().use { server ->
            server.start()
            val origin = "http://127.0.0.1:" + server.port
            val scope = recordExamples().rows("capabilities").first().obj("response")
            val api = AssistantClient(OkHttpTransport(origin, true), origin, scope.obj("company").str("id"),
                scope.obj("actor").str("id"), { "1|synthetic_test_device_token_for_loopback" }, {})
            fun respond(card: Json, echoes: List<String>) {
                val reply = MockResponse().setHeader("Content-Type", "application/json")
                    .setHeader("Cache-Control", "private, no-store")
                    .setHeader("X-Assistant-Started-At", "2026-12-29T08:02:00Z")
                    .setHeader("X-Assistant-Time", "2026-12-29T08:02:00Z").setBody(Canonical.serialize(card))
                echoes.forEach { reply.addHeader(SALE_RESELECT, it) }
                server.enqueue(reply)
            }
            for (profile in listOf(RecordProfile.Create, RecordProfile.Drafts)) {
                val examples = if (profile == RecordProfile.Create) recordExamples() else drafts
                val capabilities = examples.rows("capabilities").first()
                for (echo in listOf(emptyList(), listOf("1"), listOf("1", "1"), listOf("2"))) {
                    respond(capabilities.obj("response"), echo)
                    assertEquals(echo == listOf("1"), api.record(Record.Capabilities, profile = profile).saleReselect)
                    val sent = server.takeRequest()
                    assertEquals("1", sent.getHeader(SALE_RESELECT))
                    assertEquals(Canonical.serialize(capabilities.obj("request")), sent.body.readUtf8())
                }
                for (verb in listOf(Record.Prepare, Record.Revise)) {
                    if (profile == RecordProfile.Create && verb == Record.Prepare) continue
                    val sample = examples.rows(verb.path).first { it.obj("request").str("action").startsWith("sale.") }
                    val request = sample.obj("request")
                    val payload = request.properties - setOf(profile.version, "protocol_version")
                    respond(sample.obj("response"), emptyList())
                    api.record(verb, payload, profile)
                    val plain = server.takeRequest()
                    assertNull(plain.getHeader(SALE_RESELECT))
                    assertEquals(Canonical.serialize(request), plain.body.readUtf8())
                    val flagged = payload + ("reselect_lines" to listOf(0))
                    for (echo in listOf(emptyList(), listOf("2"), listOf("1", "1"), listOf("1"))) {
                        respond(sample.obj("response"), echo)
                        val result = runCatching { api.record(verb, flagged, profile) }
                        assertEquals(echo == listOf("1"), result.isSuccess)
                        val sent = server.takeRequest()
                        assertEquals("1", sent.getHeader(SALE_RESELECT))
                        assertEquals(Canonical.serialize(request.properties + ("reselect_lines" to listOf(0))), sent.body.readUtf8())
                    }
                }
            }
        }
    }
}

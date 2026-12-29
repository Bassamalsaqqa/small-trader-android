package com.example.data.mobile.assistant

import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.EndpointSecurity
import com.example.data.mobile.readclient.HttpMethod
import com.example.data.mobile.readclient.http.OkHttpTransport
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class AssistantHttpTest {
    private val server = MockWebServer().apply { start() }
    private val origin = "http://127.0.0.1:" + server.port
    private val company = "01JSZX6QRP3T8X14AA00000001"
    private val actor = "01JSZX6QRP3T8X14AA00000002"
    private val prefix = "/api/mobile/assistant/v1/companies/$company/"
    private val bearer = "1|synthetic_test_device_token_for_loopback"
    private var denied = false
    private val client = AssistantClient(OkHttpTransport(origin, true), origin, company, actor, { bearer }, { denied = true })
    private val capabilities = mapOf("card_versions" to listOf(1))

    @After fun close() = server.shutdown()

    private fun response(body: Any) = MockResponse().setHeader("Content-Type", "application/json")
        .setHeader("Cache-Control", "no-store, private")
        .setHeader("X-Assistant-Started-At", "2026-12-29T08:00:00Z")
        .setHeader("X-Assistant-Time", "2026-12-29T08:00:01Z")
        .setBody(CanonicalJsonSerializer.serialize(body))

    @Test fun uploadUsesSeparateOneShotBinaryTransport() {
        val file = listOf(File(".."), File(".")).map { File(it, "contracts/assistant/v1/examples/other.json") }.first { it.exists() }
        val examples = StrictJsonParser.parseObject(file.readText())
        val permit = examples.obj("permit")
        val input = examples.obj("media_turn").obj("input")
        val bytes = ByteArray(83043) { (it % 256).toByte() }
        server.enqueue(response(permit.plain()))
        server.enqueue(response(input.pick("operation_ref", "media_ref") +
            mapOf("protocol_version" to 1, "expires_at" to permit.str("expires_at"))))
        assertEquals(input.plain(), client.upload("image/jpeg", bytes))
        val prepare = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(prefix + "media/prepare", prepare.path)
        val upload = server.takeRequest(2, TimeUnit.SECONDS)!!
        assertEquals(prefix + "media/transfer", upload.path)
        assertEquals("image/jpeg", upload.getHeader("Content-Type"))
        assertEquals("83043", upload.getHeader("Content-Length"))
        assertEquals(permit.str("upload_ref"), upload.getHeader("X-Assistant-Upload"))
        assertEquals(permit.str("operation_ref"), upload.getHeader("X-Assistant-Operation"))
        assertArrayEquals(bytes, upload.body.readByteArray())
        for (request in listOf(prepare, upload)) {
            assertEquals("POST", request.method)
            assertEquals("Bearer $bearer", request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
        }
        assertThrows(IllegalArgumentException::class.java) { client.upload("image/jpeg", ByteArray(2097153)) }
        assertEquals(2, server.requestCount)
    }

    @Test fun noRedirectOrAmbientAuthenticationAndNoBodyRequiredToRevoke() {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", origin + "/forbidden"))
        server.enqueue(MockResponse().setResponseCode(401).setBody("not json"))
        assertThrows(Exception::class.java) { client.post(Endpoint.Capabilities, capabilities) }
        assertEquals(1, server.requestCount)
        assertThrows(AssistantFailure::class.java) { client.post(Endpoint.Capabilities, capabilities) }
        assertTrue(denied)
        assertEquals(2, server.requestCount)
    }

    @Test fun ordinaryTransportDoesNotAcceptArbitraryMethodsOrQueries() {
        val path = prefix + "confirm"
        for (method in HttpMethod.entries.filterNot { it == HttpMethod.POST }) {
            assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.validateMethodAndPath(method, path) }
        }
        for (bad in listOf(path + "?cursor=abc", path + "/other", prefix + "media/transfer")) {
            assertThrows(IllegalArgumentException::class.java) { EndpointSecurity.validateMethodAndPath(HttpMethod.POST, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            EndpointSecurity.validateEndpointQueryParams(path, mapOf("cursor" to "abc"))
        }
    }
}

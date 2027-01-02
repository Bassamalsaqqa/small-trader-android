package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Only the guarded disposable pairing harness supplies this private handoff. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PairedReselectTest {
    private fun <T> success(result: ReadClientResult<T>): T {
        check(result is ReadClientResult.Success)
        return result.value
    }

    @Test fun catalogueIdentity() {
        val path = System.getenv("PAIRED_ASSISTANT_HANDOFF")
        assumeTrue("Requires assigned synthetic paired slot", !path.isNullOrBlank())
        val file = File(checkNotNull(path))
        require(!Files.isSymbolicLink(file.toPath()) && Files.getPosixFilePermissions(file.toPath()).all {
            it == PosixFilePermission.OWNER_READ || it == PosixFilePermission.OWNER_WRITE
        })
        val handoff = StrictJsonParser.parseObject(file.readText())
        for (key in listOf("android", "backend")) {
            require(handoff.str(key).matches(Regex("[a-f0-9]{40}")) &&
                handoff.str(key) == System.getenv("PAIRED_" + key.uppercase() + "_SHA"))
        }
        require(handoff.str("manifest") == "49b107fe2a3951c4a4a1f0c55d8d3c8f3db44bd1951d7c423085ab6584f05877")
        require(handoff.require("expires").asLong() > System.currentTimeMillis() / 1000)
        val origin = "http://127.0.0.1:18400"
        val upstream = OkHttpTransport(origin, allowHttpLoopback = true)
        val device = ClientUuid.random()
        val company = handoff.str("company")
        val actor = handoff.str("actor")
        val client = SmallTraderReadClient(upstream, origin, allowHttpLoopback = true)
        var grants = emptySet<String>()
        var postingScope: PostingScope? = null
        fun login(): String {
            val challenge = success(client.authChallenge(AuthChallengeRequest(device, "paired-test", "android")))
            val result = success(client.authLogin(AuthLoginRequest(challengeId = challenge.challengeId,
                nonce = challenge.nonce, deviceId = device, deviceName = "Synthetic Assistant",
                email = handoff.str("email"), password = handoff.str("password"))))
            check(result is AuthLoginResult.Success && result.response.actor.id.value == actor)
            val token = result.response.token
            val bootstrap = success(client.getBootstrap(token, ServerUlid(company), true))
            check(bootstrap.staff.id.value == actor && bootstrap.companyId.value == company &&
                bootstrap.currencyMinorUnits == 2 && bootstrap.baseCurrency == "ILS")
            grants = bootstrap.staff.permissions.toSet()
            postingScope = PostingScope(bootstrap.walkInCustomerId.value, bootstrap.defaultWarehouse.id.value,
                bootstrap.defaultWarehouse.code)
            return token
        }
        val bearer = login()
        val dir = file.parentFile!!
        fun checkpoint(name: String, body: Body = emptyMap()): Json {
            val tmp = File(dir, "step.tmp")
            tmp.writeText(CanonicalJsonSerializer.serialize(body))
            check(tmp.renameTo(File(dir, "$name.request")))
            val ready = File(dir, "$name.done")
            val until = System.nanoTime() + 120_000_000_000L
            while (!ready.exists()) { check(System.nanoTime() < until); Thread.sleep(100) }
            return StrictJsonParser.parseObject(ready.readText())
        }
        class Memory : Recovery {
            private var current: Json? = null
            override fun read() = current
            override fun replace(expected: Json?, next: Json?) { check(current == expected); current = next }
        }
        for (case in listOf("sku-fresh", "sku-saved", "barcode-fresh", "barcode-saved")) {
            val saved = case.endsWith("-saved")
            val seed = checkpoint(case + "-start")
            val calls = mutableListOf<Pair<TransportRequest, TransportResponse>>()
            var loseEcho = false
            val wire = object : ReadClientTransport {
                override fun execute(request: TransportRequest): TransportResponse {
                    val route = request.path.substringAfter("/companies/$company/")
                    check(!route.endsWith("confirm") || (saved && route == "records/confirm" && calls.none { it.first.path.endsWith("/confirm") }))
                    check(!route.startsWith("posting/") || route.endsWith("capabilities"))
                    val result = upstream.execute(request)
                    calls += request to result
                    if (loseEcho) {
                        loseEcho = false
                        check(request.headers[SALE_RESELECT] == "1" && result.statusCode == 200)
                        check(result.headers.entries.single { it.key.equals(SALE_RESELECT, true) }.value == "1")
                        return TransportResponse(200, result.headers.filterKeys { !it.equals(SALE_RESELECT, true) }, result.body)
                    }
                    return result
                }
            }
            val api = AssistantClient(wire, origin, company, actor, { bearer }, { error("Authentication failed") })
            val session = AssistantSession(api, Memory(), "ILS", true, workflowsEnabled = true,
                recordsEnabled = true, draftsEnabled = true, postingEnabled = true, postingScope = checkNotNull(postingScope),
                recordStore = Memory(), draftStore = Memory(), handoffEnabled = true, recordPermissions = grants,
                recordPricePermission = "sales.invoice.change_price" in grants)
            session.open()
            session.turn(mapOf("kind" to "text", "text" to "Sell 4 ST-301 and 3 ST-502 to Al Nada Books, ILS 1 cash received"))
            val choice = checkNotNull(session.card)
            if (choice.str("kind") == "choice") {
                assertEquals("warehouse", choice.str("field"))
                val option = choice.rows("options").single { it.str("label").endsWith(" · " + seed.str("warehouse").takeLast(6)) }
                session.revise(choice, option.pick("choice_ref") + ("kind" to "choose"))
            }
            val original = checkNotNull(session.card)
            check(session.canSwitch)
            session.switchToCredit(original)
            val flow = session.records
            val source = checkNotNull(flow.state.card)
            source.verifyHandoff(original)
            fun verify(invoice: Json, qty: String, selector: String) {
                val lines = invoice.rows("lines")
                val inputs = invoice.obj("form").rows("lines")
                assertEquals(listOf("ST-301","ST-302").map { handoff.obj("products").str(it) }, lines.map { it.obj("product").str("id") })
                assertEquals(seed.strings("units"), lines.map { it.obj("unit").str("id") })
                assertEquals(listOf("test-ream","test-notebook"), inputs.map { it.str("unit_code").lowercase() })
                assertEquals(listOf("4", qty), lines.map { it.str("quantity") })
                assertEquals(listOf("25.00", "12.00"), lines.map { it.str("unit_price") })
                assertEquals(selector, inputs[1].str("product"))
                assertEquals("ST-302", lines[1].obj("product").str("label"))
                assertEquals((100 + 12 * qty.toInt()).toString() + ".00", invoice.str("total"))
            }
            val before = source.obj("terms")
            verify(before, "3", "ST-302")
            if (saved) {
                flow.save(source)
                flow.openDraft(checkNotNull(flow.state.card))
                assertEquals(before, checkNotNull(flow.state.origin).before)
            }
            check(flow.state.saleReselect)
            val action = if (saved) RecordAction.EditSale else RecordAction.Sale
            val form = before.obj("form")
            val rows = form.rows("lines")
            fun input(qty: String, selector: String) = recordJson(form.properties + ("lines" to listOf(rows[0],
                recordJson(rows[1].properties + mapOf("quantity" to qty, "product" to selector)))))
            fun checkCall(mask: Boolean, status: Int, first: Boolean = false) {
                val (req, response) = calls.last()
                val route = if (!saved) "records/revise" else if (first) "drafts/prepare" else "drafts/revise"
                check(req.path.endsWith("/$route"))
                assertEquals(status, response.statusCode)
                val body = StrictJsonParser.parseObject(checkNotNull(req.body))
                assertEquals(if (mask) listOf(1) else null, body["reselect_lines"]?.asArray()?.elements?.map { it.asInt() })
                assertEquals(if (mask) "1" else null, req.headers[SALE_RESELECT])
            }
            fun refuse(qty: String, mask: Boolean) {
                val parent = flow.state.card
                val failure = assertThrows(AssistantFailure::class.java) {
                    flow.prepare(action, input(qty, "ST-302"), parent, if (mask) listOf(1) else emptyList())
                }
                assertEquals("CANNOT_PREPARE", failure.code)
                checkCall(mask, 422, parent == null)
                check(flow.state.card === parent && !flow.state.revisionLost)
            }
            fun current(qty: String, selector: String): Json {
                val review = checkNotNull(flow.state.card)
                val terms = review.obj("terms")
                if (saved) assertEquals(before, terms.obj("before"))
                verify(if (saved) terms.obj("after") else terms, qty, selector)
                return review
            }
            if (saved) refuse("4", true)
            flow.prepare(action, input("4", "ST-302"), flow.state.card)
            checkCall(false, 200, true)
            val retained = current("4", "ST-302")
            refuse("5", true)
            loseEcho = true
            assertThrows(IllegalArgumentException::class.java) { flow.prepare(action, input("4", "ST-502"), retained, listOf(1)) }
            check(flow.state.revisionLost)
            checkCall(true, 200)
            val lost = calls.last()
            flow.recoverRevision()
            checkCall(true, 200)
            val replay = calls.last()
            assertEquals(lost.first.path, replay.first.path)
            check(lost.first.headers == replay.first.headers && lost.first.body == replay.first.body)
            assertEquals(StrictJsonParser.parseObject(lost.second.body), StrictJsonParser.parseObject(replay.second.body))
            val changed = current("4", "ST-502")
            flow.prepare(action, input("5", "ST-502"), changed)
            checkCall(false, 200)
            val last = current("5", "ST-502")
            refuse("6", false)
            refuse("6", true)
            checkpoint(case + "-end", last.parent() + last.pick("review_digest") + mapOf(
                "source" to source.str("operation_ref"), "replay" to StrictJsonParser.parseObject(lost.first.body!!).str("request_key")))
        }
    }
}

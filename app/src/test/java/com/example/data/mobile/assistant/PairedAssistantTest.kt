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
class PairedAssistantTest {
    private fun <T> success(result: ReadClientResult<T>): T {
        check(result is ReadClientResult.Success)
        return result.value
    }

    @Test fun editedSaleOriginalReceiptAndForeignDenial() {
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
            return token
        }
        var bearer = login()
        val keys = JvmAesGcmCryptoEngine()
        var committed: Json? = null
        var approvals = 0
        var lostRevision: Json? = null
        var lostRecordEdit: Json? = null
        var lostUpdateEdit: Json? = null
        val wire = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                val response = upstream.execute(request)
                if (request.path.endsWith("/workflows/revise") && lostRevision == null) {
                    check(response.statusCode == 200)
                    lostRevision = StrictJsonParser.parseObject(response.body)
                    throw IOException("Simulated lost revision reply")
                }
                if (request.path.endsWith("/records/revise") && lostRecordEdit == null) {
                    check(response.statusCode == 200)
                    lostRecordEdit = StrictJsonParser.parseObject(response.body)
                    throw IOException("Simulated record revision loss")
                }
                if (request.path.endsWith("/updates/revise") && lostUpdateEdit == null) {
                    check(response.statusCode == 200)
                    lostUpdateEdit = StrictJsonParser.parseObject(response.body)
                    throw IOException("Simulated update revision loss")
                }
                if (request.path.endsWith("/confirm")) {
                    approvals++
                    check(response.statusCode == 200)
                    committed = StrictJsonParser.parseObject(response.body)
                    throw IOException("Simulated response loss after server commit")
                }
                return response
            }
        }
        fun api(shop: String) = AssistantClient(wire, origin, shop, actor, { bearer }, { error("Authentication failed") })
        val profiles = handoff["profiles"]?.asString()?.let {
            require(it == "601d83ac8e2b6a393644e454748682b1d9fd2528a49f1f0dc4bf01eed29d02e8")
            true
        } ?: false
        fun session(clientApi: AssistantClient = api(company)) = AssistantSession(clientApi,
            AssistantRecovery(file.parentFile!!, origin, device.value, actor, company, keys), "ILS", true,
            mediaQualified = profiles, profilesEnabled = profiles)
        val first = if (profiles) session(AssistantClient(upstream, origin, company, actor, { bearer },
            { error("Authentication failed") })) else session()
        first.open()
        if (profiles) {
            for (purpose in listOf("memory", "audio")) {
                val pref = first.profiles!!.rows("consent").single { it.str("purpose") == purpose }
                assertFalse(pref.require("allowed").asBoolean())
                first.consent(pref)
            }
            first.media("audio/mp4", File(file.parentFile, "audio.mp4").readBytes())
            val transcript = checkNotNull(first.card)
            assertEquals("قبضت خمس…", transcript.str("text"))
            assertTrue(transcript.require("uncertain").asBoolean())
            assertThrows(IllegalArgumentException::class.java) { first.acceptTranscript(transcript, transcript.str("text")) }
            first.acceptTranscript(transcript, handoff.str("correction"))
        } else {
            first.turn(mapOf("kind" to "text", "text" to handoff.str("instruction")))
        }
        val before = checkNotNull(first.card)
        assertEquals("172.00", before.obj("terms").str("total"))
        val lines = before.obj("terms").rows("lines")
        val products = handoff.obj("products")
        val paper = lines.single { it.obj("product").str("id") == products.str("ST-301") }
        val offer = paper.obj("offer")
        assertEquals(handoff.str("source"), offer.obj("source").str("source_invoice_id"))
        first.revise(before, offer.pick("choice_ref") + ("kind" to "choose"))
        val review = checkNotNull(first.card)
        val terms = review.obj("terms")
        val revised = terms.rows("lines")
        val expected = mapOf("ST-301" to ("4" to "24.00"), "ST-302" to ("3" to "12.00"), "ST-303" to ("2" to "18.00"))
        assertEquals(expected.size, lines.size)
        assertEquals(expected.size, revised.size)
        for ((sku, values) in expected) {
            val (quantity, price) = values
            val product = products.str(sku)
            val initial = lines.single { it.obj("product").str("id") == product }
            val edited = revised.single { it.obj("product").str("id") == product }
            assertEquals(quantity, initial.str("quantity"))
            assertEquals(if (sku == "ST-301") "25.00" else price, initial.str("unit_price"))
            assertEquals(initial.str("line_ref"), edited.str("line_ref"))
            assertEquals(initial.obj("unit"), edited.obj("unit"))
            assertEquals(quantity, edited.str("quantity"))
            assertEquals(price, edited.str("unit_price"))
            if (sku == "ST-301") {
                assertEquals("selected_prior", edited.obj("basis").str("kind"))
                assertEquals(offer.obj("source"), edited.obj("basis").obj("source"))
            }
        }
        assertEquals("168.00", terms.str("total"))
        assertEquals("100.00", terms.str("cash_received"))
        assertEquals("68.00", terms.str("due"))
        val visible = if (profiles) session().also { resumed ->
            resumed.open()
            resumed.workspace()
            val item = resumed.card!!.rows("pending").single()
            assertEquals(review.parent(), item.parent())
            resumed.resume(item)
            val refreshed = checkNotNull(resumed.card)
            assertEquals(terms, refreshed.obj("terms"))
            assertNotEquals(review.str("action_ref"), refreshed.str("action_ref"))
            assertThrows(IllegalStateException::class.java) { resumed.confirm(review) }
        } else first
        assertThrows(IOException::class.java) { visible.confirm(checkNotNull(visible.card)) }
        bearer = login()
        val restored = session()
        restored.open()
        val original = checkNotNull(restored.pending)
        if (profiles) {
            restored.loadWithdrawals()
            restored.consent(restored.withdrawals!!.single { it.str("purpose") == "audio" })
            assertFalse(restored.withdrawals!!.any { it.str("purpose") == "audio" })
            assertEquals(original, restored.pending)
            assertEquals(1, approvals)
        }
        val denial = assertThrows(AssistantFailure::class.java) {
            api(handoff.str("foreign")).post(Endpoint.Status, original.event() + ("lookup_id" to uuid()))
        }
        assertEquals("DENIED", denial.code)
        restored.lookup()
        val receipt = checkNotNull(restored.card)
        check(receipt.str("state") == "committed" && receipt == committed && approvals == 1)
        val results = mutableListOf<Json>()
        handoff["workflows"]?.let { pin ->
            require(pin.asString() == "c34fe5ae2fe23081323f69f4c886e80bf0ed73e9043da74e47ea952ca518f2e3")
            restored.done()
            val forms = listOf(
                MoneyForm(MoneyAction.Receive, "50.00", "الصندوق - ILS", "الندى", "INV-1032"),
                MoneyForm(MoneyAction.Pay, "25.00", "Cash - ILS", "Paper"),
                MoneyForm(MoneyAction.Expense, "30.25", "Cash - ILS", "Electricity"),
                MoneyForm(MoneyAction.Transfer, "20.00", "Cash - ILS", "Main Bank")
            )
            for ((index, input) in forms.withIndex()) {
                val worker = AssistantSession(api(company), AssistantRecovery(file.parentFile!!, origin, device.value,
                    actor, company, keys), "ILS", true, workflowsEnabled = true)
                worker.open()
                assertTrue(input.action in worker.workflows)
                worker.prepareWork(input.copy(amount = "10.00"), index == 0)
                val old = checkNotNull(worker.card)
                if (index == 0) {
                    assertThrows(IOException::class.java) { worker.prepareWork(input, true, old) }
                    assertTrue(worker.revisionLost)
                    assertThrows(IllegalStateException::class.java) { worker.confirm(old) }
                    worker.recoverRevision()
                    assertEquals(checkNotNull(lostRevision), worker.card)
                } else {
                    worker.prepareWork(input, false, old)
                }
                val revisedWork = checkNotNull(worker.card)
                assertThrows(IllegalStateException::class.java) { worker.confirm(old) }
                if (index == 0) {
                    val invoice = revisedWork.obj("terms").rows("allocations").single()
                    assertEquals(handoff.str("source"), invoice.str("id"))
                    assertEquals("144.00", invoice.str("outstanding"))
                }
                assertThrows(IOException::class.java) { worker.confirm(revisedWork) }
                // Original status must still work when new workflow discovery is disabled.
                val recovery = session()
                recovery.open()
                val proof = checkNotNull(recovery.pending)
                assertTrue(proof.workflow)
                val rejected = assertThrows(AssistantFailure::class.java) {
                    api(handoff.str("foreign")).work(Workflow.Status, proof.event() + ("lookup_id" to uuid()))
                }
                assertEquals("DENIED", rejected.code)
                recovery.lookup()
                val originalWork = checkNotNull(recovery.card)
                assertEquals(committed, originalWork)
                assertEquals(index + 2, approvals)
                assertEquals(revisedWork.obj("terms"), originalWork.obj("terms"))
                results += originalWork
                recovery.done()
            }
        }
        val saved = mutableListOf<Json>()
        handoff["records"]?.let { pin ->
            require(pin.asString() == "e15f1ae38ced251d53420642149c23e34f63f5f21693b43297f8017bddab4da3")
            require(results.size == 4)
            val directory = checkNotNull(file.parentFile)
            fun storage() = AssistantRecovery(directory, origin, device.value, actor, company, keys, records = true)
            fun records(enabled: Boolean) = AssistantSession(api(company),
                AssistantRecovery(directory, origin, device.value, actor, company, keys), "ILS", true,
                enabled = enabled, workflowsEnabled = enabled, recordsEnabled = enabled, recordStore = storage())
            for ((i, action) in RecordAction.entries.filterNot { it.update }.withIndex()) {
                val worker = records(true)
                worker.open()
                assertTrue(action in worker.recordState.actions)
                val flow = worker.records
                flow.prepare(action, syntheticForm(action, false))
                val old = checkNotNull(flow.state.card)
                val updated = syntheticForm(action, true)
                if (i == 0) {
                    assertThrows(IOException::class.java) { flow.prepare(action, updated, old) }
                    assertTrue(flow.state.revisionLost)
                    flow.recoverRevision()
                    assertEquals(lostRecordEdit, flow.state.card)
                } else flow.prepare(action, updated, old)
                assertThrows(IllegalStateException::class.java) { flow.save(old) }
                val review = checkNotNull(flow.state.card)
                if (action.draft) {
                    val terms = review.obj("terms")
                    assertEquals("50.00", terms.str("total"))
                    assertEquals(handoff.obj("products").str("ST-301"), terms.rows("lines").single().obj("product").str("id"))
                }
                assertThrows(IOException::class.java) { flow.save(review) }
                if (i == 0) bearer = login()
                val recovered = records(false)
                recovered.open()
                assertEquals(action, recovered.recordState.action)
                val proof = checkNotNull(storage().read())
                val denied = assertThrows(AssistantFailure::class.java) {
                    api(handoff.str("foreign")).record(Record.Status, proof.event() + ("lookup_id" to uuid()))
                }
                assertEquals("DENIED", denied.code)
                recovered.records.lookup()
                val result = checkNotNull(recovered.recordState.card)
                assertEquals(committed, result)
                assertEquals(if (action.draft) "draft" else "active", recovered.recordState.lifecycle)
                assertEquals(i + 6, approvals)
                saved += result
                recovered.finishRecord()
                assertNull(storage().read())
            }
        }
        val summary = receipt.pick("invoice_id", "payment_id", "invoice_number", "payment_receipt_number",
            "client_event_id", "operation_ref") + ("workflows" to results) + ("records" to saved)
        File(file.parentFile, "assistant-result.json").writeText(CanonicalJsonSerializer.serialize(summary))
        handoff["updates"]?.let { pin ->
            require(pin.asString() == "fcbea43579eb31425353c8f5f1a7f897297d918f6672f1a10c6f5a1fbf9e27c8")
            require(saved.size == 5)
            val dir = checkNotNull(file.parentFile)
            check(File(dir, "updates.request").createNewFile())
            val ready = File(dir, "updates.ready")
            val deadline = System.nanoTime() + 150_000_000_000L
            while (!ready.exists()) {
                check(System.nanoTime() < deadline)
                Thread.sleep(100)
            }
            val updates = mutableListOf<Json>()
            fun storage() = AssistantRecovery(dir, origin, device.value, actor, company, keys, records = true)
            val originals = listOf(saved[3], saved[0], saved[1])
            for ((index, action) in listOf(RecordAction.Convert, RecordAction.EditCustomer, RecordAction.EditVendor).withIndex()) {
                val original = originals[index]
                fun input(revised: Boolean): Json = if (action == RecordAction.Convert)
                    recordJson(mapOf("quotation_number" to original.obj("record").str("number"),
                        "warehouse" to if (revised) "WH-SECOND" else null))
                else recordJson(mapOf("party" to original.obj("record").str("number"),
                    "changes" to mapOf("phone" to if (revised) "00503" else "00502")))
                val flow = RecordSession(api(company), storage()) { android.os.SystemClock.elapsedRealtime() }
                flow.discover(update = true)
                assertTrue(action in flow.state.actions)
                flow.prepare(action, input(false))
                val firstReview = checkNotNull(flow.state.card)
                if (index == 0) {
                    assertThrows(IOException::class.java) { flow.prepare(action, input(true), firstReview) }
                    flow.recoverRevision()
                    assertEquals(lostUpdateEdit, flow.state.card)
                } else flow.prepare(action, input(true), firstReview)
                assertThrows(IllegalStateException::class.java) { flow.save(firstReview) }
                val revised = checkNotNull(flow.state.card)
                val terms = revised.obj("terms")
                if (action == RecordAction.Convert) {
                    assertEquals(original.obj("record").str("id"), terms.obj("source").str("id"))
                    assertEquals("50.00", terms.str("total"))
                } else {
                    assertEquals(original.obj("record").str("id"), terms.obj("party").str("id"))
                    assertEquals("00501", terms.obj("before").str("phone"))
                    assertEquals("00503", terms.obj("after").str("phone"))
                }
                assertThrows(IOException::class.java) { flow.save(revised) }
                if (index == 0) bearer = login()
                val recovered = AssistantSession(api(company),
                    AssistantRecovery(dir, origin, device.value, actor, company, keys), "ILS", false,
                    enabled = false, recordStore = storage())
                recovered.open()
                assertEquals(action, recovered.recordState.action)
                val proof = checkNotNull(storage().read())
                val denied = assertThrows(AssistantFailure::class.java) {
                    api(handoff.str("foreign")).record(Record.Status, proof.event() + ("lookup_id" to uuid()), true)
                }
                assertEquals("DENIED", denied.code)
                recovered.records.lookup()
                val result = checkNotNull(recovered.recordState.card)
                assertEquals(committed, result)
                assertEquals(if (index == 0) "draft" else "active", recovered.recordState.lifecycle)
                assertEquals(index + 11, approvals)
                recovered.finishRecord()
                assertNull(storage().read())
                updates += result
                val historical = api(company).record(Record.Status, original.event() + ("lookup_id" to uuid()))
                assertEquals(original, historical.card)
                assertEquals(if (index == 0) "converted" else "changed", historical.lifecycle)
            }
            File(dir, "updates-result.json").writeText(CanonicalJsonSerializer.serialize(updates))
        }
    }

    private fun syntheticForm(action: RecordAction, revised: Boolean): Json {
        val form = when (action) {
            RecordAction.Convert, RecordAction.EditCustomer, RecordAction.EditVendor -> error("Not a creation")
            RecordAction.Customer, RecordAction.Vendor -> {
                val vendor = action == RecordAction.Vendor
                mapOf("name_ar" to if (vendor) "ورّاق" else null, "name_en" to if (vendor) null else "Rose Books",
                    "code" to if (vendor) "v-01" else "C-01", "phone" to if (revised) "00501" else null,
                    "preferred_locale" to if (vendor) "ar" else "en", "currency" to "ILS")
            }
            RecordAction.Product -> mapOf("name_ar" to null, "name_en" to "Exercise book", "sku" to "BOOK-01",
                "unit_code" to "test-ream", "barcode" to "0001234", "track_expiry" to true,
                "sale_price" to if (revised) "4.00" else "3.00")
            RecordAction.Sale, RecordAction.Quote -> {
                val line = mapOf("product" to "ST-301", "unit_code" to "test-ream",
                    "quantity" to if (revised) "2" else "1", "unit_price" to null, "tax_code" to null)
                mapOf("customer" to "Al Nada Books", "document_locale" to "en", "lines" to listOf(line)) +
                    if (action == RecordAction.Sale) mapOf("warehouse" to null, "due_date" to null)
                    else mapOf("expiry_date" to null)
            }
        }
        return recordJson(form)
    }
}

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
            require(it == "9c8ec2712748f4ad8c53d2cc4622fa32fca835b8d9c4c7cc170f0d2ee6920b0f")
            true
        } ?: false
        fun session(clientApi: AssistantClient = api(company)) = AssistantSession(clientApi,
            AssistantRecovery(file.parentFile!!, origin, device.value, actor, company, keys), "ILS", true,
            mediaQualified = profiles, profilesEnabled = profiles)
        val first = if (profiles) session(AssistantClient(upstream, origin, company, actor, { bearer },
            { error("Authentication failed") })) else session()
        first.open()
        if (profiles) {
            assertFalse("catalogue.sale-price" in first.profiles!!.strings("metrics"))
            if (handoff["follow_up"] != null) {
                require(handoff.str("follow_up") == "1")
                val month = java.time.YearMonth.from(java.time.LocalDate.parse(handoff.str("shop_date"))).minusMonths(1)
                val period = month.atDay(1).toString() + " - " + month.atEndOfMonth()
                for (arabic in listOf(false, true)) {
                    val sales = AssistantSession(api(company),
                        AssistantRecovery(file.parentFile!!, origin, device.value, actor, company, keys), "ILS", false,
                        profilesEnabled = true, followUpsEnabled = true, recordPermissions = grants)
                    sales.open()
                    sales.ask(if (arabic) "كم بعنا هالشهر ILS؟" else "Sales this month in ils")
                    sales.followUp(checkNotNull(sales.salesTurn),
                        if (arabic) "نفس الشي الشهر الماضي بعد المرتجعات؟" else "Same as last month but after returns?")
                    val result = checkNotNull(sales.card)
                    assertEquals("sales.summary", result.str("metric"))
                    val values = result.rows("rows").map { it.str("value") }
                    assertTrue(period in values && "ILS" in values)
                    assertNull(sales.salesTurn)
                    assertNull(sales.pending)
                    assertEquals(0, approvals)
                }
            }
            val reader = AssistantSession(api(company),
                AssistantRecovery(file.parentFile!!, origin, device.value, actor, company, keys), "ILS", false,
                profilesEnabled = true, cataloguePricesEnabled = true, recordPermissions = grants)
            reader.open()
            assertTrue("catalogue.sale-price" in reader.profiles!!.strings("metrics"))
            reader.ask("Price of ST-301")
            val insight = checkNotNull(reader.card)
            assertEquals("catalogue.sale-price", insight.str("metric"))
            val rows = insight.rows("rows")
            assertTrue(rows[0].str("value") in setOf("A4 paper", "ورق A4"))
            assertTrue(rows[1].str("value") in setOf("ream", "رزمة"))
            assertEquals("25.00", rows[2].str("value"))
            assertEquals("ILS", rows[2].str("currency"))
            assertEquals(0, approvals)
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
                flow.discover(RecordProfile.Change)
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
                    api(handoff.str("foreign")).record(Record.Status, proof.event() + ("lookup_id" to uuid()), RecordProfile.Change)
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
            handoff["drafts"]?.let { draftPin ->
                require(draftPin.asString() == "d9b4c173698267625f5667c196155ca12031814a2c536a1aeef25f3256ffe900")
                require(handoff.str("catalog") == "73c089a8a403f0c75605aa73916525c730ea280ba2db7ba5854f9adad1d5dc91")
                check(File(dir, "edits.request").createNewFile())
                val until = System.nanoTime() + 150_000_000_000L
                while (!File(dir, "edits.ready").exists()) {
                    check(System.nanoTime() < until)
                    Thread.sleep(100)
                }
                val evidence = mutableListOf<Json>()
                val drafts = AssistantRecovery(dir, origin, device.value, actor, company, keys, drafts = true)
                val amendments = AssistantRecovery(dir, origin, device.value, actor, company, keys, amendments = true)
                val postings = handoff["posting"] != null
                fun session() = RecordSession(api(company), storage(), false, drafts, true, amendments, postings,
                    grants, postings, postings, postingScope, purchaseReturnsEnabled = handoff["returns"] != null) {
                    android.os.SystemClock.elapsedRealtime()
                }
                fun recover(flow: RecordSession, action: RecordAction): RecordSession {
                    val review = checkNotNull(flow.state.card)
                    assertThrows(IOException::class.java) { flow.save(review) }
                    val next = session()
                    assertTrue(next.restore())
                    val proof = checkNotNull(when {
                        action == RecordAction.EditPurchase || action == RecordAction.ReceivePurchase -> amendments.read()
                        action.editingDraft -> drafts.read()
                        else -> storage().read()
                    })
                    assertNull(proof["action_ref"])
                    val denied = assertThrows(AssistantFailure::class.java) {
                        api(handoff.str("foreign")).record(Record.Status, proof.event() + ("lookup_id" to uuid()), action.profile)
                    }
                    assertEquals("DENIED", denied.code)
                    next.lookup()
                    assertEquals(committed, next.state.card)
                    assertEquals(action, next.state.action)
                    val lifecycle = when (action) {
                        RecordAction.MarkSent -> "sent"
                        RecordAction.Accept -> "accepted"
                        RecordAction.Reject -> "rejected"
                        RecordAction.Reopen -> "draft"
                        else -> when {
                            action.posting || action.opening || action.movement || action.payroll || action.returning -> "posted"
                            action.draft -> "draft"
                            else -> "active"
                        }
                    }
                    assertEquals(lifecycle, next.state.lifecycle)
                    evidence += checkNotNull(next.state.card)
                    assertEquals(13 + evidence.size, approvals)
                    return next
                }
                val product = session()
                product.discover(RecordProfile.Catalog)
                fun price(value: String) = recordJson(mapOf("sku" to "BOOK-01", "changes" to mapOf("sale_price" to value)))
                product.prepare(RecordAction.EditProduct, price("4.15"))
                product.prepare(RecordAction.EditProduct, price("4.25"), product.state.card)
                assertEquals("4.00", product.state.card!!.obj("terms").obj("before").str("sale_price"))
                recover(product, RecordAction.EditProduct).finish()
                assertEquals(saved[2].obj("record"), evidence.single().obj("record"))
                for (edit in listOf(RecordAction.EditSale, RecordAction.EditQuote)) {
                    val type = edit.documentType
                    var flow = session()
                    flow.discover()
                    flow.prepare(type, syntheticForm(type, true))
                    flow = recover(flow, type)
                    val initial = checkNotNull(flow.state.card)
                    for ((quantity, total) in listOf("4" to "100.00", "2" to "50.00")) {
                        flow.openDraft(checkNotNull(flow.state.card))
                        val before = checkNotNull(flow.state.origin).before
                        assertEquals(if (quantity == "4") "50.00" else "100.00", before.str("total"))
                        val form = before.obj("form")
                        val line = form.rows("lines").single()
                        fun proposed(amount: String) = Json(form.properties + ("lines" to StrictJsonArray(
                            listOf(Json(line.properties + ("quantity" to StrictJsonString(amount))))
                        )))
                        flow.prepare(edit, proposed("3"))
                        val parent = checkNotNull(flow.state.card)
                        flow.prepare(edit, proposed(quantity), parent)
                        assertThrows(IllegalStateException::class.java) { flow.save(parent) }
                        assertEquals(total, flow.state.card!!.obj("terms").obj("after").str("total"))
                        flow = recover(flow, edit)
                        assertEquals(initial.obj("record"), flow.state.card!!.obj("record"))
                    }
                    val stale = assertThrows(AssistantFailure::class.java) {
                        api(company).openDraft(edit, initial.str("operation_ref"))
                    }
                    assertEquals("STALE_REVIEW", stale.code)
                    val old = api(company).record(Record.Status, initial.event() + ("lookup_id" to uuid()))
                    assertEquals(initial, old.card)
                    assertEquals("changed", old.lifecycle)
                    flow.finish()
                    assertNull(drafts.read())
                    assertNull(storage().read())
                }
                File(dir, "edits-result.json").writeText(CanonicalJsonSerializer.serialize(evidence))
                handoff["purchases"]?.let { purchasePin ->
                    require(purchasePin.asString() == "d97916bb64be6d1ac1d6667471ae9a2eba8a846b124c4e335d1695c715a9b251")
                    require(handoff.str("directories") == "0155098c5c687ca1bc9edb90a95576196e342a7f09dbd610b44c4660615971c4")
                    require(handoff.str("quotes") == "2181bbd3d1cdf0c37ee4c442ecd13f00ce551e29ba26c27f68c1f446136e05de")
                    check(File(dir, "extensions.request").createNewFile())
                    val waitUntil = System.nanoTime() + 150_000_000_000L
                    while (!File(dir, "extensions.ready").exists()) {
                        check(System.nanoTime() < waitUntil)
                        Thread.sleep(100)
                    }
                    fun submit(action: RecordAction, input: Json, changed: Json? = null): Json {
                        val flow = session()
                        flow.discover(action.profile)
                        flow.prepare(action, input)
                        if (changed != null) flow.prepare(action, changed, checkNotNull(flow.state.card))
                        if (action.returning) {
                            val terms = checkNotNull(flow.state.card).obj("terms")
                            val sale = action == RecordAction.SaleReturn
                            assertEquals(if (sale) "1.000000" else "10.000000", terms.str("quantity_base"))
                            assertEquals(if (sale) "25.00" else "1.02", terms.str("total"))
                            assertEquals(if (sale) "50.00" else "4.08", terms.str("outstanding_before"))
                            assertEquals(if (sale) "25.00" else "3.06", terms.str("outstanding_after"))
                        }
                        if (action == RecordAction.OpeningStock) {
                            val terms = checkNotNull(flow.state.card).obj("terms")
                            assertEquals("2.000000", terms.str("warehouse_after"))
                            assertEquals("2.000000", terms.str("lot_after"))
                        }
                        if (action.purchase) writePurchaseSelection(File(dir, "purchase-selection.json"),
                            checkNotNull(flow.state.card), handoff.obj("products"))
                        if (action.quoteStatus) assertEquals("status_only_no_contact", flow.state.card!!.obj("terms").str("effect"))
                        val verified = recover(flow, action)
                        val result = checkNotNull(verified.state.card)
                        if (!postings || action != RecordAction.PurchaseDraft) verified.finish()
                        return result.obj("record")
                    }
                    for ((create, rename) in listOf(RecordAction.CreateUnit to RecordAction.RenameUnit,
                        RecordAction.CreateWarehouse to RecordAction.RenameWarehouse)) {
                        val code = if (create == RecordAction.CreateUnit) "0015" else "0016"
                        val precision = if (create == RecordAction.CreateUnit) mapOf("allows_fraction" to true, "decimal_places" to 4)
                            else emptyMap()
                        val original = submit(create, recordJson(mapOf("code" to code, "name_ar" to "سجل تجريبي",
                            "name_en" to null) + precision))
                        fun renameTo(value: String) = recordJson(mapOf("code" to code, "changes" to mapOf("name_en" to value)))
                        assertEquals(code, original.str("number"))
                        assertEquals(original, submit(rename, renameTo("First"), renameTo("Revised")))
                    }
                    val first = evidence[6].obj("record")
                    val second = submit(RecordAction.Quote, syntheticForm(RecordAction.Quote, true))
                    for ((document, decision) in listOf(first to RecordAction.Accept, second to RecordAction.Reject)) {
                        val input = recordJson(mapOf("quotation_number" to document.str("number")))
                        val transitions = if (document == first)
                            listOf(RecordAction.MarkSent, RecordAction.Reopen, RecordAction.MarkSent, decision)
                        else listOf(RecordAction.MarkSent, decision)
                        for (transition in transitions) assertEquals(document, submit(transition, input))
                    }
                    fun purchase(quantity: String, number: String = "00023") = recordJson(mapOf("vendor" to "الورق", "vendor_invoice_number" to number,
                        "warehouse" to null, "document_locale" to "ar", "due_date" to null, "lines" to listOf(
                            mapOf("product" to "ST-301", "quantity" to quantity, "unit_cost" to "1.02", "unit_code" to null, "tax_code" to null),
                            mapOf("product" to "ST-302", "quantity" to "1", "unit_cost" to "0.00", "unit_code" to null, "tax_code" to null))))
                    val target = submit(RecordAction.PurchaseDraft, purchase("2"), purchase("3"))
                    assertSame(StrictJsonNull, target["number"])
                    assertEquals(32, approvals)
                    File(dir, "extensions-result.json").writeText(CanonicalJsonSerializer.serialize(evidence.drop(7)))
                    if (postings) {
                        require(handoff.str("posting") == "7316f2e5d51b496cefad60ff1bd145b6bca7dd77f1c542ceff2f3c4001d65fa8")
                        check(File(dir, "posting.request").createNewFile())
                        val deadlinePosting = System.nanoTime() + 150_000_000_000L
                        while (!File(dir, "posting.ready").exists()) {
                            check(System.nanoTime() < deadlinePosting)
                            Thread.sleep(100)
                        }
                        val start = evidence.size
                        fun post(flow: RecordSession, action: RecordAction, total: String) {
                            val receipt = checkNotNull(flow.state.card)
                            flow.checkPosting(receipt)
                            assertEquals(action, flow.state.authorizedPost)
                            flow.reviewPosting(receipt, action == RecordAction.ReceivePurchase)
                            val terms = checkNotNull(flow.state.card).obj("terms")
                            assertEquals(total, terms.str("amount_due"))
                            assertEquals("0.00", terms.str("paid"))
                            val posted = recover(flow, action)
                            val official = checkNotNull(posted.state.card).obj("record")
                            assertEquals(receipt.obj("record")["id"], official["id"])
                            assertTrue(official.str("number").isNotBlank())
                            posted.finish()
                        }
                        val order = session()
                        assertTrue(order.restore())
                        order.lookup()
                        order.openDraft(checkNotNull(order.state.card))
                        order.prepare(RecordAction.EditPurchase, purchase("4"))
                        val edited = recover(order, RecordAction.EditPurchase)
                        assertEquals(target, edited.state.card!!.obj("record"))
                        post(edited, RecordAction.ReceivePurchase, "4.08")
                        val sale = session()
                        sale.discover()
                        sale.prepare(RecordAction.Sale, syntheticForm(RecordAction.Sale, true))
                        post(recover(sale, RecordAction.Sale), RecordAction.CreditSale, "50.00")
                        val source = handoff.str("warehouse_code")
                        val stock = mapOf("product" to "ST-302", "unit_code" to "test-notebook", "quantity" to "2",
                            "lot_number" to null, "reason" to "Shelf count")
                        submit(RecordAction.Transfer, recordJson(stock + mapOf("source" to source, "destination" to "WH-SECOND")))
                        submit(RecordAction.Increase, recordJson(stock + mapOf("warehouse" to source,
                            "expiry_date" to null, "unit_cost_base" to null)))
                        for ((action, party) in listOf(RecordAction.CustomerOpening to saved[0], RecordAction.VendorOpening to saved[1])) {
                            submit(action, recordJson(mapOf("party_code" to party.obj("record").str("number"),
                                "opening_date" to handoff.str("shop_date"), "due_date" to null,
                                "amount" to "14.10", "original_reference" to "00012")))
                        }
                        assertEquals(40, approvals)
                        File(dir, "posting-result.json").writeText(CanonicalJsonSerializer.serialize(evidence.drop(start)))
                        if (handoff["staff"] != null) {
                            check(File(dir, "staff.request").createNewFile())
                            val deadline = System.nanoTime() + 150_000_000_000L
                            while (!File(dir, "staff.ready").exists()) {
                                check(System.nanoTime() < deadline)
                                Thread.sleep(100)
                            }
                            val offset = evidence.size
                            verifyStaffPair(api(company), handoff, saved.take(2), ::submit)
                            if (handoff["sharing"] != null) {
                                verifySharingPair(handoff, upstream, origin, { bearer }, grants) {
                                    AssistantRecovery(dir, origin, device.value, actor, company, keys, sharing = true)
                                }
                            }
                            if (handoff["aliases"] != null) {
                                val day = handoff.str("shop_date")
                                val record = saved[0].obj("record")
                                val query = StatementQuery("customers.statement", record.str("number"), "ILS", day, day)
                                val shortcuts = AssistantSession(api(company), AssistantRecovery(dir, origin, device.value, actor, company, keys),
                                    "ILS", false, profilesEnabled = true, statementsEnabled = true, aliasesEnabled = true,
                                    aliasAccess = { true }, recordPermissions = grants)
                                shortcuts.open()
                                assertNotNull(shortcuts.aliases.memory)
                                shortcuts.showStatement(query)
                                assertEquals(record.str("id"), shortcuts.statements.partyId)
                                // Another seeded customer is named الندى. It cannot become this customer's shortcut.
                                val collision = assertThrows(AssistantFailure::class.java) {
                                    shortcuts.saveShortcut("الندى", shortcuts.statements)
                                }
                                assertEquals("STALE_REVIEW", collision.code)
                                assertNull(shortcuts.aliases.notice)
                                shortcuts.saveShortcut("دفتر التجربة", shortcuts.statements)
                                assertEquals("saved", shortcuts.aliases.notice)
                                shortcuts.closeStatement()
                                shortcuts.findShortcut("دفتر التجربة")
                                assertNull(shortcuts.statements.result)
                                val suggestion = checkNotNull(shortcuts.aliases.choice)
                                assertEquals("native", suggestion.match!!.str("source"))
                                shortcuts.selectShortcut(suggestion, query)
                                assertEquals(record.str("id"), shortcuts.statements.partyId)
                                assertTrue(shortcuts.statements.result!!.rows("rows").any { it.str("type") == "opening_balance" })
                                shortcuts.closeStatement()
                                shortcuts.requestForget("Forget shortcut دفتر التجربة")
                                assertTrue(shortcuts.aliases.deleting)
                                shortcuts.forgetShortcut(checkNotNull(shortcuts.aliases.choice))
                                shortcuts.findShortcut("دفتر التجربة")
                                assertNull(shortcuts.aliases.choice!!.revision)
                                assertNull(shortcuts.aliases.choice!!.match)
                                assertNull(shortcuts.pending)
                            }
                            assertEquals(48, approvals)
                            File(dir, "staff-result.json").writeText(CanonicalJsonSerializer.serialize(evidence.drop(offset)))
                            if (handoff["returns"] != null) {
                                require(handoff.str("returns") == "e3a2d829ae97bd427099e5fb0186c6a15cb624e06ad86bff42c8302953ba6595")
                                require(handoff.str("stock_openings") == "2b486650a84ff4c6b0db0beb7dc823154f4039c31c6331c1514956fa80bb87d3")
                                check(File(dir, "returns.request").createNewFile())
                                val deadlineReturns = System.nanoTime() + 150_000_000_000L
                                while (!File(dir, "returns.ready").exists()) {
                                    check(System.nanoTime() < deadlineReturns)
                                    Thread.sleep(100)
                                }
                                val prior = evidence.size
                                for ((action, index) in listOf(RecordAction.SaleReturn to 3, RecordAction.PurchaseReturn to 1)) {
                                    val original = evidence[start + index].obj("record")
                                    submit(action, recordJson(mapOf(action.sourceKey + "_number" to original.str("number"),
                                        "sku" to "ST-301", "quantity" to "1", "reason" to "Wrong size")))
                                }
                                submit(RecordAction.OpeningStock, recordJson(mapOf("product" to "BOOK-01",
                                    "warehouse" to source, "unit_code" to "test-ream", "quantity" to "2",
                                    "unit_cost_base" to "3.25", "reason" to "Initial count", "lot_number" to "00007",
                                    "expiry_date" to java.time.LocalDate.parse(handoff.str("shop_date")).plusYears(1).toString())))
                                assertEquals(51, approvals)
                                File(dir, "returns-result.json").writeText(CanonicalJsonSerializer.serialize(evidence.drop(prior)))
                                if (handoff["clarifications"] != null) {
                                    // Simulate a second client whose confirmation was delayed until after retirement.
                                    val retiredOnly = object : ReadClientTransport {
                                        override fun execute(request: TransportRequest): TransportResponse {
                                            check(request.path == "/api/mobile/assistant/v1/companies/$company/confirm")
                                            return upstream.execute(request).also { assertEquals(409, it.statusCode) }
                                        }
                                    }
                                    val lateClient = AssistantClient(retiredOnly, origin, company, actor, { bearer }, { error("Authentication failed") })
                                    verifyClarifications(dir, handoff, api(company), grants, checkNotNull(postingScope), terms, lateClient)
                                    assertEquals(51, approvals)
                                    handoff["purchase_lifecycle"]?.let { pin ->
                                        require(pin.asString() == "f412674d8f965ac00da84e816607bd15e04f47d75706abafca77723aa6a624de")
                                        verifyDeletedPurchase(dir, upstream, origin, company, actor, bearer, ::storage,
                                            purchase("3", "00024"), handoff.obj("products"), amendments, grants, checkNotNull(postingScope))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun writePurchaseSelection(file: File, review: Json, products: Json) {
        val terms = review.obj("terms")
        assertEquals("3.06", terms.str("total"))
        val lines = terms.rows("lines")
        assertEquals(2, lines.size)
        val selections = lines.mapIndexed { index, line ->
            val productId = line.obj("product").str("id")
            assertEquals(products.str("ST-30" + (index + 1)), productId)
            mapOf("product" to productId, "unit" to line.obj("unit").str("id"))
        }
        file.writeText(CanonicalJsonSerializer.serialize(
            mapOf("warehouse" to terms.obj("warehouse").str("id"), "lines" to selections)))
    }

    private fun verifyDeletedPurchase(dir: File, upstream: ReadClientTransport, origin: String, company: String,
        actor: String, bearer: String, storage: () -> Recovery, form: Json, products: Json,
        amendments: Recovery, grants: Set<String>, scope: PostingScope) {
        fun checkpoint(step: String) {
            check(File(dir, "purchase-$step.request").createNewFile())
            val deadline = System.nanoTime() + 150_000_000_000L
            while (!File(dir, "purchase-$step.ready").exists()) {
                check(System.nanoTime() < deadline)
                Thread.sleep(100)
            }
        }
        checkpoint("baseline")
        assertNull(storage().read())
        var original: Json? = null
        val wire = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                val route = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/purchases/")
                check(route in if (original == null) setOf("capabilities", "prepare", "confirm") else setOf("status"))
                val header = "X-Assistant-Receipt-Lifecycle"
                if (route == "confirm" || route == "status") assertEquals("2", request.headers[header])
                val response = upstream.execute(request)
                if (route == "confirm") {
                    assertEquals(200, response.statusCode)
                    assertFalse(response.headers.keys.any { it.equals(header, true) })
                    assertEquals("draft", response.headers.entries.single { it.key.equals("X-Assistant-Record-Status", true) }.value)
                    original = StrictJsonParser.parseObject(response.body)
                    throw IOException("Simulated lost purchase acknowledgement")
                }
                return response
            }
        }
        val api = AssistantClient(wire, origin, company, actor, { bearer }, { error("Authentication failed") }, receiptLifecycle = true)
        fun session() = RecordSession(api, storage(), amendments = amendments, amendmentsEnabled = true,
            receivingEnabled = true, recordPermissions = grants, postingScope = scope) { android.os.SystemClock.elapsedRealtime() }
        assertTrue(RecordAction.ReceivePurchase.canPostDraft(grants))
        val action = RecordAction.PurchaseDraft
        val flow = session()
        flow.discover(action.profile)
        flow.prepare(action, form)
        writePurchaseSelection(File(dir, "purchase-delete-selection.json"), checkNotNull(flow.state.card), products)
        assertThrows(IOException::class.java) { flow.save(checkNotNull(flow.state.card)) }
        val saved = checkNotNull(original)
        require(PurchaseSchema.Result(saved) && saved.str("company_id") == company)
        assertEquals(saved.event(), checkNotNull(storage().read()).event())
        File(dir, "purchase-delete.json").writeText(CanonicalJsonSerializer.serialize(saved.obj("record").pick("id")))
        checkpoint("delete")
        val next = session()
        assertTrue(next.restore())
        next.lookup()
        assertEquals(saved, next.state.card)
        assertEquals("removed", next.state.lifecycle)
        assertFalse(next.state.canOpenDraft)
        assertNull(next.state.postCandidate)
        checkpoint("verify")
        next.finish()
        assertNull(storage().read())
    }

    private fun verifyClarifications(dir: File, handoff: Json, api: AssistantClient, grants: Set<String>, scope: PostingScope, pinned: Json, lateClient: AssistantClient) {
        require(handoff.str("clarifications") == "24736cb06dd9b32e9ccee86ee547d497b3e945e09289f55d83afc77af0b65232")
        check(File(dir, "clarifications.request").createNewFile())
        val deadline = System.nanoTime() + 150_000_000_000L
        while (!File(dir, "clarifications.ready").exists()) {
            check(System.nanoTime() < deadline)
            Thread.sleep(100)
        }
        val noApproval = object : Recovery {
            override fun read(): Json? = null
            override fun replace(expected: Json?, next: Json?) = error("No approval in this phase")
        }
        for ((question, role) in listOf("How much does Ahmad owe us?" to "customer", "قديش إلنا عند أحمد؟" to "customer",
                "What do we owe Ahmad?" to "vendor", "قديش علينا لأحمد؟" to "vendor")) {
            val session = AssistantSession(api, noApproval, "ILS", false, profilesEnabled = true,
                balanceChoicesEnabled = true, recordPermissions = grants)
            session.open()
            session.ask(question)
            assertNull(session.card)
            val choices = checkNotNull(session.balanceList)
            assertEquals(role, choices.role)
            assertEquals(2, choices.options.size)
            val prefix = if (role == "customer") "Customer" else "VENDOR"
            assertEquals(setOf(prefix + "1", prefix + "2"), choices.options.map { it.code }.toSet())
            session.chooseBalance(choices, choices.options.single { it.code == prefix + "2" })
            val chosen = checkNotNull(session.card)
            assertEquals("0.00", chosen.str("balance"))
            assertNull(session.balanceList)
            val direct = AssistantSession(api, noApproval, "ILS", false, profilesEnabled = true,
                balanceChoicesEnabled = true, recordPermissions = grants, balanceAccess = { if (it == role) 1L else null })
            direct.open()
            direct.ask(question.replace("Ahmad", prefix + "2").replace("أحمد", prefix + "2"))
            assertEquals(role, direct.balanceRole)
            val access = if (role == "customer") BalanceAccess(1, null) else BalanceAccess(null, 1)
            assertNull(direct.checkBalanceAccess(access, access))
            assertEquals(chosen.obj("record"), direct.card!!.obj("record"))
            assertEquals("0.00", direct.card!!.str("balance"))
        }
        val session = AssistantSession(api, noApproval, "ILS", true, workflowsEnabled = true,
            recordsEnabled = true, draftsEnabled = true, postingEnabled = true, postingScope = scope,
            recordStore = noApproval, draftStore = noApproval, handoffEnabled = true, recordPermissions = grants,
            recordPricePermission = "sales.invoice.change_price" in grants)
        session.open()
        session.turn(mapOf("kind" to "text", "text" to handoff.str("instruction")))
        // Directory creation earlier in this scenario introduced another warehouse.
        // Match the original fixture's public suffix, never the first available option.
        val warehouse = checkNotNull(session.card)
        assertEquals("choice", warehouse.str("kind"))
        assertEquals("warehouse", warehouse.str("field"))
        val id = pinned.obj("warehouse").str("id")
        val option = warehouse.rows("options").single { it.str("label").endsWith(" · " + id.takeLast(6)) }
        session.revise(warehouse, option.pick("choice_ref") + ("kind" to "choose"))
        val original = checkNotNull(session.card)
        val fresh = original.obj("terms")
        for (key in listOf("warehouse", "customer", "cash_account")) {
            assertEquals(pinned.obj(key).str("id"), fresh.obj(key).str("id"))
        }
        assertEquals(3, fresh.rows("lines").size)
        assertTrue(session.canSwitch)
        val delayed = confirmation(original)
        session.switchToCredit(original)
        assertNull(session.card)
        val draft = checkNotNull(session.recordState.card)
        draft.verifyHandoff(original)
        assertThrows(IllegalStateException::class.java) { session.confirm(original) }
        val refusal = assertThrows(AssistantFailure::class.java) { lateClient.post(Endpoint.Confirm, delayed) }
        assertTrue(refusal.code in setOf("CONFLICT", "STALE_REVIEW"))
        File(dir, "clarifications-result.json").writeText(CanonicalJsonSerializer.serialize(
            mapOf("sale.cash.partial" to original.str("operation_ref"), "sale.draft" to draft.str("operation_ref"),
                "retired_confirmation_status" to 409)))
    }

    private fun syntheticForm(action: RecordAction, revised: Boolean): Json {
        val form = when (action) {
            RecordAction.Convert, RecordAction.EditCustomer, RecordAction.EditVendor, RecordAction.EditProduct, RecordAction.EditSale, RecordAction.EditQuote,
            RecordAction.CreateUnit, RecordAction.RenameUnit, RecordAction.CreateWarehouse, RecordAction.RenameWarehouse,
            RecordAction.MarkSent, RecordAction.Reopen, RecordAction.Accept, RecordAction.Reject, RecordAction.PurchaseDraft,
            RecordAction.CreditSale, RecordAction.ReceivePurchase,
            RecordAction.CustomerOpening, RecordAction.VendorOpening,
            RecordAction.ReverseAdvance, RecordAction.ReverseEntry, RecordAction.ReversePayment,
            RecordAction.Advance, RecordAction.SalaryEntry, RecordAction.SalaryPayment,
            RecordAction.EmployeeCreate, RecordAction.EmployeeEdit,
            RecordAction.SaleReturn, RecordAction.PurchaseReturn,
            RecordAction.OpeningStock, RecordAction.Increase, RecordAction.PricedIncrease, RecordAction.Decrease, RecordAction.Damage, RecordAction.Dispose,
            RecordAction.Transfer, RecordAction.EditPurchase -> error("Not a creation")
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

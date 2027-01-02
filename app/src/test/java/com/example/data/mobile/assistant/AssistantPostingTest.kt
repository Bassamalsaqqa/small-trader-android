package com.example.data.mobile.assistant

import com.example.data.mobile.contract.*
import com.example.data.mobile.readclient.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AssistantPostingTest {
    private fun examples(folder: String) = StrictJsonParser.parseObject(contractFile("$folder/v1/examples.json"))

    @Test fun exactSourceAndSamePermanentDocumentAcrossAllExamples() {
        for (folder in listOf("posting", "receiving")) {
            val samples = examples(folder)
            for ((i, row) in samples.rows("prepare").withIndex()) {
                val review = row.obj("response")
                val action = RecordAction.from(review.str("action"))
                val form = row.obj("request").obj("form")
                review.verifyRecord(action, form)
                val wrong = Json(form.properties + ("source" to review.require("operation_ref")))
                assertThrows(IllegalArgumentException::class.java) { review.verifyRecord(action, wrong) }
                val terms = review.obj("terms")
                val invoice = terms.obj("invoice")
                val warehouse = invoice.obj("warehouse").str("id")
                val party = invoice.obj(if (folder == "posting") "customer" else "vendor")
                val source = Json(terms.obj("source").properties + ("id" to party.require("id")))
                assertThrows(IllegalArgumentException::class.java) {
                    Json(terms.properties + ("source" to source)).verifyPosting(action, form)
                }
                assertThrows(IllegalArgumentException::class.java) {
                    PostingScope(party.str("id"), warehouse, if (folder == "posting") "MAIN" else "WH-TRANSIT")
                        .verify(invoice, folder == "receiving")
                }
                val digest = review.obj("terms").targetDigest(action)
                val result = samples.rows("confirm")[i].obj("response")
                result.verifyTarget(action, digest)
                val record = Json(result.obj("record").properties + ("id" to result.require("company_id")))
                assertThrows(IllegalArgumentException::class.java) {
                    Json(result.properties + ("record" to record)).verifyTarget(action, digest)
                }
            }
        }
    }

    @Test fun blankWarehouseKeepsTheApprovedSalesOrReceivingDefault() {
        for (folder in listOf("posting", "receiving")) {
            val invoices = examples(folder).rows("prepare").map { it.obj("response").obj("terms").obj("invoice") }
            val sample = invoices.first()
            val form = Json(sample.obj("form").properties + ("warehouse" to StrictJsonNull))
            val invoice = Json(sample.properties + ("form" to form))
            val mobileDefault = "01JSZX6QRP3T8X14AA00070098"
            assertNotEquals(mobileDefault, invoice.obj("warehouse").str("id"))
            PostingScope("01JSZX6QRP3T8X14AA00000099", mobileDefault, "MOBILE")
                .verify(invoice, folder == "receiving")
        }
    }

    @Test fun creditSaleRecoversOnlyByOriginalEvent() = recover(false)
    @Test fun exceededOrUnknownLimitStillAllowsDeliberatePostingAndRecovery() {
        for (index in 2..5) recover(false, example = index)
    }
    @Test fun physicalAcknowledgementIsSeparateFromPostAndRecovery() = recover(true)

    @Test fun cancellationAfterVerifiedAbsenceRestoresPurchaseDraft() = recover(true, cancel = true)

    @Test fun changedWarehouseBlocksAcknowledgementBeforePrepare() = recover(true, changedWarehouse = true)

    @Test fun deletedPurchaseNeedsMatchingEchoAndUnchangedSavedReceipt() = recover(true, removed = true)
    @Test fun deletedPurchaseAfterLostReplyRestoresPendingProof() = recover(true, removed = true, lost = true)
    @Test fun deletedDraftCannotBeReopenedOrPosted() = recover(false, removed = true)
    @Test fun laterVoidsRecoverTheOriginalSaleAndPurchase() {
        recover(false, voided = true)
        recover(true, voided = true)
    }

    private enum class Parent { Matched, Other, Unresolved, Legacy }

    @Test fun postedEditsRetireOnlyTheBoundSavedCreation() {
        for (purchase in listOf(false, true)) for (parent in Parent.entries) recover(purchase, parent = parent)
    }

    @Test fun cancellingPostRestoresEditWithoutRetiringCreation() {
        for (purchase in listOf(false, true)) recover(purchase, cancel = true, parent = Parent.Matched)
    }

    @Test fun savedPostingReturnedByCancelRetiresBoundCreation() {
        for (purchase in listOf(false, true)) recover(purchase, lateSave = true, parent = Parent.Matched)
    }

    private class Slot(var value: Json?) : Recovery {
        override fun read() = value
        override fun replace(expected: Json?, next: Json?) {
            assertEquals(expected, value)
            value = next
        }
    }

    private fun recover(receiving: Boolean, cancel: Boolean = false, changedWarehouse: Boolean = false,
        removed: Boolean = false, lost: Boolean = false, voided: Boolean = false, lateSave: Boolean = false, parent: Parent? = null, example: Int = 0) {
        val folder = if (receiving) "receiving" else "posting"
        val creation = if (receiving) RecordAction.PurchaseDraft else RecordAction.Sale
        val draft = if (parent == null) creation else if (receiving) RecordAction.EditPurchase else RecordAction.EditSale
        val create = if (parent == null) { if (receiving) "purchases" else "records" }
            else if (receiving) "amendments" else "drafts"
        val samples = examples(folder)
        fun sample(name: String) = samples.rows(name)[if (name == "prepare" || name == "confirm") example else 0].obj("response")
        val review = sample("prepare")
        val terms = review.obj("terms")
        val source = terms.obj("source")
        val company = review.obj("company").str("id")
        val original = examples(create).rows("confirm").first { it.obj("response").str("action") == draft.key }.obj("response")
        val receipt = Json(original.properties + mapOf("operation_ref" to source.require("operation_ref"),
            "record" to Json(source.properties - "operation_ref"), "company_id" to review.obj("company").require("id"),
            "saved_at" to StrictJsonString("2026-12-30T09:00:00Z")))
        val base = examples(if (receiving) "purchases" else "records").rows("confirm").first {
            it.obj("response").str("action") == creation.key
        }.obj("response")
        val prior = Json(base.properties + mapOf("company_id" to receipt.require("company_id"), "record" to receipt.require("record")))
        val bound = recordJson(prior.event() + prior.parent() + prior.pick("action", "company_id", "review_digest") +
            mapOf(creation.version to 1, "protocol_version" to 1, "terminal" to "saved",
                "result_digest" to CanonicalJsonSerializer.computeDigest(prior).value,
                "dispatched" to instant(prior.str("saved_at")) - 1000))
        val existing = when (parent) {
            Parent.Unresolved -> Json(bound.properties - "terminal" - "result_digest")
            Parent.Other -> Json(bound.properties + ("operation_ref" to StrictJsonString(uuid())))
            else -> bound
        }
        val binding = if (parent == null || parent == Parent.Legacy) emptyMap()
            else mapOf("edit_parent_digest" to CanonicalJsonSerializer.computeDigest(bound).value)
        val target = if (parent == null) emptyMap() else mapOf("target_digest" to CanonicalJsonSerializer.computeDigest(receipt.obj("record")).value)
        val initial = recordJson(binding + target + receipt.event() + receipt.parent() + receipt.pick("action", "company_id", "review_digest") +
            mapOf(draft.version to 1, "protocol_version" to 1, "terminal" to "saved",
                "result_digest" to CanonicalJsonSerializer.computeDigest(receipt).value,
                "invoice_digest" to CanonicalJsonSerializer.computeDigest(terms.obj("invoice")).value,
                "dispatched" to instant(receipt.str("saved_at")) - 1000))
        val persisted = if (lost) Json(initial.properties - "terminal" - "result_digest") else initial
        val store = Slot(StrictJsonParser.parseObject(CanonicalJsonSerializer.serialize(persisted)))
        val records = if (parent == null) store else Slot(existing)
        val edits = store.takeIf { parent != null && !receiving }
        val amendments = store.takeIf { parent != null && receiving }
        val calls = mutableListOf<String>()
        val transport = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                EndpointSecurity.validateMethodAndPath(request.method, request.path)
                val path = request.path.removePrefix("/api/mobile/assistant/v1/companies/$company/")
                calls += path
                val input = StrictJsonParser.parseObject(checkNotNull(request.body))
                val result = when (path) {
                    "$create/status" -> {
                        if (receiving && removed) {
                            assertEquals("2", request.headers["X-Assistant-Receipt-Lifecycle"])
                            assertEquals(receipt.event(), input.event())
                            if (calls.size == 1) throw IOException("unavailable")
                            if (calls.size == 3) Json(receipt.properties + (if (lost)
                                "review_ref" to StrictJsonString(uuid()) else "saved_at" to StrictJsonString("2026-12-30T09:00:01Z")))
                            else receipt
                        } else receipt
                    }
                    "$folder/capabilities" -> sample("capabilities")
                    "amendments/open" -> {
                        assertTrue(receiving)
                        assertEquals(source["operation_ref"], input["source"])
                        val opened = examples("amendments").rows("open").first().obj("response")
                        val invoice = terms.obj("invoice")
                        val warehouse = invoice.obj("warehouse")
                        val changed = Json(warehouse.properties + ("label" to StrictJsonString("Other warehouse")))
                        val snapshot = if (changedWarehouse) Json(invoice.properties + ("warehouse" to changed)) else invoice
                        Json(opened.properties + mapOf("company_id" to receipt.require("company_id"),
                            "source" to source, "terms" to snapshot))
                    }
                    "$folder/prepare" -> {
                        assertEquals(samples.rows("prepare")[example].obj("request").obj("form"), input.obj("form"))
                        assertEquals(initial, store.read())
                        review
                    }
                    "$folder/confirm" -> {
                        val proof = checkNotNull(store.read())
                        assertEquals(input.event(), proof.event())
                        for (key in listOf("form", "terms", "invoice", "action_ref")) assertNull(proof[key])
                        throw IOException()
                    }
                    "$folder/cancel" -> if (lateSave) sample("confirm") else {
                        val cancelled = samples.rows("cancel").first { it.obj("response").str("state") == "cancelled" }.obj("response")
                        Json(cancelled.properties + input.properties.filterKeys { it in cancelled.properties })
                    }
                    "$folder/status" -> {
                        assertEquals(store.read()!!.event(), input.event())
                        val saved = if (!cancel) sample("confirm") else {
                            val absent = samples.rows("status").first { it.obj("response").str("state") == "known_absent" }.obj("response")
                            Json(absent.properties + checkNotNull(store.read()).properties.filterKeys { it in absent.properties })
                        }
                        Json(saved.properties + input.properties.filterKeys { it in saved.properties })
                    }
                    else -> error(path)
                }
                val status = when {
                    path == "$create/status" -> if (removed) "removed" else "draft"
                    lateSave && path == "$folder/cancel" -> "posted"
                    path == "$folder/status" && voided -> "void"
                    calls.count { it == "$folder/status" } == 2 -> "posted"
                    else -> "unknown"
                }
                val echo = if (status == "removed" || (status == "void" && calls.count { it == path } == 2))
                    mapOf("X-Assistant-Receipt-Lifecycle" to if (receiving && removed && calls.size >= 3) "2" else "1") else emptyMap()
                val now = if (path == "$folder/status" || (lateSave && path == "$folder/cancel")) "2026-12-30T09:03:00Z" else "2026-12-30T09:01:00Z"
                return TransportResponse(200, mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                    "X-Assistant-Started-At" to now, "X-Assistant-Time" to now, "X-Assistant-Shop-Date" to "2026-12-30",
                    "X-Assistant-Record-Status" to status) + echo, CanonicalJsonSerializer.serialize(result))
            }
        }
        val api = AssistantClient(transport, "https://example.invalid", company, review.obj("actor").str("id"), { "synthetic" }, {}, receiptLifecycle = removed || voided)
        val grants = setOf("ai.assistant.use", "ai.sales.use", "customers.view", "sales.invoice.create",
            "sales.invoice.view", "sales.invoice.edit_draft", "sales.invoice.post", "ai.purchases.use", "vendors.view",
            "purchasing.purchase.view", "purchasing.cost.view", "purchasing.purchase.create", "purchasing.purchase.edit_draft",
            "purchasing.purchase.post")
        val session = RecordSession(api, records, drafts = edits, amendments = amendments, manualPrice = true, draftsEnabled = true, amendmentsEnabled = true,
            postingEnabled = true, receivingEnabled = true, recordPermissions = grants,
            postingScope = PostingScope(company, terms.obj("invoice").obj("warehouse").str("id"), "MAIN")) { 0L }
        assertTrue(session.restore())
        if (removed && receiving) {
            for (failure in listOf(IOException::class.java, IllegalArgumentException::class.java, IllegalArgumentException::class.java)) {
                assertThrows(failure) { session.lookup() }
                assertNull(session.state.card)
                assertNull(session.state.lifecycle)
                assertFalse(session.state.canOpenDraft)
                assertFalse(session.state.canFinish)
                assertNull(session.state.postCandidate)
                assertEquals(persisted, store.read())
            }
        }
        session.lookup()
        val current = checkNotNull(session.state.card)
        if (removed) {
            assertEquals(receipt, current)
            assertEquals("removed", session.state.lifecycle)
            assertTrue(session.state.canFinish)
            assertFalse(session.state.canOpenDraft)
            assertNull(session.state.postCandidate)
            assertThrows(IllegalStateException::class.java) { session.checkPosting(current) }
            assertEquals(if (receiving) List(4) { "purchases/status" } else listOf("records/status"), calls)
            assertEquals(initial, store.read())
            session.finish()
            assertNull(store.read())
            return
        }
        if (changedWarehouse) {
            assertThrows(IllegalArgumentException::class.java) { session.checkPosting(current) }
            assertNull(session.state.authorizedPost)
            assertNull(session.state.deliveryInvoice)
            assertEquals(initial, store.read())
            assertEquals(listOf("$create/status", "$folder/capabilities", "amendments/open"), calls)
            return
        }
        session.checkPosting(current)
        if (receiving) assertEquals(terms.obj("invoice"), session.state.deliveryInvoice)
        assertThrows(IllegalStateException::class.java) { session.reviewPosting(current, !receiving) }
        session.reviewPosting(current, receiving)
        assertEquals(listOf("$create/status", "$folder/capabilities") +
            (if (receiving) listOf("amendments/open") else emptyList()) + "$folder/prepare", calls)
        if (lateSave) {
            session.cancel(checkNotNull(session.state.card))
            assertEquals(existing, records.read())
            assertEquals("posted", session.state.lifecycle)
            assertFalse("$folder/confirm" in calls)
            session.finish()
            assertNull(store.read())
            assertNull(records.read())
            return
        }
        assertThrows(IOException::class.java) { session.save(checkNotNull(session.state.card)) }
        val restored = RecordSession(api, records, drafts = edits, amendments = amendments) { 0L }
        assertTrue(restored.restore())
        if (voided) {
            val pending = store.read()
            assertThrows(IllegalArgumentException::class.java) { restored.lookup() }
            assertEquals(pending, store.read())
            assertFalse(restored.state.canFinish)
            restored.lookup()
            assertEquals("void", restored.state.lifecycle)
            assertEquals(sample("confirm").obj("record"), restored.state.card!!.obj("record"))
            assertEquals(1, calls.count { it == "$folder/confirm" })
            restored.finish()
            assertNull(store.read())
            return
        }
        restored.lookup()
        if (parent != null) assertEquals(existing, records.read())
        if (cancel) {
            assertEquals("known_absent", restored.state.card!!.str("state"))
            restored.cancel(checkNotNull(restored.state.card))
            if (parent != null) assertEquals(existing, records.read())
            assertEquals(initial, store.read())
            assertEquals(receipt, restored.state.card)
            assertEquals("draft", restored.state.lifecycle)
            assertEquals(1, calls.count { it == "$folder/confirm" })
            return
        }
        assertNull(restored.state.lifecycle)
        assertThrows(IllegalStateException::class.java) { restored.finish() }
        restored.lookup()
        assertEquals("posted", restored.state.lifecycle)
        assertEquals(sample("confirm").obj("record"), restored.state.card!!.obj("record"))
        assertEquals(1, calls.count { it == "$folder/confirm" })
        restored.finish()
        assertNull(store.read())
        if (parent != null) assertEquals(if (parent == Parent.Matched) null else existing, records.read())
    }
}

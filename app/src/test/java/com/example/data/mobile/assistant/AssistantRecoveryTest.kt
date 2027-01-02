package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.readclient.ReadClientTransport
import com.example.data.mobile.readclient.TransportRequest
import com.example.data.mobile.readclient.TransportResponse
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import com.example.data.mobile.session.SessionStorageException
import org.junit.Assert.*
import org.junit.Rule as TestRule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantRecoveryTest {
    @get:TestRule val temporary = TemporaryFolder()

    @Test fun deletedPurchaseSurvivesRestartAndLateCancelWithoutRecreation() {
        val cases = StrictJsonParser.parseObject(contractFile("purchases/v1/examples.json")).rows("status")
        val absent = cases.last().obj("response")
        val saved = cases.first { it.obj("response").event() == absent.event() &&
            it.obj("response").str("state") == "saved" }.obj("response")
        val company = saved.str("company_id")
        val origin = "https://example.invalid"
        val key = JvmAesGcmCryptoEngine()
        fun disk() = AssistantRecovery(temporary.root, origin, "device", "actor", company, key, records = true)
        val pending = recordJson(saved.event() + saved.parent() + saved.pick("action", "company_id", "review_digest") +
            absent.pick("expires_at") + mapOf("protocol_version" to 1, "purchase_version" to 1,
                "dispatched" to instant(saved.str("saved_at")) - 1000))
        disk().replace(null, pending)
        val calls = mutableListOf<String>()
        val wire = object : ReadClientTransport {
            override fun execute(request: TransportRequest): TransportResponse {
                calls += request.path.substringAfterLast('/')
                assertEquals("2", request.headers["X-Assistant-Receipt-Lifecycle"])
                val input = StrictJsonParser.parseObject(checkNotNull(request.body))
                val headers = mapOf("Content-Type" to "application/json", "Cache-Control" to "no-store",
                    "X-Assistant-Started-At" to absent.str("checked_at"), "X-Assistant-Time" to absent.str("checked_at"))
                if (calls.size == 2) return TransportResponse(200, headers,
                    Canonical.serialize(Json(absent.properties + ("lookup_id" to input.require("lookup_id")))))
                val echo = if (calls.size == 1) emptyMap() else mapOf("X-Assistant-Receipt-Lifecycle" to "2")
                return TransportResponse(200, headers + echo + ("X-Assistant-Record-Status" to "removed"), Canonical.serialize(saved))
            }
        }
        fun restart() = RecordSession(AssistantClient(wire, origin, company, "actor", { "synthetic" }, {},
            receiptLifecycle = true), disk()) { 0L }.also { assertTrue(it.restore()) }
        assertThrows(IllegalArgumentException::class.java) { restart().lookup() }
        assertEquals(pending, disk().read())
        val session = restart()
        session.lookup()
        session.cancel(checkNotNull(session.state.card))
        assertEquals(saved, session.state.card)
        assertEquals("removed", session.state.lifecycle)
        assertEquals(Canonical.computeDigest(saved).value, disk().read()!!.str("result_digest"))
        val reopened = restart()
        reopened.lookup()
        assertEquals(saved, reopened.state.card)
        assertEquals("removed", reopened.state.lifecycle)
        assertEquals(listOf("status", "status", "cancel", "status"), calls)
        reopened.finish()
        assertNull(disk().read())
    }

    @Test fun recordAndEditSlotsAreIsolatedAcrossActorsAndCompanies() {
        val key = JvmAesGcmCryptoEngine()
        for (name in listOf("records", "drafts", "amendments")) {
            fun slot(actor: String, company: String) = AssistantRecovery(temporary.root,
                "https://example.invalid", "one", actor, company, key, records = name == "records",
                drafts = name == "drafts", amendments = name == "amendments")
            val proof = StrictJsonParser.parseObject(contractFile("$name/v1/examples.json")).rows("status").first().obj("request")
            val actor = slot("operator", "A")
            val colleague = slot("other", "A")
            val company = slot("operator", "B")
            actor.replace(null, proof)
            assertNull(colleague.read())
            assertNull(company.read())
            colleague.replace(null, proof)
            company.replace(null, proof)
            actor.replace(proof, null)
            assertNull(actor.read())
            assertEquals(proof, colleague.read())
            assertEquals(proof, company.read())
        }
    }

    @Test fun sharingProofIsBoundToOriginDeviceActorAndShop() {
        val key = JvmAesGcmCryptoEngine()
        fun slot(origin: String = "https://example.invalid", device: String = "one", actor: String = "Alice", shop: String = "A") =
            AssistantRecovery(temporary.root, origin, device, actor, shop, key, sharing = true)
        val proof = sharingExamples().rows("status").first().obj("request")
        slot().replace(null, proof)
        assertEquals(proof, slot().read())
        assertNull(slot(shop = "B").read())
        assertNull(slot(actor = "Bob").read())
        assertNull(slot(device = "two").read())
        assertNull(slot(origin = "https://other.invalid").read())
        assertFalse(temporary.root.listFiles()!!.single().readText().contains(proof.str("review_digest")))
    }

    @Test fun separateRecordNamespaceDoesNotLeakAcrossActorsOrIntoSaleRecovery() {
        val key = JvmAesGcmCryptoEngine()
        fun store(records: Boolean, actor: String = "operator") =
            AssistantRecovery(temporary.root, "https://example.invalid", "one", actor, "A", key, records)
        val proof = recordExamples().rows("status").first().obj("request")
        store(true).replace(null, proof)
        assertNull(store(false).read())
        assertNull(store(true, "other").read())
        assertEquals(proof, store(true).read())
        assertFalse(temporary.root.listFiles()!!.single().readText().contains(proof.str("operation_ref")))
    }

    @Test fun supplierEditEvidenceCannotMoveToSaleDraftOrAnotherShop() {
        val key = JvmAesGcmCryptoEngine()
        fun slot(shop: String = "A", supplier: Boolean = true) =
            AssistantRecovery(temporary.root, "https://example.invalid", "one", "operator", shop, key,
                drafts = !supplier, amendments = supplier)
        val proof = StrictJsonParser.parseObject(contractFile("amendments/v1/examples.json")).rows("status").first().obj("request")
        slot().replace(null, proof)
        assertEquals(proof, slot().read())
        assertNull(slot("B").read())
        assertNull(slot(supplier = false).read())
        val file = temporary.root.listFiles()!!.single()
        assertFalse(file.readText().contains(proof.str("operation_ref")))
        slot(supplier = false).replace(null, proof)
        file.copyTo(temporary.root.listFiles()!!.single { it != file }, overwrite = true)
        assertThrows(SessionStorageException::class.java) { slot(supplier = false).read() }
        assertEquals(proof, slot().read())
    }

    @Test fun encryptedRestartScopeAndStorageFailures() {
        val key = JvmAesGcmCryptoEngine()
        fun store(actor: String = "operator", company: String = "A", device: String = "one") =
            AssistantRecovery(temporary.root, "https://example.invalid", device, actor, company, key)
        val file = listOf(File(".."), File(".")).map { File(it, "contracts/assistant/v1/examples/sale.json") }.first { it.exists() }
        val review = StrictJsonParser.parseObject(file.readText()).obj("revised")
        val record = evidence(review, confirmation(review), instant("2026-12-29T08:01:59Z"))
        store().replace(null, record)
        val disk = temporary.root.listFiles()!!.single()
        assertFalse(disk.readBytes().decodeToString().contains(record.str("operation_ref")))
        assertEquals(record, store().read())
        assertNull(store(actor = "other").read())
        assertNull(store(company = "other").read())
        assertNull(store(device = "two").read())
        assertThrows(IllegalStateException::class.java) { store().replace(null, record) }
        key.isLocked = true
        assertThrows(SessionStorageException::class.java) { store().read() }
        key.isLocked = false
        assertEquals(record, store().read())
        store(company = "other").replace(null, record)
        val other = temporary.root.listFiles()!!.single { it != disk }
        disk.copyTo(other, overwrite = true)
        assertThrows(SessionStorageException::class.java) { store(company = "other").read() }
        assertEquals(record, store().read())
    }
}

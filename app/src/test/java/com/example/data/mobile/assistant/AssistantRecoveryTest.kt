package com.example.data.mobile.assistant

import com.example.data.mobile.contract.StrictJsonParser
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

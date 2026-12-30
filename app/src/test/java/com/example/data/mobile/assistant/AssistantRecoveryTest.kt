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

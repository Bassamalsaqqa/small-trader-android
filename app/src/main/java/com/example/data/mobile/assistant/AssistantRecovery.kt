package com.example.data.mobile.assistant

import android.util.AtomicFile
import com.example.data.mobile.contract.CanonicalJsonSerializer as Canonical
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.session.AndroidKeyStoreCryptoEngine
import com.example.data.mobile.session.SessionCryptoEngine
import java.io.File

internal interface Recovery {
    fun read(): Json?
    fun replace(expected: Json?, next: Json?)
}

/** One unresolved dispatch per installation, origin, operator and company. No bearer or action. */
internal class AssistantRecovery(
    directory: File, origin: String, device: String, actor: String, company: String,
    private val crypto: SessionCryptoEngine = AndroidKeyStoreCryptoEngine("smalltrader.assistant.recovery.v1"),
    records: Boolean = false, drafts: Boolean = false, amendments: Boolean = false, sharing: Boolean = false
) : Recovery {
    private val scope = listOf(if (sharing) "assistant-sharing-v1" else if (amendments) "assistant-amendments-v1" else if (drafts) "assistant-drafts-v1" else if (records) "assistant-records-v1" else "assistant-v1", origin, device, actor, company)
    private val aad = Canonical.serializeToUtf8Bytes(scope)
    private val file = AtomicFile(File(directory, Canonical.computeDigest(scope).value.substringAfter(':') + ".assistant"))

    override fun read(): Json? = synchronized(lock) {
        val bytes = try {
            file.readFully()
        } catch (missing: java.io.FileNotFoundException) {
            if (file.baseFile.exists()) throw missing
            return@synchronized null
        }
        require(bytes.size in 29..8192)
        val plain = crypto.decrypt(bytes.copyOfRange(0, 12), bytes.copyOfRange(12, bytes.size), aad)
        StrictJsonParser.parseObject(plain.decodeToString(throwOnInvalidSequence = true))
    }

    override fun replace(expected: Json?, next: Json?) = synchronized(lock) {
        check(read() == expected)
        if (next == null) {
            file.delete()
        } else {
            crypto.ensureKeyUsable(expected != null)
            val (iv, encrypted) = crypto.encrypt(Canonical.serializeToUtf8Bytes(next.plain()), aad)
            val output = file.startWrite()
            try {
                output.write(iv)
                output.write(encrypted)
                output.fd.sync()
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
        }
        check(read() == next)
    }

    companion object {
        private val lock = Any()
        fun <T> serialized(block: () -> T): T = synchronized(lock, block)
    }
}

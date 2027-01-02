package com.example.data.mobile.outbox

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.mobile.session.JvmAesGcmCryptoEngine
import java.io.File
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OutboxMigrationTest {
    private fun seedLegacy(context: Context, name: String, version: Int): ByteArray {
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val schemaFile = listOf(File("schemas/com.example.data.mobile.outbox.OutboxDatabase/$version.json"), File("app/schemas/com.example.data.mobile.outbox.OutboxDatabase/$version.json")).first { it.exists() }
        val schema = JSONObject(schemaFile.readText()).getJSONObject("database")
        val original = byteArrayOf(1, 3, 0, 7, 9)
        SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            legacy.setForeignKeyConstraintsEnabled(true)
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                legacy.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices")
                if (indices != null) for (j in 0 until indices.length()) legacy.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
            }
            legacy.execSQL("INSERT INTO outbox_events (client_event_id,company_id,actor_id,device_id,device_lease_id,captured_at,payload_digest,event_version,payload_bytes) VALUES ('event','company','actor','device','lease','time','digest',2,?)", arrayOf(original))
            legacy.execSQL("INSERT INTO outbox_delivery_states (client_event_id,company_id,actor_id,device_id,status,attempt_count,created_at,updated_at) VALUES ('event','company','actor','device','unknown_ack',3,1,2)")
            legacy.execSQL("INSERT INTO outbox_scope_locks VALUES ('company','actor','device',1,'auth_denied')")
            legacy.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            legacy.execSQL("INSERT INTO room_master_table VALUES (42, ?)", arrayOf(schema.getString("identityHash")))
            legacy.version = version
        }
        return original
    }

    @Test fun sameSchemaUpgradePreservesUncertainSaleAndAuxiliaryState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "same-schema-${UUID.randomUUID()}.db"
        try {
            val original = seedLegacy(context, name, 3)
            val prior = OutboxDatabase.buildDatabase(context, name, true)
            try {
                val db = prior.openHelper.writableDatabase
                db.execSQL("UPDATE outbox_events SET currency_minor_units=3")
                db.execSQL("INSERT INTO outbox_local_cash VALUES ('company','actor','device','event','digest',X'FF0001')")
                db.execSQL("INSERT INTO outbox_display_metadata VALUES ('company','event','actor','device','digest',X'FF0002')")
                db.execSQL("INSERT INTO offline_sale_leases VALUES ('company','actor','device','lease','snapshot',X'FF0003',1,1,2)")
                db.execSQL("INSERT INTO offline_queue_revision VALUES ('company','actor','device',41)")
            } finally { prior.close() }
            repeat(2) { index ->
                val room = OutboxDatabase.buildDatabase(context, name, true)
                try {
                    val db = room.openHelper.writableDatabase
                    db.query("""
                        SELECT e.payload_bytes, e.currency_minor_units, d.status, d.attempt_count,
                               hex(c.encrypted_payload), hex(m.encrypted_payload), hex(l.lease_payload_bytes),
                               r.revision, s.reason
                        FROM outbox_events e JOIN outbox_delivery_states d USING(company_id,client_event_id,actor_id,device_id)
                        JOIN outbox_local_cash c USING(company_id,client_event_id,actor_id,device_id,payload_digest)
                        JOIN outbox_display_metadata m USING(company_id,client_event_id,actor_id,device_id,payload_digest)
                        JOIN offline_sale_leases l USING(company_id,actor_id,device_id)
                        JOIN offline_queue_revision r USING(company_id,actor_id,device_id)
                        JOIN outbox_scope_locks s USING(company_id,actor_id,device_id)
                        WHERE e.device_lease_id=l.lease_id
                    """.trimIndent()).use {
                        assertEquals(1, it.count)
                        assertTrue(it.moveToFirst())
                        assertArrayEquals(original, it.getBlob(0))
                        assertEquals(3, it.getInt(1))
                        assertEquals("unknown_ack", it.getString(2))
                        assertEquals(3, it.getInt(3))
                        assertEquals("FF0001", it.getString(4))
                        assertEquals("FF0002", it.getString(5))
                        assertEquals("FF0003", it.getString(6))
                        assertEquals(41 + index, it.getInt(7))
                        assertEquals("auth_denied", it.getString(8))
                    }
                    // A real update advances the revision once. Reopening alone must not.
                    if (index == 0) db.execSQL("UPDATE outbox_delivery_states SET updated_at=3")
                } finally { room.close() }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun failedUpgradeAndFailedOpenRetainOriginalDataOnRepeatedAttempts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (version in 1..3) {
            val name = "recovery-${UUID.randomUUID()}.db"
            val path = context.getDatabasePath(name)
            try {
                val original = seedLegacy(context, name, version)
                SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
                    db.execSQL("CREATE TABLE merchant_commands(command_id TEXT, idempotency_key TEXT, payload BLOB, status TEXT)")
                    db.execSQL("INSERT INTO merchant_commands VALUES ('cmd','key',X'00FE01','pending')")
                }
                repeat(2) {
                    val room = OutboxDatabase.buildDatabase(context, name, true)
                    val failure = try { runCatching { room.openHelper.writableDatabase }.exceptionOrNull() }
                        finally { room.close() }
                    assertTrue(failure.toString(), generateSequence(failure) { it.cause }.any {
                        it.message?.contains("Legacy merchant commands require recovery") == true
                    })
                    SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        assertEquals(version, db.version)
                        db.rawQuery("SELECT * FROM merchant_commands", null).use {
                            assertEquals(1, it.count)
                            assertTrue(it.moveToFirst())
                            assertEquals("cmd", it.getString(0))
                            assertEquals("key", it.getString(1))
                            assertArrayEquals(byteArrayOf(0, -2, 1), it.getBlob(2))
                            assertEquals("pending", it.getString(3))
                        }
                        db.rawQuery("SELECT payload_bytes,status,attempt_count FROM outbox_events JOIN outbox_delivery_states USING(company_id,client_event_id)", null).use {
                            assertEquals(1, it.count)
                            assertTrue(it.moveToFirst())
                            assertArrayEquals(original, it.getBlob(0))
                            assertEquals("unknown_ack", it.getString(1))
                            assertEquals(3, it.getInt(2))
                        }
                        db.rawQuery("PRAGMA foreign_key_check", null).use { assertFalse(it.moveToFirst()) }
                    }
                }
            } finally { context.deleteDatabase(name) }
        }
    }

    @Test fun emptyIncompatibleTableIsRebuiltWithoutTouchingPriorBackup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "empty-${UUID.randomUUID()}.db"
        try {
            seedLegacy(context, name, 2)
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use {
                it.execSQL("CREATE TABLE merchant_commands(payload BLOB)")
                it.execSQL("CREATE TABLE merchant_commands_old(payload BLOB)")
                it.execSQL("INSERT INTO merchant_commands_old VALUES (X'FE01')")
            }
            val room = OutboxDatabase.buildDatabase(context, name, true)
            try {
                val db = room.openHelper.writableDatabase
                db.query("SELECT payload_bytes FROM merchant_commands").use { assertEquals(0, it.count) }
                db.query("SELECT payload FROM merchant_commands_old").use {
                    assertTrue(it.moveToFirst())
                    assertArrayEquals(byteArrayOf(-2, 1), it.getBlob(0))
                }
            } finally { room.close() }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun upgradesPopulatedVersionOneWithoutLosingPayloadOrDeliveryState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-" + UUID.randomUUID() + ".db"
        val original = seedLegacy(context, name, 1)
        val migrated = OutboxDatabase.buildDatabase(context, name, allowMainThreadQueries = true)
        try {
            val db = migrated.openHelper.writableDatabase
            db.query("SELECT payload_bytes,device_lease_id,currency_minor_units FROM outbox_events").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertArrayEquals(original, cursor.getBlob(0))
                assertEquals("lease", cursor.getString(1))
                assertTrue("Legacy v1 rows must keep null currency_minor_units rather than assuming default", cursor.isNull(2))
            }
            db.query("SELECT status,attempt_count FROM outbox_delivery_states").use { cursor ->
                assertTrue(cursor.moveToFirst()); assertEquals("unknown_ack", cursor.getString(0)); assertEquals(3, cursor.getInt(1))
            }
            db.query("SELECT reason FROM outbox_scope_locks").use { cursor -> assertTrue(cursor.moveToFirst()); assertEquals("auth_denied", cursor.getString(0)) }
            db.query("PRAGMA foreign_key_check").use { cursor -> assertFalse(cursor.moveToFirst()) }
        } finally {
            migrated.close(); context.deleteDatabase(name)
        }
    }

    @Test fun upgradesPopulatedVersionTwoWithoutLosingPayloadOrDeliveryState() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "migration-v2-v3-" + UUID.randomUUID() + ".db"
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        val schemaFile = listOf(
            File("schemas/com.example.data.mobile.outbox.OutboxDatabase/2.json"),
            File("app/schemas/com.example.data.mobile.outbox.OutboxDatabase/2.json")
        ).first { it.exists() }
        val schema = JSONObject(schemaFile.readText()).getJSONObject("database")
        val original = byteArrayOf(83, 84, 79, 47, 49, 1, 2, 3, 4)
        val engine = JvmAesGcmCryptoEngine()
        val key = UUID.randomUUID().toString()
        val payload = """{"amount_exact":"12.345","currency":"JOD","customer_id":"party-1"}""".toByteArray()
        val digest = "sha256:" + java.security.MessageDigest.getInstance("SHA-256").digest(payload)
            .joinToString("") { "%02x".format(it) }
        val encrypted = MerchantCommandCipher(engine).encryptPayload(
            "comp-jod", "actor-1", "dev-1", "cmd", key, digest, payload
        )
        SQLiteDatabase.openOrCreateDatabase(path, null).use { v2 ->
            v2.setForeignKeyConstraintsEnabled(true)
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                v2.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices")
                if (indices != null) {
                    for (j in 0 until indices.length()) {
                        v2.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                    }
                }
            }
            v2.execSQL(OutboxDatabase.CREATE_MERCHANT_COMMANDS_SQL)
            v2.execSQL("INSERT INTO merchant_commands VALUES ('comp-jod','cmd','actor-1','dev-1','customer_payment',?,?,?,'PENDING',NULL,NULL,1,2)",
                arrayOf(key, digest, encrypted))
            v2.execSQL(OutboxDatabase.CREATE_MERCHANT_FORM_INTENTS_SQL)
            v2.execSQL("INSERT INTO merchant_form_intents VALUES ('comp-jod','actor-1','dev-1','customer_payment','cmd',1)")
            v2.execSQL(OutboxDatabase.CREATE_OFFLINE_SALE_LEASES_SQL)
            v2.execSQL(
                "INSERT INTO outbox_events (client_event_id,company_id,actor_id,device_id,device_lease_id,captured_at,payload_digest,event_version,payload_bytes) VALUES ('ev-v2','comp-jod','actor-1','dev-1','lease-1','2026-11-25T10:00:00Z','digest-v2',2,?)",
                arrayOf(original)
            )
            v2.execSQL("INSERT INTO outbox_delivery_states (client_event_id,company_id,actor_id,device_id,status,attempt_count,created_at,updated_at) VALUES ('ev-v2','comp-jod','actor-1','dev-1','pending',1,100,200)")
            v2.execSQL("INSERT INTO outbox_scope_locks VALUES ('comp-jod','actor-1','dev-1',99,'auth_denied')")
            v2.execSQL(
                "INSERT INTO offline_sale_leases (company_id,actor_id,device_id,lease_id,catalog_snapshot_version,lease_payload_bytes,is_catalog_complete,created_at,updated_at) VALUES ('comp-jod','actor-1','dev-1','lease-1','snap-1',?,1,10,20)",
                arrayOf(byteArrayOf(5, 6, 7))
            )
            v2.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            v2.execSQL("INSERT INTO room_master_table VALUES (42, ?)", arrayOf(schema.getString("identityHash")))
            v2.version = 2
        }
        val migrated = OutboxDatabase.buildDatabase(context, name, allowMainThreadQueries = true)
        try {
            val db = migrated.openHelper.writableDatabase
            db.query("SELECT client_event_id,payload_bytes,device_lease_id,currency_minor_units FROM outbox_events").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ev-v2", cursor.getString(0))
                assertArrayEquals(original, cursor.getBlob(1))
                assertEquals("lease-1", cursor.getString(2))
                assertTrue("Existing v2 rows retain NULL currency_minor_units cleanly across v2->v3", cursor.isNull(3))
            }
            db.query("SELECT status,attempt_count FROM outbox_delivery_states WHERE client_event_id='ev-v2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("pending", cursor.getString(0))
                assertEquals(1, cursor.getInt(1))
            }
            db.query("SELECT lease_id FROM offline_sale_leases WHERE company_id='comp-jod'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("lease-1", cursor.getString(0))
            }
            db.query("SELECT reason FROM outbox_scope_locks").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("auth_denied", cursor.getString(0))
            }
            db.query("PRAGMA foreign_key_check").use { cursor -> assertFalse(cursor.moveToFirst()) }
            migrated.close()
            repeat(2) {
                val reopened = OutboxDatabase.buildDatabase(context, name, true)
                try {
                    val db = reopened.openHelper.writableDatabase
                    val store = RoomMerchantCommandStore(reopened, engine)
                    val command = checkNotNull(store.findCommand("comp-jod", "actor-1", "dev-1", key))
                    assertEquals(CommandStatus.PENDING, command.status)
                    assertArrayEquals(payload, store.decryptPayload(command))
                    assertEquals(command, store.recordPendingCommand(
                        "comp-jod", "cmd", "actor-1", "dev-1", "customer_payment", key, digest, payload
                    ))
                    db.query("SELECT command_id,idempotency_key,payload_bytes,status,operation_id FROM merchant_commands JOIN merchant_form_intents USING(company_id,actor_id,device_id)").use {
                        assertEquals(1, it.count)
                        assertTrue(it.moveToFirst())
                        assertEquals("cmd", it.getString(0))
                        assertEquals(key, it.getString(1))
                        assertArrayEquals(encrypted, it.getBlob(2))
                        assertEquals("PENDING", it.getString(3))
                        assertEquals("cmd", it.getString(4))
                    }
                    db.query("SELECT status,attempt_count FROM outbox_delivery_states").use {
                        assertEquals(1, it.count)
                        assertTrue(it.moveToFirst())
                        assertEquals("pending", it.getString(0))
                        assertEquals(1, it.getInt(1))
                    }
                } finally { reopened.close() }
            }
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }
}

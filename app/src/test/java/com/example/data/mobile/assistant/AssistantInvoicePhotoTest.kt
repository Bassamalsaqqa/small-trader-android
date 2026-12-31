package com.example.data.mobile.assistant

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.example.data.mobile.contract.CanonicalJsonSerializer
import com.example.data.mobile.contract.StrictJsonParser
import com.example.data.mobile.readclient.http.OkHttpTransport
import com.example.model.AppLanguage
import com.example.ui.assistant.InvoicePhotoReview
import com.example.ui.assistant.MediaControls
import com.example.ui.theme.SmallTraderTheme
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Rule as TestRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantInvoicePhotoTest {
    @get:TestRule val compose = createComposeRule()

    @Test fun arabic() = review(AppLanguage.AR)
    @Test fun english() = review(AppLanguage.EN)

    private fun review(lang: AppLanguage) = with(lang) {
        assertFalse(com.example.BuildConfig.ASSISTANT_DOCUMENTS)
        val uri = Uri.parse("content://synthetic.invalid/invoice")
        val bitmap = Bitmap.createBitmap(560, 240, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        Canvas(bitmap).drawText("Sample supplier   P-0042", 20f, 96f, Paint().apply { textSize = 32f })
        val image = ByteArrayOutputStream()
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, image))
        bitmap.recycle()
        shadowOf(RuntimeEnvironment.getApplication().contentResolver).registerInputStream(uri, image.toByteArray().inputStream())
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    assertTrue(contract is OpenDocument)
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(uri))
                }
            }
        }
        MockWebServer().use { server ->
            server.start()
            val origin = "http://127.0.0.1:" + server.port
            val profile = profileExample("capabilities")
            val api = AssistantClient(OkHttpTransport(origin, true), origin, profile.obj("company").str("id"),
                profile.obj("actor").str("id"), { "1|synthetic_test_device_token_for_loopback" }, { error("Denied") })
            val machine = AssistantSession(api, object : Recovery {
                override fun read(): Json? = null
                override fun replace(expected: Json?, next: Json?) = error("No financial proof expected")
            }, "ILS", true, profilesEnabled = true, mediaQualified = true, documentsEnabled = true, elapsed = { 0L })
            fun enqueue(body: Any) = server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setHeader("Cache-Control", "no-store").setHeader("X-Assistant-Started-At", "2026-12-29T08:00:00Z")
                .setHeader("X-Assistant-Time", "2026-12-29T08:00:01Z").setBody(CanonicalJsonSerializer.serialize(body)))
            enqueue(StrictJsonParser.parseObject(contractFile("v1/examples/sale.json")).obj("enabled"))
            enqueue(profile.properties + ("consent" to listOf("vision", "audio").map {
                mapOf("purpose" to it, "revision" to uuid(), "allowed" to (it == "vision"))
            }))
            val document = invoicePhoto("Sample supplier")
            val transfer = document.filterKeys { it in setOf("protocol_version", "operation_ref", "expires_at") }
            enqueue(transfer + mapOf("upload_ref" to "a".repeat(43), "byte_limit" to 2097152, "content_type" to "image/jpeg"))
            enqueue(transfer + ("media_ref" to "b".repeat(43)))
            enqueue(document)
            machine.open()
            val shown = mutableStateOf<Json?>(null)
            var submit: (AssistantSession.() -> Unit)? = null
            compose.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                    SmallTraderTheme(darkTheme = false, isRtl = isRtl) {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            val result = shown.value
                            if (result == null) MediaControls(lang, true, { submit = it }, machine.profiles!!, documentsEnabled = true)
                            else InvoicePhotoReview(lang, result, editable = true)
                        }
                    }
                }
            }
            compose.onNodeWithText(tr("صورة", "Photo")).performScrollTo().performClick()
            val send = tr("إرسال الصورة للمراجعة", "Send photo for review")
            compose.waitUntil(10000) { compose.onAllNodesWithText(send).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(2, server.requestCount)
            compose.onNodeWithText(send).performScrollTo().performClick()
            compose.waitForIdle()
            checkNotNull(submit).invoke(machine)
            shown.value = checkNotNull(machine.card)
            compose.onNodeWithText(tr("الدفع غير مؤكّد", "Payment is unverified"), substring = true).performScrollTo().assertIsDisplayed()
            val edits = compose.onAllNodes(hasSetTextAction()).assertCountEquals(2)
            listOf(tr("المورّد الصحيح", "Correct supplier"), "P-0043").forEachIndexed { i, value ->
                edits[i].performScrollTo().performTextReplacement(value)
                edits[i].assertTextContains(value)
            }
            // Leaving removes both local corrections. Reopening the original evidence
            // must never display an edited value as server-extracted text.
            compose.runOnIdle { shown.value = null }
            compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
            compose.runOnIdle { shown.value = checkNotNull(machine.card) }
            val reopened = compose.onAllNodes(hasSetTextAction()).assertCountEquals(2)
            reopened[0].assertTextContains("Sample supplier")
            reopened[1].assertTextContains("P-0042")
            assertEquals("P-0042", machine.card!!.str("number"))
            assertNull(machine.pending)
            assertEquals(5, server.requestCount)
            repeat(3) { server.takeRequest(2, TimeUnit.SECONDS)!! }
            val upload = server.takeRequest(2, TimeUnit.SECONDS)!!
            assertEquals("image/jpeg", upload.getHeader("Content-Type"))
            assertEquals("ffd8", upload.body.readByteString(2).hex())
            assertTrue(server.takeRequest(2, TimeUnit.SECONDS)!!.path!!.endsWith("/profiles/media/review"))
        }
    }
}

package com.example.data.mobile.assistant

import android.graphics.*
import android.media.ExifInterface
import com.example.ui.assistant.*
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InvoicePreparationTest {
    private val cache get() = RuntimeEnvironment.getApplication().cacheDir

    @Test fun reversedCompletionCancellationAndRetry() = runBlocking {
        fun result(id: Int) = PreparedInvoice(byteArrayOf(id.toByte()), Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888))
        val selection = InvoiceSelection()
        val first = CompletableDeferred<PreparedInvoice>()
        val slow = launch(start = CoroutineStart.UNDISPATCHED) { selection.load { first.await() } }
        assertTrue(selection.loading)
        val second = result(2)
        selection.load { second }
        first.complete(result(1))
        slow.join()
        assertSame(second, selection.ready)
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { selection.load { yield(); result(3) } }
        selection.clear()
        cancelled.join()
        assertNull(selection.ready)
        selection.load { throw IOException() }
        assertTrue(selection.failed)
        assertNull(selection.ready)
        selection.load { second }
        assertSame(second, selection.ready)
        assertFalse(selection.failed)
    }

    @Test fun cancelledCopyNeverLeavesAReadableInvoice() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val worker = launch(start = CoroutineStart.LAZY) {
            val stream = object : java.io.InputStream() {
                override fun read(): Int = error("Expected a block read")
                override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                    entered.complete(Unit)
                    this@launch.cancel()
                    return 1
                }
            }
            prepareInvoice(cache, stream)
            fail("Cancelled selection became ready")
        }
        worker.start()
        worker.join()
        assertTrue(entered.isCompleted && worker.isCancelled)
        assertTrue(cache.resolve("assistant-camera").listFiles().orEmpty().none { it.name.startsWith("decode") })
    }

    @Test fun cameraDimensionsArabicLinesAndPreparedPixels() = runBlocking {
        for (width in listOf(4032, 6000)) {
            val height = width * 3 / 4
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.WHITE)
            val canvas = Canvas(image)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 56f; color = Color.BLACK }
            listOf("فاتورة المورد ١٢٣٤", "حليب  12.35", "زيت  0.05", "الإجمالي  12.40").forEachIndexed { i, line ->
                canvas.drawText(line, 100f, 180f + i * 100f, ink)
            }
            // Check decimal marks in their own column so surrounding text cannot mask lost detail.
            val prices = listOf("12.35", "١٢٫٣٥")
            prices.forEachIndexed { i, price -> canvas.drawText(price, 900f, 300f + 100f * i, ink) }
            if (width == 6000) {
                val random = java.util.Random(11)
                val row = IntArray(width)
                for (y in 800 until height) {
                    for (x in row.indices) row[x] = Color.rgb(random.nextInt(256), 120, 128)
                    image.setPixels(row, 0, width, 0, y, width, 1)
                }
            }
            val file = File.createTempFile("invoice", ".jpg", cache)
            try {
                file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
                image.recycle()
                assertEquals(width == 4032, file.length() < LIMIT)
                val prepared = file.inputStream().use { prepareInvoice(cache, it) }
                assertTrue(prepared.bytes.size in 1..LIMIT)
                val preview = prepared.preview
                assertTrue(preview.sameAs(BitmapFactory.decodeByteArray(prepared.bytes, 0, prepared.bytes.size)))
                assertTrue(preview.width in 2000..2800)
                val scale = preview.width.toFloat() / width
                prices.forEachIndexed { i, price ->
                    val left = ((900f + ink.measureText(price.take(2))) * scale).roundToInt()
                    val right = ((900f + ink.measureText(price.take(3))) * scale).roundToInt()
                    val baseline = ((300f + 100f * i) * scale).roundToInt()
                    val pixels = (left until right).sumOf { x ->
                        (baseline - 10..baseline + 4).count { y -> Color.red(preview.getPixel(x, y)) < 140 }
                    }
                    assertTrue("Lost decimal mark in $price", pixels >= 3)
                }
                repeat(4) { i ->
                    val y = ((180 + 100 * i) * scale).toInt()
                    val rows = (y - (55 * scale).toInt()..y).count { row ->
                        (0 until (650 * scale).toInt()).any { x -> Color.red(preview.getPixel(x, row)) < 100 }
                    }
                    assertTrue("line $i lost detail", rows >= 12)
                }
                System.getenv("INVOICE_PROOF")?.let { File(it, "$width.jpg").writeBytes(prepared.bytes) }
                preview.recycle()
            } finally { file.delete() }
        }
    }

    @Test fun rotatesAndStripsCameraMetadata() = runBlocking {
        val file = File.createTempFile("invoice", ".jpg", cache)
        try {
            val image = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.WHITE)
            Canvas(image).drawRect(0f, 0f, 100f, 100f, Paint().apply { color = Color.RED })
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            image.recycle()
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "6")
                setAttribute(ExifInterface.TAG_MODEL, "synthetic")
                saveAttributes()
            }
            val result = file.inputStream().use { prepareInvoice(cache, it) }
            assertEquals(200, result.preview.width)
            assertEquals(400, result.preview.height)
            assertTrue(Color.green(result.preview.getPixel(150, 50)) < 40)
            assertNull(ExifInterface(result.bytes.inputStream()).getAttribute(ExifInterface.TAG_MODEL))
        } finally { file.delete() }
    }
}

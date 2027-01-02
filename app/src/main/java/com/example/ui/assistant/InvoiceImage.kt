package com.example.ui.assistant

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val LIMIT = 2097152
internal class PreparedInvoice(val bytes: ByteArray, val preview: Bitmap)

// Native decoders and JPEG encoders may outlive cancellation until the current call returns.
private val decoder = Mutex()

// Keep the original out of memory. A single bounded snapshot also prevents a provider
// changing the file between the bounds, orientation and pixel reads.
internal suspend fun prepareInvoice(cache: File, input: InputStream): PreparedInvoice {
    val dir = File(cache, "assistant-camera").apply { mkdirs() }
    val file = File.createTempFile("decode", ".jpg", dir)
    try {
        file.outputStream().use { out ->
            val buffer = ByteArray(32768)
            var size = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                require(count > 0 && count <= buffer.size)
                size += count
                require(size <= 32 * 1024 * 1024)
                out.write(buffer, 0, count)
            }
        }
        return decoder.withLock { decodeInvoice(file) }
    } finally { file.delete() }
}

private suspend fun decodeInvoice(file: File): PreparedInvoice {
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, info)
    require(info.outMimeType in setOf("image/jpeg", "image/png") &&
        info.outWidth in 1..16384 && info.outHeight in 1..16384 &&
        info.outWidth.toLong() * info.outHeight <= 110_000_000)
    val orientation = if (info.outMimeType == "image/jpeg")
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) else 1
    val options = BitmapFactory.Options().apply { inSampleSize = 1 }
    while (maxOf(info.outWidth, info.outHeight) > 4096 * options.inSampleSize ||
        info.outWidth.toLong() * info.outHeight > 6_800_000L * options.inSampleSize * options.inSampleSize) {
        options.inSampleSize *= 2
    }
    currentCoroutineContext().ensureActive()
    val bitmap = checkNotNull(BitmapFactory.decodeFile(file.path, options))
    val bytes = try {
        val matrix = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(-90f); postScale(-1f, 1f) }
                8 -> setRotate(-90f)
            }
            val scale = minOf(1f, 2800f / maxOf(bitmap.width, bitmap.height))
            postScale(scale, scale)
        }
        if (matrix.isIdentity && !bitmap.hasAlpha()) {
            encodeInvoice(bitmap)
        } else {
            val bounds = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            matrix.mapRect(bounds)
            matrix.postTranslate(-bounds.left, -bounds.top)
            val paper = Bitmap.createBitmap(bounds.width().roundToInt().coerceAtLeast(1),
                bounds.height().roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            try {
                Canvas(paper).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                bitmap.recycle()
                encodeInvoice(paper)
            } finally { paper.recycle() }
        }
    } finally { if (!bitmap.isRecycled) bitmap.recycle() }
    currentCoroutineContext().ensureActive()
    return PreparedInvoice(bytes, checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)))
}

// Drain an oversized encoding without growing a buffer or throwing across JNI.
private class InvoiceOutput : OutputStream() {
    val bytes = ByteArray(LIMIT)
    var size = 0
    override fun write(value: Int) {
        if (size < LIMIT) bytes[size] = value.toByte()
        size++
    }
    override fun write(source: ByteArray, offset: Int, length: Int) {
        if (length <= LIMIT - size) source.copyInto(bytes, size, offset, offset + length)
        size += length
    }
}

private suspend fun encodeInvoice(image: Bitmap): ByteArray {
    val output = InvoiceOutput()
    for (quality in listOf(92, 84, 76, 68)) {
        currentCoroutineContext().ensureActive()
        output.size = 0
        check(image.compress(Bitmap.CompressFormat.JPEG, quality, output))
        if (output.size in 1..LIMIT) return output.bytes.copyOf(output.size)
    }
    error("Retake the invoice closer")
}

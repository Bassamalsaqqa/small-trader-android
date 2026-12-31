package com.example.ui.assistant

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.model.AppLanguage
import com.example.data.mobile.assistant.Json
import com.example.data.mobile.assistant.permitsMedia
import java.io.File
import java.io.InputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*

private const val LIMIT = 2097152

// Only these app-owned, random capture names can survive an interrupted process.
internal fun pruneAssistantMedia(cache: File, now: Long) {
    for ((directory, suffix) in listOf("assistant-camera" to ".jpg", "assistant-voice" to ".m4a")) {
        val folder = File(cache, directory)
        folder.listFiles()?.filter { it.isFile && it.name.endsWith(suffix) && now - it.lastModified() > 300000L }
            ?.forEach { it.delete() }
    }
}

private fun photo(input: InputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(count > 0 && output.size() + count <= LIMIT)
        output.write(buffer, 0, count)
    }
    val bytes = output.toByteArray()
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info)
    require(info.outMimeType in setOf("image/jpeg", "image/png") && info.outWidth in 1..4096 &&
        info.outHeight in 1..4096 && info.outWidth * info.outHeight <= 8000000)
    val orientation = if (info.outMimeType == "image/jpeg") ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) else 1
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
    }
    val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
    val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    output.reset()
    check(upright.compress(Bitmap.CompressFormat.JPEG, 90, output))
    upright.recycle()
    if (bitmap !== upright) bitmap.recycle()
    require(output.size() in 1..LIMIT)
    return output.toByteArray()
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MediaControls(lang: AppLanguage, enabled: Boolean, run: RunTask, profiles: Json,
    documentsEnabled: Boolean = com.example.BuildConfig.ASSISTANT_DOCUMENTS) = with(lang) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attachment by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var audio by remember { mutableStateOf<File?>(null) }
    var capture by remember { mutableStateOf<File?>(null) }
    var failed by remember { mutableStateOf(false) }
    var seconds by remember { mutableIntStateOf(0) }

    fun finish(keep: Boolean) {
        val device = recorder ?: return
        recorder = null
        try {
            device.stop()
            if (keep) {
                val file = checkNotNull(audio)
                require(file.length() in 1L..LIMIT.toLong())
                attachment = "audio/mp4" to file.readBytes()
            }
        } catch (_: Exception) { failed = keep }
        finally { device.release(); audio?.delete(); audio = null }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { finish(false) }
    DisposableEffect(Unit) {
        onDispose { finish(false); capture?.delete(); attachment = null }
    }
    LaunchedEffect(recorder) {
        if (recorder != null) {
            val start = SystemClock.elapsedRealtime()
            while (recorder != null) {
                seconds = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
                if (seconds >= 29) finish(true)
                delay(250)
            }
        }
    }
    fun load(file: File? = null, source: () -> InputStream?) {
        scope.launch {
            try {
                attachment = "image/jpeg" to withContext(Dispatchers.IO) { checkNotNull(source()).use(::photo) }
                failed = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { file?.delete() }
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) load { context.contentResolver.openInputStream(uri) }
    }
    val camera = rememberLauncherForActivityResult(TakePicture()) { ok ->
        val file = capture
        capture = null
        if (ok && file != null) load(file) { file.inputStream() } else file?.delete()
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (!allowed) failed = true
        else try {
            val dir = File(context.cacheDir, "assistant-camera").apply { mkdirs() }
            val file = File.createTempFile("photo", ".jpg", dir)
            capture = file
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".assistant.camera", file))
        } catch (_: Exception) { capture?.delete(); failed = true }
    }
    val mic = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (!allowed) failed = true
        else try {
            failed = false
            seconds = 0
            val dir = File(context.cacheDir, "assistant-voice").apply { mkdirs() }
            val file = File.createTempFile("voice", ".m4a", dir)
            audio = file
            val device = MediaRecorder()
            recorder = device
            device.setAudioSource(MediaRecorder.AudioSource.MIC)
            device.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            device.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            device.setMaxDuration(30000)
            device.setMaxFileSize(LIMIT.toLong())
            device.setOutputFile(file.absolutePath)
            device.prepare()
            device.start()
        } catch (_: Exception) { finish(false); audio?.delete(); failed = true }
    }
    if (failed) Text(tr("تعذّر استخدام المرفق. تأكد من الإذن والحجم أو اكتب طلبك.",
        "Can’t use attachment. Check permission and size, or type your request."), color = MaterialTheme.colorScheme.error)
    val item = attachment
    if (recorder != null) {
        Text(tr("تسجيل صوتي · ", "Recording · ") + seconds + tr(" ثانية", " s"))
        Button(onClick = { finish(true) }) { Text(tr("إنهاء التسجيل", "Stop recording")) }
        TextButton(onClick = { finish(false) }) { Text(tr("إلغاء التسجيل", "Cancel recording")) }
    } else if (item != null) {
        Button(onClick = { run { media(item.first, item.second) } }, enabled = enabled) {
            Text(if (item.first == "audio/mp4") tr("إرسال التسجيل للمراجعة", "Send recording for review")
                else tr("إرسال الصورة للمراجعة", "Send photo for review"))
        }
        TextButton(onClick = { attachment = null }, enabled = enabled) { Text(tr("إزالة", "Remove")) }
    } else {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (documentsEnabled && profiles.permitsMedia("vision")) TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }, enabled = enabled) { Text(tr("تصوير", "Camera")) }
            if (documentsEnabled && profiles.permitsMedia("vision")) TextButton(onClick = { picker.launch(arrayOf("image/jpeg", "image/png")) }, enabled = enabled) { Text(tr("صورة", "Photo")) }
            if (profiles.permitsMedia("audio")) TextButton(onClick = { mic.launch(Manifest.permission.RECORD_AUDIO) }, enabled = enabled) { Text(tr("تسجيل", "Voice")) }
        }
    }
}

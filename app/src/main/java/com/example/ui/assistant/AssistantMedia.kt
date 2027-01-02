package com.example.ui.assistant

import android.Manifest
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.data.mobile.assistant.Json
import com.example.data.mobile.assistant.permitsMedia
import com.example.model.AppLanguage
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*

// The host closes its dialog on recreation. Only this retry hint survives it.
internal val LocalPhotoInterrupted = staticCompositionLocalOf<MutableState<Boolean>?> { null }

internal class InvoiceSelection {
    var ready by mutableStateOf<PreparedInvoice?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var generation = 0L

    fun clear() {
        generation++
        ready = null
        loading = false
        failed = false
    }

    suspend fun load(read: suspend () -> PreparedInvoice) {
        clear()
        val token = generation
        loading = true
        try {
            val result = read()
            currentCoroutineContext().ensureActive()
            if (token == generation) ready = result
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { if (token == generation) failed = true }
        finally { if (token == generation) loading = false }
    }
}

// Only these app-owned, random capture names can survive an interrupted process.
internal fun pruneAssistantMedia(cache: File, now: Long) {
    for ((directory, suffix) in listOf("assistant-camera" to ".jpg", "assistant-voice" to ".m4a")) {
        val folder = File(cache, directory)
        folder.listFiles()?.filter { it.isFile && it.name.endsWith(suffix) && now - it.lastModified() > 300000L }
            ?.forEach { it.delete() }
    }
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MediaControls(lang: AppLanguage, enabled: Boolean, run: RunTask, profiles: Json,
    documentsEnabled: Boolean = com.example.BuildConfig.ASSISTANT_DOCUMENTS) = with(lang) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attachment by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    val selection = remember { InvoiceSelection() }
    var reading by remember { mutableStateOf<Job?>(null) }
    var awaiting by remember { mutableStateOf<String?>(null) }
    // Never restore media bytes or share an old activity result with a new session.
    val interrupted: MutableState<Boolean> = LocalPhotoInterrupted.current ?: rememberSaveable { mutableStateOf(false) }
    val vision = documentsEnabled && profiles.permitsMedia("vision")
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
        onDispose { selection.clear(); reading?.cancel(); finish(false); capture?.delete(); attachment = null }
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
        failed = false
        interrupted.value = true
        reading = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                selection.load {
                    withContext(Dispatchers.IO) {
                        checkNotNull(source()).use { prepareInvoice(context.cacheDir, it) }
                    }
                }
            } finally { file?.delete() }
        }
    }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (awaiting == "picker") {
            awaiting = null
            interrupted.value = false
            if (uri != null && vision) load { context.contentResolver.openInputStream(uri) }
        }
    }
    val camera = rememberLauncherForActivityResult(TakePicture()) { ok ->
        val file = capture
        capture = null
        if (awaiting == "camera") {
            awaiting = null
            interrupted.value = false
            if (ok && file != null && vision) load(file) { file.inputStream() } else file?.delete()
        } else file?.delete()
    }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (awaiting != "permission") return@rememberLauncherForActivityResult
        awaiting = null
        if (!allowed || !vision) { interrupted.value = false; failed = true }
        else try {
            val dir = File(context.cacheDir, "assistant-camera").apply { mkdirs() }
            val file = File.createTempFile("photo", ".jpg", dir)
            capture = file
            awaiting = "camera"
            interrupted.value = true
            camera.launch(FileProvider.getUriForFile(context, context.packageName + ".assistant.camera", file))
        } catch (_: Exception) {
            capture?.delete(); capture = null; awaiting = null; interrupted.value = false; failed = true
        }
    }
    fun resetPhoto() {
        selection.clear()
        reading?.cancel()
        interrupted.value = false
        failed = false
    }
    LaunchedEffect(vision) { if (!vision) resetPhoto() }
    fun takePhoto() {
        resetPhoto()
        interrupted.value = true
        awaiting = "permission"
        try { permission.launch(Manifest.permission.CAMERA) }
        catch (_: Exception) { awaiting = null; interrupted.value = false; failed = true }
    }
    fun pickPhoto() {
        resetPhoto()
        interrupted.value = true
        awaiting = "picker"
        try { picker.launch(arrayOf("image/jpeg", "image/png")) }
        catch (_: Exception) { awaiting = null; interrupted.value = false; failed = true }
    }
    val mic = rememberLauncherForActivityResult(RequestPermission()) { allowed ->
        if (awaiting != "mic") return@rememberLauncherForActivityResult
        awaiting = null
        if (!allowed || !profiles.permitsMedia("audio")) failed = true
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
    if (selection.failed || (interrupted.value && awaiting == null && !selection.loading && selection.ready == null)) Text(
        tr("لم تجهز الصورة. أعد التصوير بوضوح أو اختر صورة أخرى.", "Photo unavailable. Retake it clearly or choose another image."),
        color = MaterialTheme.colorScheme.error)
    val item = attachment
    val invoice = selection.ready
    if (awaiting == "mic") {
        Text(tr("بانتظار إذن الميكروفون…", "Waiting for microphone permission…"))
    } else if (awaiting != null || selection.loading) {
        Text(tr("جارٍ تجهيز الصورة…", "Preparing photo…"))
        if (selection.loading) TextButton(onClick = ::resetPhoto) { Text(tr("إلغاء", "Cancel")) }
    } else if (invoice != null && vision) {
        var zoom by remember(invoice) { mutableStateOf(false) }
        val bitmap = invoice.preview
        Text(tr("تأكد من وضوح الأرقام والفواصل العشرية قبل الإرسال.", "Check the numbers and decimal points before sending."))
        Box(Modifier.fillMaxWidth().heightIn(max = 280.dp).then(
            if (zoom) Modifier.horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState()) else Modifier
        )) {
            Image(bitmap.asImageBitmap(), tr("الصورة التي ستُرسل", "Photo to be sent"),
                if (zoom) with(LocalDensity.current) { Modifier.size(bitmap.width.toDp(), bitmap.height.toDp()) }
                else Modifier.fillMaxWidth())
        }
        FlowRow {
            TextButton(onClick = { zoom = !zoom }) {
                Text(if (zoom) tr("الصورة كاملة", "Fit photo") else tr("تكبير", "Zoom in"))
            }
            TextButton(onClick = ::takePhoto, enabled = enabled) { Text(tr("إعادة التصوير", "Retake")) }
            TextButton(onClick = ::pickPhoto, enabled = enabled) { Text(tr("اختيار صورة أخرى", "Choose another")) }
            TextButton(onClick = ::resetPhoto, enabled = enabled) { Text(tr("إزالة", "Remove")) }
        }
        Button(onClick = {
            if (selection.ready === invoice) {
                interrupted.value = false
                run { media("image/jpeg", invoice.bytes) }
            }
        }, enabled = enabled) {
            Text(tr("إرسال الصورة للمراجعة", "Send photo for review"))
        }
    } else if (recorder != null) {
        Text(tr("تسجيل صوتي · ", "Recording · ") + seconds + tr(" ثانية", " s"))
        Button(onClick = { finish(true) }) { Text(tr("إنهاء التسجيل", "Stop recording")) }
        TextButton(onClick = { finish(false) }) { Text(tr("إلغاء التسجيل", "Cancel recording")) }
    } else if (item != null) {
        Button(onClick = { run { media(item.first, item.second) } }, enabled = enabled) {
            Text(tr("إرسال التسجيل للمراجعة", "Send recording for review"))
        }
        TextButton(onClick = { attachment = null }, enabled = enabled) { Text(tr("إزالة", "Remove")) }
    } else {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (vision) TextButton(onClick = ::takePhoto, enabled = enabled) { Text(tr("تصوير", "Camera")) }
            if (vision) TextButton(onClick = ::pickPhoto, enabled = enabled) { Text(tr("صورة", "Photo")) }
            if (profiles.permitsMedia("audio")) TextButton(onClick = {
                awaiting = "mic"
                try { mic.launch(Manifest.permission.RECORD_AUDIO) }
                catch (_: Exception) { awaiting = null; interrupted.value = false; failed = true }
            }, enabled = enabled) { Text(tr("تسجيل", "Voice")) }
        }
    }
}

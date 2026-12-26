package com.example.ui.screens

import android.content.Context
import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.model.AppLanguage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Called on the UI thread. A pause invalidates the tap even if the app resumes before the reply.
internal suspend fun Lifecycle.verifyForHandoff(verify: suspend () -> Boolean): Boolean {
    if (!currentState.isAtLeast(Lifecycle.State.RESUMED)) return false
    var paused = false
    val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) paused = true }
    addObserver(observer)
    return try {
        val verified = verify()
        currentCoroutineContext().ensureActive()
        verified && !paused && currentState.isAtLeast(Lifecycle.State.RESUMED)
    } finally {
        removeObserver(observer)
    }
}

internal fun AppLanguage.documentReviewRequired(): String = tr(
    "تعذّر نسخ المستند أو مشاركته. تأكد من تسجيل الدخول وافتح المستند من جديد.",
    "Couldn’t copy or share. Check that you’re signed in and reopen the document."
)

/** Reports whether Android opened the chooser. Delivery remains under the user's control. */
internal fun Context.openTextChooser(title: String, text: String): Boolean {
    if (text.isBlank()) return false
    return try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, title))
        true
    } catch (_: RuntimeException) {
        false
    }
}

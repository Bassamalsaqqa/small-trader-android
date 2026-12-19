package com.example.ui.screens

import android.content.Context
import android.content.Intent
import com.example.model.AppLanguage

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

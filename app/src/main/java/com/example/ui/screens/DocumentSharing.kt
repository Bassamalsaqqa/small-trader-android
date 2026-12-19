package com.example.ui.screens

import android.content.Context
import android.content.Intent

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

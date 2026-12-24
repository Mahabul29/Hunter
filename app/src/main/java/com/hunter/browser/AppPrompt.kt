package com.hunter.browser

import android.webkit.WebResourceRequest
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** True when a page tries to open another app by itself, without a tap. */
fun needsAppPrompt(request: WebResourceRequest): Boolean {
    val scheme = request.url.scheme?.lowercase() ?: return false
    val web = scheme in setOf("http", "https", "about", "javascript", "blob", "data")
    return !web && AdBlocker.enabled && !request.hasGesture()
}

fun AppCompatActivity.confirmOpenApp(open: () -> Unit) {
    MaterialAlertDialogBuilder(this)
        .setMessage(R.string.open_app_confirm)
        .setNegativeButton(R.string.block, null)
        .setPositiveButton(R.string.allow) { _, _ -> open() }
        .show()
}

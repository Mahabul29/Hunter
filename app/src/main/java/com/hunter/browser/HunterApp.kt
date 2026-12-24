package com.hunter.browser

import android.app.Application
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.appcompat.app.AppCompatDelegate
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewFeature

class HunterApp : Application() {
    override fun onCreate() {
        super.onCreate()
        applyTheme(Prefs.get(this).getString(Prefs.THEME, "dark"))
        AdBlocker.enabled = Prefs.get(this).getBoolean(Prefs.ADBLOCK, true)
        AdBlocker.update(this)
        blockInServiceWorkers()
    }

    /** Service workers fetch outside the page, so they need their own filter. */
    private fun blockInServiceWorkers() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE) ||
            !WebViewFeature.isFeatureSupported(
                WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST
            )
        ) return
        ServiceWorkerControllerCompat.getInstance()
            .setServiceWorkerClient(object : ServiceWorkerClientCompat() {
                override fun shouldInterceptRequest(
                    request: WebResourceRequest
                ): WebResourceResponse? =
                    if (AdBlocker.shouldBlock(request)) AdBlocker.emptyResponse() else null
            })
    }

    companion object {
        fun applyTheme(theme: String?) {
            AppCompatDelegate.setDefaultNightMode(
                when (theme) {
                    "light" -> AppCompatDelegate.MODE_NIGHT_NO
                    "system" -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    else -> AppCompatDelegate.MODE_NIGHT_YES
                }
            )
        }
    }
}

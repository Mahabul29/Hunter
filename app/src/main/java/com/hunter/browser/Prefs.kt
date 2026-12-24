package com.hunter.browser

import android.content.Context
import android.content.SharedPreferences
import android.webkit.CookieManager
import android.webkit.WebView

/** Names of the saved settings, shared by the browser and the Home screen web apps. */
object Prefs {
    const val NAME = "hunter_prefs"
    const val ADBLOCK = "adblock"
    const val DESKTOP = "desktop_site"
    const val ENGINE = "search_engine"
    const val THEME = "theme"
    const val TEXT_ZOOM = "text_zoom"
    const val JAVASCRIPT = "site_javascript"
    const val COOKIES = "site_cookies"
    const val THIRD_PARTY = "site_third_party_cookies"
    const val IMAGES = "site_images"
    const val POPUPS = "site_popups"
    const val AUTOPLAY = "site_autoplay"
    const val LOCATION = "site_location"
    const val CAMERA = "site_camera"
    const val MICROPHONE = "site_microphone"
    const val DOWNLOAD_NOTIFY = "download_notify"

    /** Search engines: name to search address. The first one is the default. */
    val ENGINES = linkedMapOf(
        "Google" to "https://www.google.com/search?q=",
        "Bing" to "https://www.bing.com/search?q=",
        "DuckDuckGo" to "https://duckduckgo.com/?q=",
        "Brave" to "https://search.brave.com/search?q=",
        "Yahoo" to "https://search.yahoo.com/search?p="
    )

    fun get(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun engine(context: Context): String =
        get(context).getString(ENGINE, null)?.takeIf { it in ENGINES } ?: ENGINES.keys.first()

    fun searchUrl(context: Context): String = ENGINES.getValue(engine(context))

    /** Applies the site settings and text size to one WebView. */
    fun applyTo(webView: WebView) {
        val p = get(webView.context)
        webView.settings.apply {
            javaScriptEnabled = p.getBoolean(JAVASCRIPT, true)
            loadsImagesAutomatically = p.getBoolean(IMAGES, true)
            javaScriptCanOpenWindowsAutomatically = p.getBoolean(POPUPS, false)
            mediaPlaybackRequiresUserGesture = !p.getBoolean(AUTOPLAY, true)
            textZoom = p.getInt(TEXT_ZOOM, 100)
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(p.getBoolean(COOKIES, true))
            setAcceptThirdPartyCookies(webView, p.getBoolean(THIRD_PARTY, true))
        }
    }
}

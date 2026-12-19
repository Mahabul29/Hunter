package com.hunter.browser

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Network level ad / tracker blocker.
 *
 * Every sub-request (scripts, images, iframes, XHR) whose host is on the list below is
 * answered with an empty response, so the ad never loads. The page you open itself
 * (main frame) is never blocked.
 *
 * To block more, add a domain to [blockedHosts]. A parent domain also blocks all its
 * sub-domains (e.g. "doubleclick.net" blocks "ad.doubleclick.net").
 * To turn the blocker off completely, set [enabled] to false.
 */
object AdBlocker {

    var enabled = true

    private val blockedHosts: Set<String> = setOf(
        // Google ads / tracking
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "googletagservices.com", "google-analytics.com", "adservice.google.com",
        "2mdn.net", "admob.com",
        // Big ad networks / exchanges
        "adnxs.com", "adsrvr.org", "adform.net", "advertising.com", "criteo.com",
        "criteo.net", "rubiconproject.com", "pubmatic.com", "openx.net",
        "casalemedia.com", "smartadserver.com", "amazon-adsystem.com", "media.net",
        "yieldmo.com", "sharethrough.com", "teads.tv", "33across.com", "bidswitch.net",
        "contextweb.com", "lijit.com", "sovrn.com", "indexww.com", "spotxchange.com",
        "springserve.com", "tremorhub.com", "serving-sys.com", "adroll.com",
        "adtech.com", "adtechus.com", "yieldlab.net", "smaato.net", "mookie1.com",
        "adition.com", "atdmt.com", "zedo.com", "everesttech.net", "tapad.com",
        "adsymptotic.com",
        // Native / content-recommendation ads
        "outbrain.com", "taboola.com", "revcontent.com", "mgid.com",
        // Pop-ups, pop-unders, adult / shady networks
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com",
        "juicyads.com", "trafficjunky.net", "adsterra.com", "hilltopads.net",
        "clickadu.com", "onclickads.net",
        // Mobile ad SDK networks
        "adcolony.com", "applovin.com", "mopub.com", "inmobi.com", "chartboost.com",
        "vungle.com", "startapp.com",
        // Trackers / data brokers
        "moatads.com", "scorecardresearch.com", "quantserve.com", "bluekai.com",
        "demdex.net", "krxd.net", "agkn.com", "rlcdn.com", "crwdcntrl.net",
        // Social ad / pixel hosts
        "ads-twitter.com", "ads.linkedin.com", "ads.yahoo.com", "bat.bing.com",
        "an.facebook.com", "ads.pinterest.com", "ads.tiktok.com", "analytics.tiktok.com"
    )

    fun shouldBlock(request: WebResourceRequest): Boolean {
        if (!enabled || request.isForMainFrame) return false
        val host = request.url.host?.lowercase() ?: return false
        return isBlockedHost(host)
    }

    private fun isBlockedHost(host: String): Boolean {
        val parts = host.split('.')
        // Check "a.b.c.com", "b.c.com", "c.com" (never the bare TLD).
        for (i in 0 until parts.size - 1) {
            if (parts.subList(i, parts.size).joinToString(".") in blockedHosts) return true
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
}

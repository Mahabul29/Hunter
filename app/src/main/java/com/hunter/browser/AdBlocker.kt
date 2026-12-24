package com.hunter.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Ad / tracker blocker. Besides the built-in rules it downloads public block lists
 * ([sources]) once a week. Three layers:
 *
 * 1. Network: sub-requests to known ad hosts ([blockedHosts]) or ad URL patterns
 *    ([blockedPaths]) get an empty response. The page you open itself is never blocked.
 * 2. Page cleanup: [SCRIPT] hides leftover ad boxes on every site.
 * 3. YouTube: [SCRIPT] also removes the ad data from YouTube's player responses and
 *    skips any ad that still starts playing.
 *
 * To block more, add a domain to [blockedHosts] (a parent domain also blocks all its
 * sub-domains) or a URL fragment to [blockedPaths]. To turn everything off, use the
 * Ad blocker switch in Settings.
 */
object AdBlocker {

    @Volatile
    var enabled = true

    /** Public block lists: StevenBlack (ads, malware) and HaGeZi (pop-up ads). */
    private val sources = mapOf(
        "stevenblack.txt" to
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "popupads.txt" to
            "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/wildcard/popupads-onlydomains.txt"
    )
    private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    @Volatile
    private var listHosts: Set<String> = emptySet()
    private val updating = AtomicBoolean(false)

    /** Requests and pop-ups stopped since the app started. */
    val blocked = AtomicInteger()

    val ruleCount: Int get() = blockedHosts.size + listHosts.size

    /** Loads the saved lists, then downloads any that are missing or old (all if [force]). */
    fun update(context: Context, force: Boolean = false) {
        if (!updating.compareAndSet(false, true)) return
        val dir = File(context.applicationContext.filesDir, "blocklists")
        thread {
            try {
                dir.mkdirs()
                load(dir)
                var changed = false
                for ((name, address) in sources) {
                    val file = File(dir, name)
                    val old = System.currentTimeMillis() - file.lastModified() > MAX_AGE_MS
                    if (force || old) changed = download(address, file) || changed
                }
                if (changed) load(dir)
            } catch (e: Exception) {
                // Keep whatever is already loaded.
            } finally {
                updating.set(false)
            }
        }
    }

    private fun load(dir: File) {
        val hosts = HashSet<String>()
        for (name in sources.keys) {
            val file = File(dir, name)
            if (file.exists()) file.forEachLine { line -> parse(line)?.let { hosts.add(it) } }
        }
        listHosts = hosts
    }

    /** Reads "0.0.0.0 ads.example.com" and plain "ads.example.com" lines. */
    private fun parse(line: String): String? {
        val text = line.substringBefore('#').trim()
        if (text.isEmpty()) return null
        val host = text.substringAfterLast(' ').substringAfterLast('\t').lowercase()
        val valid = '.' in host && host.any { it.isLetter() } && host != "localhost.localdomain"
        return if (valid) host else null
    }

    /** Replaces [file] only with a complete, sensible looking list. */
    private fun download(address: String, file: File): Boolean = try {
        val temp = File(file.path + ".tmp")
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        check(connection.responseCode == 200)
        connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it) } }
        check(temp.useLines { lines -> lines.count { parse(it) != null } } > 500)
        temp.renameTo(file)
    } catch (e: Exception) {
        false
    }

    private val blockedHosts: Set<String> = setOf(
        // Google ads / tracking
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "googletagservices.com", "google-analytics.com", "adservice.google.com",
        "2mdn.net", "admob.com", "adtrafficquality.google",
        "fundingchoicesmessages.google.com",
        // Big ad networks / exchanges
        "adnxs.com", "adsrvr.org", "adform.net", "advertising.com", "criteo.com",
        "criteo.net", "rubiconproject.com", "pubmatic.com", "openx.net",
        "casalemedia.com", "smartadserver.com", "amazon-adsystem.com", "media.net",
        "yieldmo.com", "sharethrough.com", "teads.tv", "33across.com", "bidswitch.net",
        "contextweb.com", "lijit.com", "sovrn.com", "indexww.com", "spotxchange.com",
        "springserve.com", "tremorhub.com", "serving-sys.com", "adroll.com",
        "adtech.com", "adtechus.com", "yieldlab.net", "smaato.net", "mookie1.com",
        "adition.com", "atdmt.com", "zedo.com", "everesttech.net", "tapad.com",
        "adsymptotic.com", "adsafeprotected.com", "doubleverify.com", "adzerk.net",
        "bidvertiser.com", "adskeeper.com", "adskeeper.co.uk", "ad.gt",
        // Native / content-recommendation ads
        "outbrain.com", "taboola.com", "revcontent.com", "mgid.com",
        // Pop-ups, pop-unders, adult / shady networks
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com",
        "juicyads.com", "trafficjunky.net", "adsterra.com", "hilltopads.net",
        "clickadu.com", "onclickads.net", "richpush.co",
        // Mobile ad SDK networks
        "adcolony.com", "applovin.com", "mopub.com", "inmobi.com", "chartboost.com",
        "vungle.com", "startapp.com",
        // Trackers / data brokers
        "moatads.com", "scorecardresearch.com", "quantserve.com", "bluekai.com",
        "demdex.net", "krxd.net", "agkn.com", "rlcdn.com", "crwdcntrl.net",
        "imrworldwide.com",
        // Social ad / pixel hosts
        "ads-twitter.com", "ads.linkedin.com", "ads.yahoo.com", "bat.bing.com",
        "an.facebook.com", "ads.pinterest.com", "ads.tiktok.com", "analytics.tiktok.com"
    )

    /** URL fragments that only ad requests use (checked on every host, e.g. YouTube). */
    private val blockedPaths: List<String> = listOf(
        "/pagead/", "/gampad/ads", "/api/stats/ads", "/ptracking", "/get_midroll_",
        "/adserver/", "/adframe", "/banner_ads/", "/doubleclick/", "/pcs/activeview"
    )

    fun shouldBlock(request: WebResourceRequest): Boolean {
        if (!enabled || request.isForMainFrame) return false
        val host = request.url.host?.lowercase() ?: return false
        val path = request.url.path.orEmpty()
        val block = isBlockedHost(host) || blockedPaths.any { path.contains(it) }
        if (block) blocked.incrementAndGet()
        return block
    }

    /** True if a whole page on this host is an ad (used for pop-ups and redirects). */
    fun isAdPage(url: Uri): Boolean {
        val host = url.host?.lowercase() ?: return false
        return enabled && isBlockedHost(host)
    }

    private fun isBlockedHost(host: String): Boolean {
        val parts = host.split('.')
        // Check "a.b.c.com", "b.c.com", "c.com" (never the bare TLD).
        for (i in 0 until parts.size - 1) {
            val domain = parts.subList(i, parts.size).joinToString(".")
            if (domain in blockedHosts || domain in listHosts) return true
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

    /**
     * JavaScript injected into every page (as early as the WebView allows, and again after
     * load as a fallback). It is safe to run twice.
     */
    val SCRIPT = """
(function () {
  if (window.__hunterAdBlock) return;
  window.__hunterAdBlock = true;

  var host = location.hostname;
  var isYT = host === 'youtube.com' || host.slice(-12) === '.youtube.com';

  // ---- 1. Hide ad boxes on every site --------------------------------------
  var selectors = [
    'ins.adsbygoogle', '.adsbygoogle', 'iframe[id^="aswift"]',
    'iframe[id^="google_ads_iframe"]', '[id^="google_ads_iframe"]',
    '[id^="div-gpt-ad"]', '[id^="gpt_unit"]',
    'iframe[src*="doubleclick.net"]', 'iframe[src*="googlesyndication.com"]',
    'iframe[src*="adservice.google"]', 'iframe[src*="taboola.com"]',
    'iframe[src*="outbrain.com"]',
    '[data-ad-slot]', '[data-ad-client]', '[data-google-query-id]',
    '[aria-label="Advertisement"]', '[aria-label="advertisement"]',
    '.ad-banner', '.ad-container', '.ad-wrapper', '.ad-slot', '.advert',
    '.advertisement', '.ads-container', '.ads-wrapper', '.sponsored-ad',
    '#ad-container', '#ads-container', '#adbox', '#sidebar-ads',
    '.taboola', '.OUTBRAIN', '.trc_rbox_container', '.ob-widget',
    '#taboola-below-article', '.google-auto-placed'
  ];
  if (isYT) {
    selectors.push(
      '#masthead-ad', '#player-ads', '.video-ads', '.ytp-ad-overlay-container',
      '.ytp-ad-overlay-slot', '.ytp-ad-image-overlay', '.ytp-paid-content-overlay',
      'ytd-ad-slot-renderer', 'ytd-in-feed-ad-layout-renderer',
      'ytd-banner-promo-renderer', 'ytd-promoted-sparkles-web-renderer',
      'ytd-display-ad-renderer', 'ytd-promoted-video-renderer',
      'ytd-companion-slot-renderer', 'ytd-player-legacy-desktop-watch-ads-renderer',
      'ytm-promoted-sparkles-web-renderer', 'ytm-companion-ad-renderer',
      'ytm-promoted-video-renderer', 'ytm-display-ad-renderer',
      'ytm-ad-slot-renderer', 'ad-slot-renderer', 'ytm-statement-banner-renderer'
    );
  }

  function addStyle() {
    var root = document.head || document.documentElement;
    if (!root) return false;
    var s = document.createElement('style');
    s.textContent = selectors.join(',') + '{display:none !important;}';
    root.appendChild(s);
    return true;
  }
  if (!addStyle()) document.addEventListener('DOMContentLoaded', addStyle);

  if (!isYT) return;

  // ---- 2. YouTube: remove the ads from the player data ----------------------
  function strip(o) {
    if (o && typeof o === 'object') {
      delete o.adPlacements;
      delete o.adSlots;
      delete o.playerAds;
    }
    return o;
  }
  function stripResponse(r) {
    strip(r);
    if (r && r.playerResponse) strip(r.playerResponse);
    if (Array.isArray(r)) {
      for (var i = 0; i < r.length; i++) {
        if (r[i] && r[i].playerResponse) strip(r[i].playerResponse);
      }
    }
    return r;
  }

  try {
    var origParse = JSON.parse;
    JSON.parse = function () {
      var r = origParse.apply(this, arguments);
      try { stripResponse(r); } catch (e) {}
      return r;
    };
  } catch (e) {}

  try {
    var origJson = Response.prototype.json;
    Response.prototype.json = function () {
      return origJson.apply(this, arguments).then(function (r) {
        try { stripResponse(r); } catch (e) {}
        return r;
      });
    };
  } catch (e) {}

  try {
    var initialPlayer;
    Object.defineProperty(window, 'ytInitialPlayerResponse', {
      configurable: true,
      get: function () { return initialPlayer; },
      set: function (v) { initialPlayer = strip(v); }
    });
  } catch (e) {}

  // ---- 3. YouTube: skip any ad that still starts -----------------------------
  var mutedByUs = false;
  setInterval(function () {
    try {
      var player = document.querySelector('#movie_player, .html5-video-player');
      var adShowing = !!player && (player.classList.contains('ad-showing') ||
                                   player.classList.contains('ad-interrupting'));
      var skipBtn = document.querySelector(
        '.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button');
      if (skipBtn) skipBtn.click();
      var closeBtn = document.querySelector('.ytp-ad-overlay-close-button');
      if (closeBtn) closeBtn.click();

      var video = document.querySelector('video.html5-main-video, video');
      if (adShowing && video) {
        if (!video.muted) { video.muted = true; mutedByUs = true; }
        if (isFinite(video.duration) && video.duration > 0) {
          video.currentTime = video.duration;
        }
      } else if (!adShowing && mutedByUs && video) {
        video.muted = false;
        mutedByUs = false;
      }
    } catch (e) {}
  }, 300);
})();
""".trimIndent()
}

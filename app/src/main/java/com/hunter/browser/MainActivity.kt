package com.hunter.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.DownloadManager
import android.app.PictureInPictureParams
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Message
import android.text.TextUtils
import android.util.Rational
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import android.graphics.BitmapFactory
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONTokener

/**
 * Hunter: a small WebView based browser with tabs.
 *
 * Change HOME_URL to change the start page. Search engines are listed in Prefs.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        // Hunter's own start page (app/src/main/assets/home.html), served over https
        // by WebViewAssetLoader so it can keep its settings (localStorage).
        private const val ASSET_HOST = "appassets.androidplatform.net"
        private const val HOME_URL = "https://$ASSET_HOST/assets/home.html"
        private const val HOME_SEARCH_URL = "https://$ASSET_HOST/search"

        private const val PREFS = Prefs.NAME
        private const val KEY_ADBLOCK = Prefs.ADBLOCK
        private const val KEY_DESKTOP = Prefs.DESKTOP
        private const val KEY_AUTO_PIP = "auto_pip"

        private const val STATE_URLS = "tab_urls"
        private const val STATE_CURRENT = "tab_current"

        // Width and height (px) of the page previews in the tab switcher.
        private const val THUMB_SIZE = 400

        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Safari/537.36"

        // Layout width (in CSS px) that pages get in desktop mode.
        private const val DESKTOP_VIEWPORT_WIDTH = 1024

        // Returns the address of the page's largest logo (apple-touch-icon, else icon link).
        private const val ICON_LINK_SCRIPT = """
            (function () {
              function size(l) {
                var n = parseInt((l.getAttribute('sizes') || '').split('x')[0], 10);
                return isNaN(n) ? 0 : n;
              }
              function best(sel) {
                var list = document.querySelectorAll(sel), b = null;
                for (var i = 0; i < list.length; i++) {
                  var l = list[i];
                  if (!l.href) continue;
                  if (!b || size(l) > size(b)) b = l;
                }
                return b ? b.href : '';
              }
              return best('link[rel~="apple-touch-icon"],link[rel~="apple-touch-icon-precomposed"]')
                  || best('link[rel~="icon"]');
            })()
        """
    }

    private data class PendingDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?
    )

    /** One browser tab: its own WebView plus a little bookkeeping. */
    private class Tab(val webView: WebView, val parent: Tab?) {
        var title: String = ""
        var pendingUrl: String? = null
        var favicon: Bitmap? = null
        var thumbnail: Bitmap? = null
    }

    private val tabs = mutableListOf<Tab>()
    private var current: Tab? = null

    /** WebView of the tab that is on screen right now. */
    private val webView: WebView get() = current!!.webView

    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var webContainer: FrameLayout
    private lateinit var btnReload: ImageButton
    private lateinit var tabCount: TextView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var topBar: View
    private lateinit var bottomBar: View

    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private var mobileUserAgent = ""
    private var desktopMode = false
    private val adScriptHandlers = mutableMapOf<WebView, ScriptHandler>()
    private val history by lazy { HistoryStore(this) }
    private val permissions = WebPermissions(this)

    private val historyScreen =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val url = result.data?.getStringExtra(HistoryActivity.EXTRA_URL)
            if (url != null) webView.loadUrl(url)
        }

    /** The start page, told which language and colours to use. */
    private fun homeUrl(): String {
        val config = resources.configuration
        val night = config.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val light = if (night == Configuration.UI_MODE_NIGHT_YES) 0 else 1
        return "$HOME_URL?lang=${config.locales[0].language}&light=$light"
    }

    private fun goHome(wv: WebView) {
        wv.settings.javaScriptEnabled = true // the start page needs it
        wv.loadUrl(homeUrl())
    }

    private val assetLoader by lazy {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
    }

    private fun isHomeUrl(url: String?) = url != null && url.startsWith(HOME_URL)

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: PendingDownload? = null
    private var isLoading = false

    private val fileChooser =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            filePathCallback?.onReceiveValue(uris)
            filePathCallback = null
        }

    private val storagePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val pending = pendingDownload
            pendingDownload = null
            if (pending != null) {
                if (granted) enqueueDownload(pending) else toast(R.string.download_denied)
            }
        }

    /** Stops a page from sending you to an ad. An empty pop-up tab is closed again. */
    private fun blockAdPage(view: WebView, url: Uri): Boolean {
        if (!AdBlocker.isAdPage(url)) return false
        AdBlocker.blocked.incrementAndGet()
        view.stopLoading()
        val tab = tabs.firstOrNull { it.webView === view }
        if (tab?.parent != null && view.copyBackForwardList().size == 0) {
            view.post { closeTab(tab) }
        }
        toast(R.string.popup_blocked)
        return true
    }

    // -------------------------------------------------- Shared client objects

    private val tabClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val url = request.url.toString()
            // Searches typed on the start page go to the chosen search engine.
            if (url.startsWith(HOME_SEARCH_URL) && isHomeUrl(view.url)) {
                val query = request.url.getQueryParameter("q").orEmpty()
                view.loadUrl(Prefs.searchUrl(view.context) + URLEncoder.encode(query, "UTF-8"))
                return true
            }
            if (blockAdPage(view, request.url)) return true
            if (needsAppPrompt(request)) {
                confirmOpenApp { handleExternalScheme(request.url) }
                return true
            }
            return handleExternalScheme(request.url)
        }

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            // Serves the built-in start page from the app's assets.
            assetLoader.shouldInterceptRequest(request.url)?.let { return it }
            return if (AdBlocker.shouldBlock(request)) AdBlocker.emptyResponse()
            else super.shouldInterceptRequest(view, request)
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            tabs.firstOrNull { it.webView === view }?.favicon = favicon
            view.settings.javaScriptEnabled =
                isHomeUrl(url) || prefs.getBoolean(Prefs.JAVASCRIPT, true)
            // Some pop-ups skip shouldOverrideUrlLoading, so check again here.
            val popup = tabs.firstOrNull { it.webView === view }?.parent != null
            if (popup && url != null && view.copyBackForwardList().size == 0 &&
                blockAdPage(view, Uri.parse(url))
            ) return
            if (view !== current?.webView) return
            setLoading(true)
            showUrl(url)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            applyDesktopViewport(view)
            injectAdScript(view)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            applyDesktopViewport(view)
            injectAdScript(view)
            if (view !== current?.webView) return
            setLoading(false)
            swipe.isRefreshing = false
            showUrl(url)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            if (url != null && !isReload && !isHomeUrl(url)) history.add(url, view.title.orEmpty())
            if (view !== current?.webView) return
            showUrl(url)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame) return
            val failing = request.url.toString()
            val html = """
                <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
                <style>
                  body{background:#14161C;color:#fff;font-family:sans-serif;padding:32px;text-align:center}
                  h2{margin-top:25vh}
                  p{color:#8A8F9C;word-break:break-all}
                </style></head><body>
                <h2>${TextUtils.htmlEncode(getString(R.string.load_error))}</h2>
                <p>${TextUtils.htmlEncode(error.description.toString())}</p>
                <p>${TextUtils.htmlEncode(failing)}</p>
                <p>${TextUtils.htmlEncode(getString(R.string.load_retry))}</p>
                </body></html>
            """.trimIndent()
            view.loadDataWithBaseURL(failing, html, "text/html", "UTF-8", failing)
        }
    }

    private val tabChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (view !== current?.webView) return
            progress.progress = newProgress
            progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            tabs.firstOrNull { it.webView === view }?.title = title.orEmpty()
            val url = view.url
            if (url != null && !title.isNullOrBlank()) history.setTitle(url, title)
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            tabs.firstOrNull { it.webView === view }?.favicon = icon
        }

        // Links that open in a new window (target=_blank, window.open) become new tabs.
        // Pop-ups that were not started by the user are blocked.
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message
        ): Boolean {
            if (!isUserGesture && !prefs.getBoolean(Prefs.POPUPS, false)) return false
            val tab = createTab(null, select = true, parent = current)
            val transport = resultMsg.obj as WebView.WebViewTransport
            transport.webView = tab.webView
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            tabs.firstOrNull { it.webView === window }?.let { closeTab(it) }
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            permissions.onPermissionRequest(request)
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String,
            callback: GeolocationPermissions.Callback
        ) {
            permissions.onLocationRequest(origin, callback)
        }

        override fun onShowFileChooser(
            webView: WebView,
            callback: ValueCallback<Array<Uri>>,
            params: FileChooserParams
        ): Boolean {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = callback
            return try {
                fileChooser.launch(params.createIntent())
                true
            } catch (e: ActivityNotFoundException) {
                filePathCallback = null
                callback.onReceiveValue(null)
                false
            }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (customView != null) {
                callback.onCustomViewHidden()
                return
            }
            customView = view
            customViewCallback = callback
            fullscreenContainer.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            fullscreenContainer.visibility = View.VISIBLE
            WindowInsetsControllerCompat(window, window.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        override fun onHideCustomView() {
            hideCustomView()
        }
    }

    private val downloadListener =
        DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                toast(R.string.download_blob)
                return@DownloadListener
            }
            val pending = PendingDownload(url, userAgent, contentDisposition, mimeType)
            val needsPermission = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            if (needsPermission) {
                pendingDownload = pending
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                enqueueDownload(pending)
            }
        }

    // -------------------------------------------------------------- Lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        swipe = findViewById(R.id.swipe)
        webContainer = findViewById(R.id.webContainer)
        btnReload = findViewById(R.id.btnReload)
        tabCount = findViewById(R.id.tabCount)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)

        AdBlocker.enabled = prefs.getBoolean(KEY_ADBLOCK, true)
        desktopMode = prefs.getBoolean(KEY_DESKTOP, false)

        setupControls()
        setupBackHandler()

        val savedUrls = savedInstanceState?.getStringArrayList(STATE_URLS)
        if (!savedUrls.isNullOrEmpty()) {
            // The app was killed in the background: bring the tabs back (loaded when opened).
            savedUrls.forEach { url ->
                createTab(null, select = false).pendingUrl =
                    if (url.isEmpty() || isHomeUrl(url)) homeUrl() else url
            }
            val index = (savedInstanceState?.getInt(STATE_CURRENT, 0) ?: 0)
                .coerceIn(0, tabs.size - 1)
            selectTab(tabs[index])
        } else if (!loadFromIntent(intent)) {
            createTab(homeUrl())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadFromIntent(intent)
    }

    /** Links from other apps and Home screen shortcuts open in a new tab. */
    private fun loadFromIntent(intent: Intent?): Boolean {
        if (intent?.action == SearchWidget.ACTION_SEARCH) {
            newTab()
            urlBar.postDelayed({ focusSearch() }, 300)
            return true
        }
        val data = intent?.data
        if (intent?.action == Intent.ACTION_VIEW && data != null) {
            createTab(data.toString())
            return true
        }
        return false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(
            STATE_URLS,
            ArrayList(tabs.map { it.webView.url ?: it.pendingUrl ?: "" })
        )
        outState.putInt(STATE_CURRENT, tabs.indexOf(current).coerceAtLeast(0))
    }

    override fun onPause() {
        // Keep the page (and its video) running while in Picture-in-Picture.
        if (!isInPictureInPictureMode) current?.webView?.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        current?.webView?.onResume()
        // Settings may have changed on the settings screen.
        tabs.forEach {
            Prefs.applyTo(it.webView)
            if (isHomeUrl(it.webView.url)) it.webView.settings.javaScriptEnabled = true
        }
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        tabs.forEach {
            webContainer.removeView(it.webView)
            it.webView.stopLoading()
            it.webView.destroy()
        }
        tabs.clear()
        super.onDestroy()
    }

    // ------------------------------------------------------------------- Tabs

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val wv = WebView(this)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            // Look like a normal mobile browser instead of an embedded WebView.
            if (mobileUserAgent.isEmpty()) {
                mobileUserAgent = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
            }
            userAgentString = if (desktopMode) DESKTOP_UA else mobileUserAgent
        }
        Prefs.applyTo(wv)
        wv.webViewClient = tabClient
        wv.webChromeClient = tabChromeClient
        wv.setDownloadListener(downloadListener)
        if (AdBlocker.enabled) installAdScript(wv)
        return wv
    }

    // ------------------------------------------------------------- Ad blocker

    /** Runs the ad script before the page's own scripts (needs a recent WebView). */
    private fun installAdScript(wv: WebView) {
        if (adScriptHandlers.containsKey(wv)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            adScriptHandlers[wv] =
                WebViewCompat.addDocumentStartJavaScript(wv, AdBlocker.SCRIPT, setOf("*"))
        } catch (e: Exception) {
            // Falls back to injectAdScript() after the page has loaded.
        }
    }

    /** Fallback for old WebViews: inject after load (the script ignores a second run). */
    private fun injectAdScript(view: WebView) {
        if (AdBlocker.enabled) view.evaluateJavascript(AdBlocker.SCRIPT, null)
    }

    private fun setAdBlock(on: Boolean) {
        AdBlocker.enabled = on
        prefs.edit().putBoolean(KEY_ADBLOCK, on).apply()
        tabs.forEach { tab ->
            if (on) installAdScript(tab.webView) else adScriptHandlers.remove(tab.webView)?.remove()
        }
        current?.webView?.reload()
    }

    private fun createTab(url: String?, select: Boolean = true, parent: Tab? = null): Tab {
        val wv = createWebView()
        wv.visibility = View.GONE
        webContainer.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val tab = Tab(wv, parent)
        tabs.add(tab)
        if (select) selectTab(tab)
        if (url != null) {
            if (isHomeUrl(url)) wv.settings.javaScriptEnabled = true
            wv.loadUrl(url)
        }
        updateTabCount()
        return tab
    }

    private fun selectTab(tab: Tab) {
        if (current === tab) {
            refreshUi()
            return
        }
        current?.let {
            captureThumbnail(it)
            it.webView.visibility = View.GONE
            it.webView.onPause()
        }
        current = tab
        tab.webView.visibility = View.VISIBLE
        tab.webView.onResume()
        tab.pendingUrl?.let {
            tab.pendingUrl = null
            tab.webView.loadUrl(it)
        }
        tab.webView.requestFocus()
        refreshUi()
    }

    private fun closeTab(tab: Tab) {
        val index = tabs.indexOf(tab)
        if (index < 0) return
        val wasCurrent = current === tab
        tabs.removeAt(index)
        webContainer.removeView(tab.webView)
        adScriptHandlers.remove(tab.webView)
        tab.webView.stopLoading()
        tab.webView.destroy()

        if (tabs.isEmpty()) {
            current = null
            createTab(homeUrl())
        } else if (wasCurrent) {
            current = null
            val next = tab.parent?.takeIf { it in tabs } ?: tabs[minOf(index, tabs.size - 1)]
            selectTab(next)
        }
        updateTabCount()
    }

    private fun newTab() {
        createTab(homeUrl())
        urlBar.setText("")
        urlBar.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
    }

    /** Saves a picture of the top of the tab's page. Only works while the tab is on screen. */
    private fun captureThumbnail(tab: Tab) {
        val wv = tab.webView
        if (wv.width <= 0 || wv.height <= 0) return
        val bitmap = Bitmap.createBitmap(THUMB_SIZE, THUMB_SIZE, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val scale = THUMB_SIZE.toFloat() / wv.width
        canvas.scale(scale, scale)
        canvas.translate(-wv.scrollX.toFloat(), -wv.scrollY.toFloat())
        wv.draw(canvas)
        tab.thumbnail = bitmap
    }

    /** Full-screen grid of page previews, two per row (four in landscape). */
    private fun showTabs() {
        urlBar.clearFocus()
        current?.let { captureThumbnail(it) }

        val dialog = Dialog(this, R.style.Theme_Hunter_TabSwitcher)
        dialog.setContentView(R.layout.tab_switcher)
        val grid = dialog.findViewById<GridLayout>(R.id.tabList)

        val metrics = resources.displayMetrics
        val columns = if (metrics.widthPixels > metrics.heightPixels) 4 else 2
        val margin = (8 * metrics.density).toInt()
        val padding = (12 * metrics.density).toInt()
        val cardSize = (metrics.widthPixels - 2 * padding) / columns - 2 * margin
        grid.columnCount = columns

        fun render() {
            grid.removeAllViews()
            tabs.toList().forEach { tab ->
                val card = layoutInflater.inflate(R.layout.item_tab, grid, false)
                val address = tab.webView.url ?: tab.pendingUrl.orEmpty()
                card.findViewById<TextView>(R.id.tabTitle).text = tab.title.ifBlank {
                    Uri.parse(address).host ?: getString(R.string.blank_tab)
                }
                card.findViewById<ImageView>(R.id.tabThumb).setImageBitmap(tab.thumbnail)
                card.findViewById<ImageView>(R.id.tabIcon).apply {
                    val favicon = tab.favicon
                    if (favicon != null) setImageBitmap(favicon)
                    else setImageResource(R.drawable.ic_globe)
                }
                if (tab === current) {
                    card.foreground =
                        ContextCompat.getDrawable(this, R.drawable.fg_tab_card_selected)
                }
                card.clipToOutline = true
                card.contentDescription = address
                card.setOnClickListener {
                    dialog.dismiss()
                    selectTab(tab)
                }
                card.findViewById<View>(R.id.tabClose).setOnClickListener {
                    closeTab(tab)
                    render()
                }
                grid.addView(card, GridLayout.LayoutParams().apply {
                    width = cardSize
                    height = cardSize
                    setMargins(margin, margin, margin, margin)
                })
            }
        }
        render()

        dialog.findViewById<View>(R.id.btnNewTab).setOnClickListener {
            dialog.dismiss()
            newTab()
        }
        dialog.show()
    }

    private fun updateTabCount() {
        tabCount.text = tabs.size.toString()
    }

    /** Syncs address bar, buttons and progress with the tab that is now on screen. */
    private fun refreshUi() {
        val wv = current?.webView ?: return
        urlBar.clearFocus()
        showUrl(wv.url ?: current?.pendingUrl)
        val loading = wv.progress in 1..99
        setLoading(loading)
        progress.progress = wv.progress
        progress.visibility = if (loading) View.VISIBLE else View.GONE
        swipe.isRefreshing = false
        updateTabCount()
    }

    // ---------------------------------------------------------- Desktop mode

    private fun applyDesktopMode(enabled: Boolean, reload: Boolean) {
        desktopMode = enabled
        tabs.forEach {
            it.webView.settings.userAgentString = if (enabled) DESKTOP_UA else mobileUserAgent
        }
        if (reload) current?.webView?.reload()
    }

    /**
     * Changing the user agent is not enough: most mobile-friendly pages still ask for a
     * phone-width layout through their viewport meta tag. In desktop mode we replace it.
     */
    private fun applyDesktopViewport(view: WebView) {
        if (!desktopMode || isHomeUrl(view.url)) return
        view.evaluateJavascript(
            "(function(){var m=document.querySelector('meta[name=viewport]');" +
                "if(!m){m=document.createElement('meta');m.name='viewport';" +
                "(document.head||document.documentElement).appendChild(m);}" +
                "m.setAttribute('content','width=$DESKTOP_VIEWPORT_WIDTH');})();",
            null
        )
    }

    // ------------------------------------------------------- External links

    /** Opens tel:, mailto:, intent:, market: etc. in other apps. Returns true if handled. */
    private fun handleExternalScheme(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme in setOf("http", "https", "about", "javascript", "blob", "data")) return false

        var fallbackUrl: String? = null
        try {
            val intent = if (scheme == "intent") {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).also {
                    fallbackUrl = it.getStringExtra("browser_fallback_url")
                    it.addCategory(Intent.CATEGORY_BROWSABLE)
                    it.component = null
                    it.selector = null
                }
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            val fallback = fallbackUrl
            if (fallback != null && fallback.startsWith("http")) {
                webView.loadUrl(fallback)
            } else {
                toast(R.string.no_app)
            }
        } catch (e: Exception) {
            toast(R.string.no_app)
        }
        return true
    }

    // --------------------------------------------------------------- Controls

    private fun setupControls() {
        urlBar.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event != null &&
                event.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || isEnter) {
                openFromBar()
                true
            } else {
                false
            }
        }
        urlBar.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) hideKeyboard()
        }

        findViewById<ImageButton>(R.id.btnSearch).setOnClickListener { focusSearch() }
        findViewById<ImageButton>(R.id.btnHome).setOnClickListener { goHome(webView) }
        btnReload.setOnClickListener {
            if (isLoading) webView.stopLoading() else webView.reload()
        }
        findViewById<View>(R.id.btnTabs).apply {
            setOnClickListener { showTabs() }
            setOnLongClickListener {
                newTab()
                true
            }
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettings() }

        swipe.setColorSchemeResources(R.color.accent)
        swipe.setProgressBackgroundColorSchemeResource(R.color.field)
        swipe.setOnRefreshListener { current?.webView?.reload() }
        // Only allow pull-to-refresh when the page is scrolled to the very top.
        swipe.setOnChildScrollUpCallback { _, _ -> (current?.webView?.scrollY ?: 0) > 0 }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val tab = current
                when {
                    customView != null -> hideCustomView()
                    urlBar.hasFocus() -> urlBar.clearFocus()
                    tab != null && tab.webView.canGoBack() -> tab.webView.goBack()
                    // A tab opened from another page closes and returns to that page.
                    tab != null && tab.parent != null -> closeTab(tab)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun openFromBar() {
        val input = urlBar.text.toString().trim()
        if (input.isEmpty()) return
        webView.loadUrl(toUrl(input))
        urlBar.clearFocus()
        webView.requestFocus()
    }

    /** Full URLs open directly, things like "example.com" get https://, everything else is searched. */
    private fun toUrl(input: String): String {
        val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(input)
        if (hasScheme) return input
        val looksLikeHost = !input.contains(' ') &&
            (input.contains('.') || input.startsWith("localhost"))
        return if (looksLikeHost) {
            "https://$input"
        } else {
            Prefs.searchUrl(this) + URLEncoder.encode(input, "UTF-8")
        }
    }

    private fun showUrl(url: String?) {
        if (urlBar.hasFocus()) return
        // The start page shows an empty address bar (hint text) instead of its internal URL.
        urlBar.setText(if (url == null || url.startsWith("data:") || isHomeUrl(url)) "" else url)
    }

    private fun setLoading(loading: Boolean) {
        isLoading = loading
        btnReload.setImageResource(if (loading) R.drawable.ic_close else R.drawable.ic_refresh)
    }

    /** Search button: jumps to the address bar with everything selected and opens the keyboard. */
    private fun focusSearch() {
        urlBar.requestFocus()
        urlBar.selectAll()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(urlBar, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun shareCurrentPage() {
        val url = webView.url ?: return
        if (isHomeUrl(url)) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        startActivity(Intent.createChooser(send, getString(R.string.share_via)))
    }

    private fun hideCustomView() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        WindowInsetsControllerCompat(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(urlBar.windowToken, 0)
    }

    // -------------------------------------------------------------- Downloads

    private fun enqueueDownload(p: PendingDownload) {
        try {
            val fileName = URLUtil.guessFileName(p.url, p.contentDisposition, p.mimeType)
            val request = DownloadManager.Request(Uri.parse(p.url)).apply {
                p.mimeType?.let { setMimeType(it) }
                p.userAgent?.let { addRequestHeader("User-Agent", it) }
                CookieManager.getInstance().getCookie(p.url)?.let { addRequestHeader("Cookie", it) }
                setTitle(fileName)
                setNotificationVisibility(
                    if (Prefs.get(this@MainActivity).getBoolean(Prefs.DOWNLOAD_NOTIFY, true)) {
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    } else {
                        DownloadManager.Request.VISIBILITY_HIDDEN
                    }
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            toast(R.string.download_started)
        } catch (e: Exception) {
            toast(R.string.download_failed)
        }
    }

    // --------------------------------------------------------------- Settings

    private fun showSettings() {
        val dialog = BottomSheetDialog(this)
        val sheet = layoutInflater.inflate(R.layout.sheet_settings, null)

        sheet.findViewById<MaterialSwitch>(R.id.swAdblock).apply {
            isChecked = AdBlocker.enabled
            setOnCheckedChangeListener { _, on -> setAdBlock(on) }
        }
        sheet.findViewById<MaterialSwitch>(R.id.swDesktop).apply {
            isChecked = desktopMode
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(KEY_DESKTOP, on).apply()
                applyDesktopMode(on, reload = true)
            }
        }
        sheet.findViewById<MaterialSwitch>(R.id.swAutoPip).apply {
            isChecked = prefs.getBoolean(KEY_AUTO_PIP, true)
            setOnCheckedChangeListener { _, on ->
                prefs.edit().putBoolean(KEY_AUTO_PIP, on).apply()
            }
        }
        sheet.findViewById<View>(R.id.rowHistory).setOnClickListener {
            dialog.dismiss()
            historyScreen.launch(Intent(this, HistoryActivity::class.java))
        }
        sheet.findViewById<View>(R.id.rowDownloads).setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        sheet.findViewById<View>(R.id.rowAllSettings).setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        sheet.findViewById<View>(R.id.rowForward).setOnClickListener {
            dialog.dismiss()
            if (webView.canGoForward()) webView.goForward()
        }
        sheet.findViewById<View>(R.id.rowPip).setOnClickListener {
            dialog.dismiss()
            enterPip()
        }
        sheet.findViewById<View>(R.id.rowAddHome).setOnClickListener {
            dialog.dismiss()
            addToHomeScreen()
        }
        sheet.findViewById<View>(R.id.rowShare).setOnClickListener {
            dialog.dismiss()
            shareCurrentPage()
        }
        sheet.findViewById<View>(R.id.rowClear).setOnClickListener {
            dialog.dismiss()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            webView.clearCache(true)
            toast(R.string.data_cleared)
        }

        dialog.setContentView(sheet)
        dialog.show()
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    // ---------------------------------------------------- Add to Home screen

    /** Puts a shortcut for the current page on the launcher's Home screen. */
    private fun addToHomeScreen() {
        val url = webView.url
        if (url == null || isHomeUrl(url) ||
            !(url.startsWith("http://") || url.startsWith("https://"))
        ) {
            toast(R.string.cannot_add_home)
            return
        }
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
            toast(R.string.pin_unsupported)
            return
        }
        val host = Uri.parse(url).host?.removePrefix("www.") ?: "Hunter"
        val label = (current?.title?.takeIf { it.isNotBlank() } ?: host).take(24)

        val pageFavicon = webView.favicon
        toast(R.string.preparing_shortcut)

        // Ask the page for its best logo (apple-touch-icon / icon link) and download it in
        // the background. Fallbacks: Google's favicon service, the page favicon, a letter icon.
        webView.evaluateJavascript(ICON_LINK_SCRIPT) { raw ->
            val pageIconUrl = parseJsString(raw)
            Thread {
                val logo = downloadSiteIcon(pageIconUrl, url) ?: pageFavicon
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val icon = if (logo != null) {
                        makeSiteIcon(logo)
                    } else {
                        makeLetterIcon(host.firstOrNull()?.uppercaseChar()?.toString() ?: "H")
                    }
                    pinShortcut(url, label, icon)
                }
            }.start()
        }
    }

    private fun pinShortcut(url: String, label: String, icon: IconCompat) {
        // Opens as a standalone app window: no address bar, no URL shown.
        val launch = Intent(this, WebAppActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(url)
            putExtra(WebAppActivity.EXTRA_TITLE, label)
        }
        val shortcut = ShortcutInfoCompat.Builder(this, "site_" + url.hashCode())
            .setShortLabel(label)
            .setLongLabel(label)
            .setIcon(icon)
            .setIntent(launch)
            .build()
        ShortcutManagerCompat.requestPinShortcut(this, shortcut, null)
    }

    /** evaluateJavascript returns a JSON value, e.g. "\"https://x.com/icon.png\"" or "null". */
    private fun parseJsString(raw: String?): String? {
        if (raw == null || raw == "null") return null
        return try {
            (JSONTokener(raw).nextValue() as? String)?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    /** Runs on a background thread. Returns the best logo found, or null. */
    private fun downloadSiteIcon(pageIconUrl: String?, pageUrl: String): Bitmap? {
        val candidates = listOfNotNull(
            pageIconUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") },
            "https://www.google.com/s2/favicons?sz=256&domain_url=" +
                URLEncoder.encode(pageUrl, "UTF-8")
        )
        var best: Bitmap? = null
        for (candidate in candidates) {
            val bitmap = downloadBitmap(candidate) ?: continue
            if (maxOf(bitmap.width, bitmap.height) >= 96) return bitmap
            if (best == null || bitmap.width > best.width) best = bitmap
        }
        return best
    }

    private fun downloadBitmap(address: String): Bitmap? = try {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 6000
        connection.readTimeout = 6000
        connection.setRequestProperty("User-Agent", mobileUserAgent.ifEmpty { "Mozilla/5.0" })
        connection.inputStream.use { input -> BitmapFactory.decodeStream(input) }
    } catch (e: Exception) {
        null
    }

    /**
     * Puts the site's logo in the middle of an adaptive icon. Logos with a solid background
     * keep that colour around them, transparent logos get a light or dark background so they
     * stay visible.
     */
    private fun makeSiteIcon(src: Bitmap): IconCompat {
        val size = 432 // 108dp at 4x, the adaptive icon canvas
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val corner = src.getPixel(0, 0)
        val opaque = Color.alpha(corner) == 255
        canvas.drawColor(
            when {
                opaque -> corner
                isMostlyLight(src) -> Color.parseColor("#202020")
                else -> Color.WHITE
            }
        )
        val target = size * (if (opaque) 0.64f else 0.56f)
        val scale = target / maxOf(src.width, src.height)
        val w = maxOf(1, (src.width * scale).toInt())
        val h = maxOf(1, (src.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        canvas.drawBitmap(scaled, (size - w) / 2f, (size - h) / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
        return IconCompat.createWithAdaptiveBitmap(out)
    }

    private fun isMostlyLight(src: Bitmap): Boolean {
        val small = Bitmap.createScaledBitmap(src, 16, 16, true)
        var sum = 0.0
        var count = 0
        for (x in 0 until 16) {
            for (y in 0 until 16) {
                val p = small.getPixel(x, y)
                if (Color.alpha(p) > 128) {
                    sum += 0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)
                    count++
                }
            }
        }
        return count > 0 && sum / count > 190
    }

    /** Simple icon: the site's first letter on an orange background. */
    private fun makeLetterIcon(letter: String): IconCompat {
        val size = 432 // 108dp at 4x, the adaptive icon canvas
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ContextCompat.getColor(this, R.color.accent))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = size * 0.36f
            typeface = Typeface.DEFAULT_BOLD
        }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter, size / 2f, y, paint)
        return IconCompat.createWithAdaptiveBitmap(bitmap)
    }

    // ------------------------------------------------------ Picture-in-Picture

    private fun enterPip() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            toast(R.string.pip_unsupported)
            return
        }
        try {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        } catch (e: Exception) {
            toast(R.string.pip_unsupported)
        }
    }

    /** Pressing Home while a video is fullscreen shrinks it into a floating window. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (customView != null && prefs.getBoolean(KEY_AUTO_PIP, true)) enterPip()
    }

    @Deprecated("Deprecated in Java")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        topBar.visibility = visibility
        bottomBar.visibility = visibility
    }

    private fun toast(resId: Int) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()
    }
}

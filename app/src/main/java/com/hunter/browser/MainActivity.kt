package com.hunter.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.ValueCallback
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.util.Rational
import android.webkit.WebStorage
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.materialswitch.MaterialSwitch
import java.net.URLEncoder

/**
 * Hunter: a small WebView based browser.
 *
 * Change HOME_URL / SEARCH_URL below to change the start page or the search engine.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val HOME_URL = "https://www.google.com"
        private const val SEARCH_URL = "https://www.google.com/search?q="

        private const val PREFS = "hunter_prefs"
        private const val KEY_ADBLOCK = "adblock"
        private const val KEY_DESKTOP = "desktop_site"
        private const val KEY_AUTO_PIP = "auto_pip"

        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0.0.0 Safari/537.36"
    }

    private data class PendingDownload(
        val url: String,
        val userAgent: String?,
        val contentDisposition: String?,
        val mimeType: String?
    )

    private lateinit var webView: WebView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var btnBack: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var btnReload: ImageButton
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var topBar: View
    private lateinit var bottomBar: View

    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private var mobileUserAgent = ""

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        swipe = findViewById(R.id.swipe)
        btnBack = findViewById(R.id.btnBack)
        btnForward = findViewById(R.id.btnForward)
        btnReload = findViewById(R.id.btnReload)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        topBar = findViewById(R.id.topBar)
        bottomBar = findViewById(R.id.bottomBar)
        AdBlocker.enabled = prefs.getBoolean(KEY_ADBLOCK, true)

        setupWebView()
        setupControls()
        setupBackHandler()

        val restored = savedInstanceState?.let { webView.restoreState(it) }
        if (restored == null && !loadFromIntent(intent)) {
            webView.loadUrl(HOME_URL)
        }
        updateNav()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadFromIntent(intent)
    }

    private fun loadFromIntent(intent: Intent?): Boolean {
        val data = intent?.data
        if (intent?.action == Intent.ACTION_VIEW && data != null) {
            webView.loadUrl(data.toString())
            return true
        }
        return false
    }

    // ---------------------------------------------------------------- WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            allowFileAccess = false
            allowContentAccess = false
            // Look like a normal mobile browser instead of an embedded WebView.
            userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
        }

        mobileUserAgent = webView.settings.userAgentString
        applyDesktopMode(prefs.getBoolean(KEY_DESKTOP, false), reload = false)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = handleExternalScheme(request.url)

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? =
                if (AdBlocker.shouldBlock(request)) AdBlocker.emptyResponse()
                else super.shouldInterceptRequest(view, request)

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                setLoading(true)
                showUrl(url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                setLoading(false)
                swipe.isRefreshing = false
                showUrl(url)
                updateNav()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                showUrl(url)
                updateNav()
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
                    <h2>Page could not be loaded</h2>
                    <p>${TextUtils.htmlEncode(error.description.toString())}</p>
                    <p>${TextUtils.htmlEncode(failing)}</p>
                    <p>Pull down or tap reload to try again.</p>
                    </body></html>
                """.trimIndent()
                view.loadDataWithBaseURL(failing, html, "text/html", "UTF-8", failing)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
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

        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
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
        })
    }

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

        btnBack.setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        btnForward.setOnClickListener { if (webView.canGoForward()) webView.goForward() }
        findViewById<ImageButton>(R.id.btnHome).setOnClickListener { webView.loadUrl(HOME_URL) }
        btnReload.setOnClickListener {
            if (isLoading) webView.stopLoading() else webView.reload()
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettings() }

        swipe.setColorSchemeResources(R.color.accent)
        swipe.setProgressBackgroundColorSchemeResource(R.color.field)
        swipe.setOnRefreshListener { webView.reload() }
        // Only allow pull-to-refresh when the page is scrolled to the very top.
        swipe.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    urlBar.hasFocus() -> urlBar.clearFocus()
                    webView.canGoBack() -> webView.goBack()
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

    /** Full URLs open directly, things like "example.com" get https://, everything else is a Google search. */
    private fun toUrl(input: String): String {
        val hasScheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(input)
        if (hasScheme) return input
        val looksLikeHost = !input.contains(' ') &&
            (input.contains('.') || input.startsWith("localhost"))
        return if (looksLikeHost) {
            "https://$input"
        } else {
            SEARCH_URL + URLEncoder.encode(input, "UTF-8")
        }
    }

    private fun showUrl(url: String?) {
        if (urlBar.hasFocus()) return
        urlBar.setText(if (url == null || url.startsWith("data:")) "" else url)
    }

    private fun setLoading(loading: Boolean) {
        isLoading = loading
        btnReload.setImageResource(if (loading) R.drawable.ic_close else R.drawable.ic_refresh)
    }

    private fun updateNav() {
        btnBack.isEnabled = webView.canGoBack()
        btnBack.alpha = if (webView.canGoBack()) 1f else 0.35f
        btnForward.isEnabled = webView.canGoForward()
        btnForward.alpha = if (webView.canGoForward()) 1f else 0.35f
    }

    private fun shareCurrentPage() {
        val url = webView.url ?: return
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
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            toast(R.string.download_started)
        } catch (e: Exception) {
            toast(R.string.download_failed)
        }
    }

    // -------------------------------------------------------------- Lifecycle

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onPause() {
        // Keep the page (and its video) running while in Picture-in-Picture.
        if (!isInPictureInPictureMode) webView.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    // --------------------------------------------------------------- Settings

    private fun showSettings() {
        val dialog = BottomSheetDialog(this)
        val sheet = layoutInflater.inflate(R.layout.sheet_settings, null)

        sheet.findViewById<MaterialSwitch>(R.id.swAdblock).apply {
            isChecked = AdBlocker.enabled
            setOnCheckedChangeListener { _, on ->
                AdBlocker.enabled = on
                prefs.edit().putBoolean(KEY_ADBLOCK, on).apply()
            }
        }
        sheet.findViewById<MaterialSwitch>(R.id.swDesktop).apply {
            isChecked = prefs.getBoolean(KEY_DESKTOP, false)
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
        sheet.findViewById<View>(R.id.rowPip).setOnClickListener {
            dialog.dismiss()
            enterPip()
        }
        sheet.findViewById<View>(R.id.rowShare).setOnClickListener {
            dialog.dismiss()
            shareCurrentPage()
        }
        sheet.findViewById<View>(R.id.rowClear).setOnClickListener {
            dialog.dismiss()
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            webView.clearCache(true)
            toast(R.string.data_cleared)
        }

        dialog.setContentView(sheet)
        dialog.show()
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    private fun applyDesktopMode(enabled: Boolean, reload: Boolean) {
        webView.settings.userAgentString = if (enabled) DESKTOP_UA else mobileUserAgent
        if (reload) webView.reload()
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

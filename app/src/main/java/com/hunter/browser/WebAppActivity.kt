package com.hunter.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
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
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * A site opened from a Home screen shortcut. It looks like a normal app: no address bar,
 * no buttons, no URL anywhere. Each shortcut gets its own entry in the recent apps list.
 *
 * Pull down to reload, press Back to go back (and to leave the app at the first page).
 */
class WebAppActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TITLE = "app_title"
    }

    private lateinit var webView: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var fullscreenContainer: FrameLayout

    private var customView: View? = null
    private val permissions = WebPermissions(this)
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: Array<String?>? = null // url, userAgent, contentDisposition, mimeType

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

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_webapp)

        val startUrl = intent?.data?.toString()
        if (startUrl == null) {
            finish()
            return
        }

        // Name shown in the recent apps list.
        intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let { label ->
            title = label
            @Suppress("DEPRECATION")
            setTaskDescription(ActivityManager.TaskDescription(label))
        }

        val prefs = getSharedPreferences(Prefs.NAME, MODE_PRIVATE)
        AdBlocker.enabled = prefs.getBoolean(Prefs.ADBLOCK, true)

        webView = findViewById(R.id.webView)
        swipe = findViewById(R.id.swipe)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)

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
            userAgentString = userAgentString.replace("; wv", "").replace("Version/4.0 ", "")
        }
        Prefs.applyTo(webView)

        if (AdBlocker.enabled &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            try {
                WebViewCompat.addDocumentStartJavaScript(webView, AdBlocker.SCRIPT, setOf("*"))
            } catch (e: Exception) {
                // Falls back to the injection after the page has loaded.
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                if (AdBlocker.isAdPage(request.url)) {
                    AdBlocker.blocked.incrementAndGet()
                    toast(R.string.popup_blocked)
                    return true
                }
                if (needsAppPrompt(request)) {
                    confirmOpenApp { handleExternalScheme(request.url) }
                    return true
                }
                return handleExternalScheme(request.url)
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? =
                if (AdBlocker.shouldBlock(request)) AdBlocker.emptyResponse()
                else super.shouldInterceptRequest(view, request)

            override fun onPageCommitVisible(view: WebView, url: String) {
                injectAdScript(view)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                injectAdScript(view)
                swipe.isRefreshing = false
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
                      p{color:#8A8F9C}
                    </style></head><body>
                    <h2>Page could not be loaded</h2>
                    <p>${TextUtils.htmlEncode(error.description.toString())}</p>
                    <p>Pull down to try again.</p>
                    </body></html>
                """.trimIndent()
                view.loadDataWithBaseURL(failing, html, "text/html", "UTF-8", failing)
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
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

        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                toast(R.string.download_blob)
                return@DownloadListener
            }
            val pending = arrayOf<String?>(url, userAgent, contentDisposition, mimeType)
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

        swipe.setColorSchemeResources(R.color.accent)
        swipe.setProgressBackgroundColorSchemeResource(R.color.field)
        swipe.setOnRefreshListener { webView.reload() }
        // Only allow pull-to-refresh when the page is scrolled to the very top.
        swipe.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> hideCustomView()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        val restored = savedInstanceState?.let { webView.restoreState(it) }
        if (restored == null) webView.loadUrl(startUrl)
    }

    /** Fallback for old WebViews that cannot run the script before the page starts. */
    private fun injectAdScript(view: WebView) {
        if (AdBlocker.enabled) view.evaluateJavascript(AdBlocker.SCRIPT, null)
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

    /** pending = [url, userAgent, contentDisposition, mimeType] */
    private fun enqueueDownload(pending: Array<String?>) {
        try {
            val url = pending[0] ?: return
            val fileName = URLUtil.guessFileName(url, pending[2], pending[3])
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                pending[3]?.let { setMimeType(it) }
                pending[1]?.let { addRequestHeader("User-Agent", it) }
                CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                setTitle(fileName)
                setNotificationVisibility(
                    if (Prefs.get(this@WebAppActivity).getBoolean(Prefs.DOWNLOAD_NOTIFY, true)) {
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::webView.isInitialized) webView.saveState(outState)
    }

    override fun onPause() {
        if (::webView.isInitialized) {
            webView.onPause()
            CookieManager.getInstance().flush()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.onResume()
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        if (::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun toast(resId: Int) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()
    }
}

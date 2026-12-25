package com.galaxyrio.gracelauncher.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.galaxyrio.gracelauncher.R
import org.json.JSONObject
import kotlin.math.abs

private const val FeedDiscoverUrl = "https://www.google.com"
private const val FeedWebTag = "GraceFeed"
private const val FeedSignInUrl = "https://accounts.google.com/ServiceLogin?continue=https://www.google.com"
private const val DiscoverCheckDelayMillis = 3_000L

/** Clears the cookies used by the built-in web feed. Safe to call from settings too. */
internal fun clearFeedWebSignIn() {
    val cookies = CookieManager.getInstance()
    cookies.removeAllCookies(null)
    cookies.flush()
}

/**
 * True when [dx]/[dy] (screen pixels from the touch down) form a horizontal swipe
 * toward the HOME page: leftwards in LTR because the feed is left of HOME, and the
 * mirrored direction in RTL.
 */
internal fun isFeedSwipeTowardHome(dx: Float, dy: Float, rtl: Boolean, slop: Float): Boolean {
    val towardHome = if (rtl) dx else -dx
    return towardHome >= slop && towardHome > abs(dy) * 1.2f
}

/**
 * WebView that hands back horizontal drags toward HOME instead of swallowing them.
 * The launcher pager cannot see touches that land inside the embedded WebView.
 */
private class SwipeHomeWebView(context: Context) : WebView(context) {
    var onSwipeToHome: (() -> Unit)? = null
    private val swipeSlop = ViewConfiguration.get(context).scaledPagingTouchSlop.toFloat()
    private val rtl get() = layoutDirection == View.LAYOUT_DIRECTION_RTL
    private var tracking = false
    private var intercepting = false
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                intercepting = false
                activePointerId = ev.getPointerId(0)
                downX = ev.getX(0)
                downY = ev.getY(0)
            }
            MotionEvent.ACTION_MOVE -> if (tracking && !intercepting) {
                val index = ev.findPointerIndex(activePointerId)
                if (index < 0) {
                    tracking = false
                } else {
                    val dx = ev.getX(index) - downX
                    val dy = ev.getY(index) - downY
                    if (isFeedSwipeTowardHome(dx, dy, rtl, swipeSlop)) {
                        intercepting = true
                        return true
                    }
                    // A deliberate drag in another direction belongs to the WebView.
                    if (abs(dx) > swipeSlop && abs(dx) > abs(dy) ||
                        abs(dy) > swipeSlop && abs(dy) > abs(dx)
                    ) tracking = false
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracking = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!intercepting) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_UP -> {
                val index = ev.findPointerIndex(activePointerId).let { if (it < 0) 0 else it }
                val dx = ev.getX(index) - downX
                val dy = ev.getY(index) - downY
                intercepting = false
                tracking = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (isFeedSwipeTowardHome(dx, dy, rtl, swipeSlop)) onSwipeToHome?.invoke()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                intercepting = false
                tracking = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
                return true
            }
        }
        return true
    }
}

/**
 * The built-in companion for devices where the Google app refuses third-party launchers.
 * It renders Google's mobile web Discover in a WebView; the user signs in once inside it.
 */
@Composable
internal fun FeedWebView(
    darkTheme: Boolean,
    reloadRequest: Int,
    modifier: Modifier = Modifier,
    /** Invoked when the user swipes the web page toward HOME. */
    onSwipeToHome: () -> Unit = {},
) {
    val context = LocalContext.current
    val loadMoreLabel = stringResource(R.string.feed_load_more)
    var refreshing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var sessionChecked by remember { mutableStateOf(false) }
    var hasSession by remember { mutableStateOf(false) }
    val swipeHomeState = rememberUpdatedState(onSwipeToHome)
    val controller = remember(context, darkTheme, loadMoreLabel) {
        FeedWebController(
            context = context,
            darkTheme = darkTheme,
            loadMoreLabel = loadMoreLabel,
            onLoadingChanged = { value ->
                loading = value
                if (value) refreshing = true
            },
            onLoadFinished = { success, session ->
                loading = false
                refreshing = false
                failed = !success
                sessionChecked = true
                hasSession = session
            },
            onSwipeToHome = { swipeHomeState.value() },
        )
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.webView.onResume()
                Lifecycle.Event.ON_PAUSE -> controller.webView.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            controller.destroy()
        }
    }
    LaunchedEffect(controller) { controller.loadFeed() }
    var handledReloadRequest by remember(controller) { mutableIntStateOf(reloadRequest) }
    LaunchedEffect(reloadRequest, controller) {
        if (reloadRequest > handledReloadRequest) {
            handledReloadRequest = reloadRequest
            refreshing = controller.reloadOrLoad(onlyFeed = true)
        }
    }
    Box(modifier.fillMaxSize().testTag("feed_web")) {
        AndroidView(
            factory = { factoryContext ->
                SwipeRefreshLayout(factoryContext).apply {
                    isEnabled = true
                    setColorSchemeColors(if (darkTheme) Color.parseColor("#E8EAED") else Color.parseColor("#202124"))
                    setProgressBackgroundColorSchemeColor(if (darkTheme) Color.parseColor("#303134") else Color.WHITE)
                    setOnRefreshListener {
                        refreshing = true
                        controller.reloadOrLoad()
                    }
                    setOnChildScrollUpCallback { _, _ -> controller.webView.scrollY > 0 }
                    addView(controller.webView, FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    ))
                }
            },
            update = { layout -> if (layout.isRefreshing != refreshing) layout.isRefreshing = refreshing },
            modifier = Modifier.fillMaxSize(),
        )
        if (sessionChecked && !hasSession) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp).testTag("feed_sign_in_banner"),
            ) {
                Button(onClick = { controller.signIn() }, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(stringResource(R.string.feed_sign_in))
                }
            }
        }
        if (failed) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
                modifier = Modifier.align(Alignment.Center).padding(24.dp).widthIn(max = 420.dp).testTag("feed_web_error"),
            ) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.feed_web_failed), style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = {
                            failed = false
                            refreshing = true
                            controller.reloadOrLoad()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.feed_retry)) }
                }
            }
        }
    }
}

private class FeedWebController(
    context: Context,
    private val darkTheme: Boolean,
    private val loadMoreLabel: String,
    private val onLoadingChanged: (Boolean) -> Unit,
    private val onLoadFinished: (success: Boolean, hasSession: Boolean) -> Unit,
    onSwipeToHome: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val discoverScript by lazy {
        runCatching { appContext.assets.open("feed_discover.js").bufferedReader().use { it.readText() } }
            .getOrDefault("")
    }
    private var destroyed = false
    private var mainFrameFailed = false
    private val discoverCheckRunnable = Runnable { checkDiscoverCards() }
    val webView: WebView = SwipeHomeWebView(context).also { it.onSwipeToHome = onSwipeToHome }

    init {
        configure()
    }

    fun reloadOrLoad(onlyFeed: Boolean = false): Boolean {
        if (destroyed) return false
        val current = webView.url
        if (onlyFeed && !current.isNullOrBlank() && !isFeedHomeUrl(current)) return false
        Log.d(FeedWebTag, "reloadOrLoad onlyFeed=$onlyFeed url=$current")
        if (current.isNullOrBlank()) loadFeed() else webView.reload()
        return true
    }

    fun signIn() {
        if (destroyed) return
        webView.removeCallbacks(discoverCheckRunnable)
        webView.loadUrl(FeedSignInUrl)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        webView.removeCallbacks(discoverCheckRunnable)
        CookieManager.getInstance().flush()
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(webView, true)
        webView.setBackgroundColor(if (darkTheme) Color.parseColor("#202124") else Color.WHITE)
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = mobileChromeUserAgent(appContext)
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress >= 80) injectForUrl(view, view.url)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url ?: return false
                val scheme = uri.scheme?.lowercase().orEmpty()
                if (!request.isForMainFrame) return false
                if (scheme != "http" && scheme != "https") return openExternal(uri)
                if (shouldKeepInWebView(uri)) return false
                return openExternal(unwrapGoogleRedirect(uri) ?: uri)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                mainFrameFailed = false
                view.removeCallbacks(discoverCheckRunnable)
                onLoadingChanged(true)
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                super.onPageCommitVisible(view, url)
                injectForUrl(view, url)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                CookieManager.getInstance().flush()
                injectForUrl(view, url)
                if (shouldInject(url)) {
                    view.removeCallbacks(discoverCheckRunnable)
                    view.postDelayed(discoverCheckRunnable, DiscoverCheckDelayMillis)
                }
                onLoadingChanged(false)
                onLoadFinished(!mainFrameFailed, hasGoogleSession())
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                super.onReceivedError(view, request, error)
                if (request.isForMainFrame) {
                    mainFrameFailed = true
                    onLoadingChanged(false)
                    onLoadFinished(false, hasGoogleSession())
                }
            }
        }
    }

    fun loadFeed() {
        if (destroyed) return
        Log.d(FeedWebTag, "loadFeed")
        onLoadingChanged(true)
        // gl=nz is the documented trigger that makes Google serve the Discover
        // homepage outside its usual regions; hl keeps the reader's language.
        val language = java.util.Locale.getDefault().language.takeIf { it.isNotBlank() } ?: "en"
        webView.loadUrl("$FeedDiscoverUrl/?gl=nz&hl=$language&cs=${if (darkTheme) 2 else 1}")
    }

    private fun injectForUrl(view: WebView, url: String?) {
        if (shouldInject(url)) injectScript(view, discoverScript)
    }

    private fun injectScript(view: WebView, script: String) {
        if (destroyed || script.isBlank()) return
        val prefix = "window.__graceFeedDark=${if (darkTheme) "true" else "false"};" +
            "window.__graceLoadMoreLabel=${JSONObject.quote(loadMoreLabel)};\n"
        view.evaluateJavascript(prefix + script, null)
    }

    /**
     * Some regions/accounts get the plain Search homepage from google.com instead of
     * Discover cards. Report that as a failed feed load; never substitute Google News.
     */
    private fun checkDiscoverCards() {
        if (destroyed || !shouldInject(webView.url)) return
        webView.evaluateJavascript("document.querySelectorAll('[data-tweed-card]').length.toString()") { result ->
            if (destroyed || !shouldInject(webView.url)) return@evaluateJavascript
            val count = result?.trim('"')?.toIntOrNull() ?: 0
            Log.d(FeedWebTag, "discoverCards=$count")
            if (count == 0) onLoadFinished(false, hasGoogleSession())
        }
    }

    private fun shouldInject(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty().lowercase()
        return isGoogleDomain(host) && (path.isEmpty() || path == "/" || path.startsWith("/webhp"))
    }

    private fun isFeedHomeUrl(url: String?): Boolean = shouldInject(url)

    private fun shouldKeepInWebView(uri: Uri): Boolean {
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty().lowercase()
        if (isAuthOrAccountHost(host)) return true
        if (!isGoogleDomain(host)) return false
        return path.isEmpty() || path == "/" || path.startsWith("/webhp") ||
            path.startsWith("/preferences") || path.startsWith("/settings") ||
            path.startsWith("/setprefs") || path.startsWith("/servicelogin")
    }

    private fun openExternal(uri: Uri): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { appContext.startActivity(intent) }.isSuccess
    }

    private fun unwrapGoogleRedirect(uri: Uri): Uri? {
        if (!isGoogleDomain(uri.host?.lowercase().orEmpty()) || uri.path?.lowercase() != "/url") return null
        val target = uri.getQueryParameter("q") ?: uri.getQueryParameter("url") ?: return null
        return runCatching { Uri.parse(target) }.getOrNull()
    }

    private fun hasGoogleSession(): Boolean {
        val cookies = CookieManager.getInstance().getCookie(FeedDiscoverUrl).orEmpty()
        return cookies.contains("SID=") || cookies.contains("__Secure-1PSID=") || cookies.contains("SAPISID=")
    }

    private fun isAuthOrAccountHost(host: String): Boolean =
        host == "accounts.google.com" || host.endsWith(".accounts.google.com") ||
            host == "myaccount.google.com" || host == "consent.google.com" ||
            host == "accounts.youtube.com" || host == "consent.youtube.com" ||
            host == "gds.google.com" || host == "oauth2.googleapis.com"

    private fun isGoogleDomain(host: String): Boolean =
        host == "google.com" || host == "m.google.com" || host == "www.google.com" ||
            host.matches(Regex("^(www\\.)?google\\.[a-z.]{2,6}$"))

    private fun mobileChromeUserAgent(context: Context): String {
        val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        val major = Regex("Chrome/(\\d+)").find(defaultUa)?.groupValues?.getOrNull(1) ?: "131"
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
    }
}

package com.galaxyrio.gracelauncher.ui.home

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.galaxyrio.gracelauncher.R
import com.galaxyrio.gracelauncher.platform.RedditClient
import com.galaxyrio.gracelauncher.platform.RedditSessionStore
import com.galaxyrio.gracelauncher.platform.RedditWeb
import com.galaxyrio.gracelauncher.platform.expireRedditWebCookies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Full-screen WebView where the user signs in to reddit.com itself (the
 * password only ever goes to Reddit). Polls the cookie jar for the session
 * cookie the login sets, then verifies it against /api/me.json before saving
 * it as the feed session. Adapted from Ilay for Reddit (MIT).
 */
@Composable
internal fun RedditLoginDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { RedditSessionStore.get(context) }
    val client = remember(store) { RedditClient(store) }
    val scope = rememberCoroutineScope()
    var ready by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    fun check() {
        if (done || signingIn) return
        val jar = CookieManager.getInstance()
        val header = jar.getCookie(RedditWeb.BASE) ?: return
        val hasSession = header.split(';').map { it.trim() }
            .any { it.startsWith("reddit_session=") && it.length > "reddit_session=".length }
        if (!hasSession) return
        signingIn = true
        failed = false
        scope.launch {
            try {
                store.saveCookie(header)
                val me = client.fetchMe()
                store.saveUsername(me.name)
                me.avatarUrl?.let { store.saveAvatar(it) }
                done = true
                onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The captured session did not verify: drop it and re-open the
                // login page clean so the user can try signing in again.
                store.clear()
                expireRedditWebCookies()
                signingIn = false
                failed = true
                webView?.reload()
            }
        }
    }

    LaunchedEffect(Unit) {
        val jar = CookieManager.getInstance()
        jar.setAcceptCookie(true)
        suspendCancellableCoroutine { cont ->
            jar.setCookie(RedditWeb.BASE, RedditWeb.COOKIE_CONSENT) { cont.resume(Unit) }
        }
        ready = true
    }

    // The session cookie can appear without a page load finishing (XHR login).
    LaunchedEffect(ready) {
        while (ready && !done) {
            check()
            delay(700)
        }
    }

    // Edge-to-edge like the post popup: the page fills behind the gesture bar.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize().testTag("reddit_login"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("reddit_login_close")) {
                        Text("✕", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        stringResource(R.string.feed_reddit_login_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                if (failed) {
                    Text(
                        stringResource(R.string.feed_reddit_login_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("reddit_login_failed"),
                    )
                }
                Box(Modifier.fillMaxSize()) {
                    if (ready) {
                        key(page) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { factoryContext ->
                                    @SuppressLint("SetJavaScriptEnabled")
                                    WebView(factoryContext).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.userAgentString = RedditWeb.USER_AGENT
                                        CookieManager.getInstance().setAcceptCookie(true)
                                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                        webViewClient = object : WebViewClient() {
                                            override fun onPageFinished(view: WebView?, url: String?) = check()

                                            // A dead renderer must not take the launcher down with it.
                                            override fun onRenderProcessGone(
                                                view: WebView,
                                                detail: RenderProcessGoneDetail,
                                            ): Boolean {
                                                webView = null
                                                page++
                                                return true
                                            }
                                        }
                                        webView = this
                                        loadUrl(RedditWeb.LOGIN_URL)
                                    }
                                },
                                onRelease = {
                                    webView = null
                                    it.destroy()
                                },
                            )
                        }
                    }
                    if (!ready || signingIn) {
                        CircularProgressIndicator(Modifier.align(Alignment.Center).testTag("reddit_login_loading"))
                    }
                }
            }
        }
    }
}

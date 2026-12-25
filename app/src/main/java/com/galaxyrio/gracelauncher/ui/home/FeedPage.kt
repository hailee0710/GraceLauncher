package com.galaxyrio.gracelauncher.ui.home

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.galaxyrio.gracelauncher.R
import com.galaxyrio.gracelauncher.data.FeedBackground
import com.galaxyrio.gracelauncher.data.FeedSource
import com.galaxyrio.gracelauncher.platform.FeedConnectionState
import com.galaxyrio.gracelauncher.platform.FeedOverlayClient
import com.galaxyrio.gracelauncher.platform.FeedOverlayState

/**
 * Built-in web feed is used when the user picked it, when automatic mode has already
 * given up on the native provider, or when no native provider can attach. A connected
 * provider that never reports the attached bit is handled by the caller after a grace
 * period and then latched through [autoFallback].
 */
internal fun useWebFeed(source: FeedSource, state: FeedOverlayState, autoFallback: Boolean): Boolean = when (source) {
    FeedSource.Web -> true
    FeedSource.GoogleApp, FeedSource.Reddit -> false
    FeedSource.Automatic -> autoFallback || state.connection == FeedConnectionState.NoProvider ||
        state.connection == FeedConnectionState.Failed || state.connection == FeedConnectionState.Incompatible
}

/**
 * Binds the feed provider for as long as the feed page can be reached, and follows the
 * launcher lifecycle so the provider pauses with us. [visible] closes the panel whenever
 * another surface (settings, search, app list) takes over.
 */
@Composable
internal fun rememberFeedOverlay(enabled: Boolean, providerPackage: String?, visible: Boolean): FeedOverlayClient {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val client = remember(context) { FeedOverlayClient(context) }
    DisposableEffect(enabled, providerPackage, activity) {
        if (enabled && activity != null) client.connect(activity, providerPackage) else client.disconnect()
        onDispose { client.disconnect() }
    }
    DisposableEffect(lifecycle, client) {
        fun update() {
            client.setActivityState(when {
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> 3
                lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) -> 1
                else -> 0
            })
        }
        val observer = LifecycleEventObserver { _, _ -> update() }
        lifecycle.addObserver(observer)
        update()
        onDispose {
            lifecycle.removeObserver(observer)
            client.setActivityState(0)
        }
    }
    LaunchedEffect(visible, client) { if (!visible) client.close() }
    return client
}

/**
 * Always gives the feed page visible content. A working native provider draws its own
 * opaque overlay window above this card; the built-in web feed replaces the card entirely.
 */
@Composable
internal fun FeedPage(
    source: FeedSource,
    state: FeedOverlayState,
    autoFallback: Boolean,
    darkTheme: Boolean,
    reloadRequest: Int,
    /** Explicit refresh action; ignored by the web feed, which reloads on any request. */
    refreshRequest: Int = 0,
    onOpenGoogle: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    background: FeedBackground = FeedBackground.Theme,
    backgroundOpacityPercent: Int = 85,
    /** False while another page/overlay covers the feed; stops inline video. */
    active: Boolean = true,
    /** Bumped by the Grace button's Back-to-top action (native feed only). */
    backToTopRequest: Int = 0,
    redditSort: com.galaxyrio.gracelauncher.data.RedditSort = com.galaxyrio.gracelauncher.data.RedditSort.Best,
    onRedditSortChange: (com.galaxyrio.gracelauncher.data.RedditSort) -> Unit = {},
    redditReadMode: com.galaxyrio.gracelauncher.data.RedditReadMode = com.galaxyrio.gracelauncher.data.RedditReadMode.Show,
    redditHeaderTextScale: Float = 1.25f,
    /** Selected Reddit post lives above the pager so HOME can dismiss it synchronously. */
    redditSelectedPost: com.galaxyrio.gracelauncher.platform.RedditPost? = null,
    onRedditSelectedPostChange: (com.galaxyrio.gracelauncher.platform.RedditPost?) -> Unit = {},
    /** Swipe on the feed page toward HOME (used by the web feed WebView). */
    onSwipeHome: () -> Unit = {},
) {
    val backgroundColor = when (background) {
        FeedBackground.Theme -> null
        FeedBackground.Solid -> MaterialTheme.colorScheme.background
        FeedBackground.Translucent -> MaterialTheme.colorScheme.background
            .copy(alpha = (backgroundOpacityPercent.coerceIn(10, 100) / 100f))
    }
    Box(
        modifier.then(
            if (backgroundColor != null) Modifier.background(backgroundColor) else Modifier,
        ),
    ) {
    val contentModifier = Modifier.fillMaxSize()
    if (source == FeedSource.Reddit) {
        RedditFeedPage(
            reloadRequest = reloadRequest,
            modifier = contentModifier,
            active = active,
            backToTopRequest = backToTopRequest,
            sort = redditSort,
            onSortChange = onRedditSortChange,
            readMode = redditReadMode,
            headerTextScale = redditHeaderTextScale,
            forceReloadRequest = refreshRequest,
            selectedPost = redditSelectedPost,
            onSelectedPostChange = onRedditSelectedPostChange,
        )
        return@Box
    }
    if (useWebFeed(source, state, autoFallback)) {
        FeedWebView(darkTheme = darkTheme, reloadRequest = reloadRequest + refreshRequest,
            onSwipeToHome = onSwipeHome, modifier = contentModifier)
        return@Box
    }
    Column(contentModifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp, modifier = Modifier.widthIn(max = 420.dp).testTag("feed_page")) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.feed_title), style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(when (state.connection) {
                    FeedConnectionState.NoProvider -> R.string.feed_no_provider
                    FeedConnectionState.Incompatible -> R.string.feed_incompatible
                    FeedConnectionState.Failed -> R.string.feed_failed
                    FeedConnectionState.Connecting -> R.string.feed_connecting
                    FeedConnectionState.Connected -> R.string.feed_connected
                    else -> R.string.feed_description
                }), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onOpenGoogle, modifier = Modifier.fillMaxWidth().testTag("feed_open_google")) {
                    Text(stringResource(R.string.feed_open_google))
                }
                TextButton(onClick = onOpenSettings, modifier = Modifier.testTag("feed_open_settings")) {
                    Text(stringResource(R.string.feed_open_settings))
                }
            }
        }
    }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

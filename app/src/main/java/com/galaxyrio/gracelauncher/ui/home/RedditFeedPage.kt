package com.galaxyrio.gracelauncher.ui.home

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.galaxyrio.gracelauncher.R
import com.galaxyrio.gracelauncher.data.RedditReadMode
import com.galaxyrio.gracelauncher.data.RedditSort
import com.galaxyrio.gracelauncher.platform.RedditClient
import com.galaxyrio.gracelauncher.platform.RedditHttpException
import com.galaxyrio.gracelauncher.platform.RedditPost
import com.galaxyrio.gracelauncher.platform.RedditReadStore
import com.galaxyrio.gracelauncher.platform.RedditSessionExpiredException
import com.galaxyrio.gracelauncher.platform.RedditSessionStore
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.launch

/** Compact count for post scores/comments: 999, 1.2k, 3.4m. Negative scores keep their sign. */
internal fun formatRedditCount(value: Int): String {
    val absolute = kotlin.math.abs(value.toLong())
    val text = when {
        absolute < 1_000 -> absolute.toString()
        absolute < 1_000_000 -> trimDot((absolute / 1_000.0).let { String.format(Locale.US, "%.1f", it) }) + "k"
        else -> trimDot((absolute / 1_000_000.0).let { String.format(Locale.US, "%.1f", it) }) + "m"
    }
    return if (value < 0) "-$text" else text
}

private fun trimDot(text: String): String = text.removeSuffix(".0")

/**
 * Native Reddit frontpage: posts from the signed-in user's subreddits as feed
 * cards under a fixed header (account avatar + sort switch, kept below the
 * status bar). Entering the page, pulling down, switching sort, signing in
 * and signing out all reload it; scrolling near the end pages deeper.
 * [reloadRequest] increments once per entry into the feed page (see LauncherScreen).
 */
private const val REDDIT_FEED_KEEP_MS = 30 * 60_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RedditFeedPage(
    reloadRequest: Int,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    backToTopRequest: Int = 0,
    sort: RedditSort = RedditSort.Best,
    onSortChange: (RedditSort) -> Unit = {},
    readMode: RedditReadMode = RedditReadMode.Show,
    headerTextScale: Float = 1.25f,
    /** Bumped by the launcher's own refresh action: reload now, ignoring the keep time. */
    forceReloadRequest: Int = 0,
    /** Selected post gets a full-screen popup; owned by the launcher so HOME can dismiss it. */
    selectedPost: RedditPost? = null,
    onSelectedPostChange: (RedditPost?) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { RedditSessionStore.get(context) }
    val readStore = remember(context) { RedditReadStore.get(context) }
    val client = remember(store) { RedditClient(store) }
    val cookie by store.cookie.collectAsStateWithLifecycle()
    val avatarUrl by store.avatarUrl.collectAsStateWithLifecycle()
    val username by store.username.collectAsStateWithLifecycle()
    val readIds by readStore.readIds.collectAsStateWithLifecycle()

    var posts by remember { mutableStateOf(emptyList<RedditPost>()) }
    var after by remember { mutableStateOf<String?>(null) }
    var endReached by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var moreFailed by remember { mutableStateOf(false) }
    var catchUpStreak by remember { mutableIntStateOf(0) }
    var pulling by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var expired by remember { mutableStateOf(false) }
    var showLogin by remember { mutableStateOf(false) }
    var playingId by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    val visiblePosts = remember(posts, readIds, readMode) {
        if (readMode == RedditReadMode.Hide) posts.filter { it.id !in readIds } else posts
    }

    // Generation of the latest first-page load. Effect restarts (sort switch,
    // feedVisit settle bounce, pull) cancel the previous load mid-flight;
    // the cancelled load must neither publish its result nor stop the new
    // one — an early "already loading" return here used to strand the feed
    // on the spinner forever.
    var loadGeneration by remember { mutableIntStateOf(0) }
    // Ilay's "Keep feed for 30 min": returning to the feed paints the posts
    // already loaded instead of reloading every time; pull to refresh, the
    // refresh action, a sort switch or a new session replace them sooner.
    var lastLoadedAt by remember { mutableStateOf(0L) }
    var loadedSort by remember { mutableStateOf<RedditSort?>(null) }
    var loadedCookie by remember { mutableStateOf<String?>(null) }
    var handledRefresh by remember { mutableIntStateOf(0) }
    var handledForce by remember { mutableIntStateOf(0) }

    suspend fun loadFirst(showPull: Boolean) {
        val generation = ++loadGeneration
        loading = true
        // Any reload of content already on screen (pull, Grace button, sort
        // switch) shows the pull-to-refresh spinner; the first load uses the
        // centred one behind the empty state instead.
        if (posts.isNotEmpty() && showPull) pulling = true
        failed = false
        expired = false
        try {
            val listing = client.fetchListing(sort, after = null)
            if (generation != loadGeneration) return
            posts = listing.posts
            after = listing.after
            endReached = listing.after == null
            moreFailed = false
            catchUpStreak = 0
            lastLoadedAt = System.currentTimeMillis()
            loadedSort = sort
            loadedCookie = cookie
        } catch (e: RedditSessionExpiredException) {
            if (generation == loadGeneration) {
                posts = emptyList()
                after = null
                expired = true
                lastLoadedAt = 0
            }
        } catch (e: IOException) {
            if (generation == loadGeneration && posts.isEmpty()) failed = true
        } catch (e: RedditHttpException) {
            if (generation == loadGeneration && posts.isEmpty()) failed = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Never strand the feed on the loading spinner for an unexpected failure.
            android.util.Log.w("GraceReddit", "loadFirst failed: $e")
            if (generation == loadGeneration && posts.isEmpty()) failed = true
        } finally {
            if (generation == loadGeneration) {
                loading = false
                pulling = false
            }
        }
    }

    suspend fun loadMore() {
        val cursor = after ?: return
        if (loading || loadingMore || endReached) return
        loadingMore = true
        moreFailed = false
        try {
            val listing = client.fetchListing(sort, after = cursor)
            val known = posts.mapTo(HashSet()) { it.id }
            posts = posts + listing.posts.filter { known.add(it.id) }
            after = listing.after
            endReached = listing.after == null || listing.after == cursor
        } catch (e: RedditSessionExpiredException) {
            expired = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keep the posts already shown; the footer offers Retry, scrolling retries too.
            android.util.Log.w("GraceReddit", "loadMore failed: $e")
            moreFailed = true
        } finally {
            loadingMore = false
        }
    }

    LaunchedEffect(cookie, sort, reloadRequest, refreshTick, forceReloadRequest) {
        val forcedByPull = refreshTick > handledRefresh
        val forcedByCommand = forceReloadRequest > handledForce
        handledRefresh = refreshTick
        handledForce = forceReloadRequest
        if (cookie == null) {
            posts = emptyList()
            after = null
            endReached = false
            lastLoadedAt = 0
            loadedSort = sort
            loadedCookie = null
            return@LaunchedEffect
        }
        val switched = sort != loadedSort || cookie != loadedCookie
        val age = System.currentTimeMillis() - lastLoadedAt
        val kept = !forcedByPull && !forcedByCommand && !switched &&
            posts.isNotEmpty() && age in 0 until REDDIT_FEED_KEEP_MS
        if (kept) return@LaunchedEffect
        loadFirst(showPull = forcedByPull || forcedByCommand)
    }
    LaunchedEffect(cookie) {
        // Sessions saved before avatars were stored catch up in the background.
        if (cookie != null && avatarUrl == null) {
            runCatching { client.fetchMe() }.getOrNull()?.let { me ->
                if (username == null) store.saveUsername(me.name)
                me.avatarUrl?.let { store.saveAvatar(it) }
            }
        }
    }
    LaunchedEffect(sort) { listState.scrollToItem(0) }
    // Read live: the effect starts before the first page arrives, so the
    // captured visiblePosts would stay empty and paging would never trigger.
    val visibleCount by rememberUpdatedState(visiblePosts.size)
    LaunchedEffect(listState, sort) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .collect { last ->
                if (last >= 0 && visibleCount > 0 && last >= visibleCount - 4) loadMore()
            }
    }
    // A short first page (Reddit's app feed answers about 8 posts on New) or a
    // read-filtered list: keep fetching until the list has enough to scroll,
    // bounded so an all-read feed doesn't walk forever. Ilay's catch-up paging.
    LaunchedEffect(visiblePosts.size, after, loadingMore, loading, moreFailed, endReached) {
        if (visiblePosts.size < 10 && !endReached && after != null && !loading && !loadingMore &&
            !moreFailed && catchUpStreak < 5
        ) {
            catchUpStreak++
            loadMore()
        }
    }
    // A playing video stops as soon as its post leaves the viewport, the
    // pager settles away from the feed, or the detail popup covers the feed.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.key } }
            .collect { visible ->
                val pid = playingId
                if (pid != null && posts.isNotEmpty() && pid !in visible) playingId = null
            }
    }
    LaunchedEffect(active, selectedPost) {
        if (!active) {
            playingId = null
            if (selectedPost != null) onSelectedPostChange(null)
        }
    }
    LaunchedEffect(selectedPost) { if (selectedPost != null) playingId = null }
    var handledBackToTop by remember { mutableIntStateOf(backToTopRequest) }
    LaunchedEffect(backToTopRequest) {
        if (backToTopRequest > handledBackToTop) {
            handledBackToTop = backToTopRequest
            if (posts.isNotEmpty()) listState.animateScrollToItem(0)
        }
    }

    if (showLogin) {
        RedditLoginDialog(onDismiss = { showLogin = false })
    }
    selectedPost?.let { post ->
        RedditPostPopup(
            post = post,
            onDismiss = { onSelectedPostChange(null) },
            onSignInRequired = { onSelectedPostChange(null); showLogin = true },
        )
    }

    Column(modifier.fillMaxSize()) {
        RedditFeedHeader(
            avatarUrl = avatarUrl,
            username = username,
            sort = sort,
            onSortChange = onSortChange,
            showSort = cookie != null,
            textScale = headerTextScale,
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
        when {
            cookie == null -> RedditMessageCard(
                title = stringResource(R.string.feed_reddit_title),
                body = stringResource(R.string.feed_reddit_description),
                action = stringResource(R.string.feed_reddit_sign_in),
                tag = "reddit_signed_out",
                onAction = { showLogin = true },
            )
            expired -> RedditMessageCard(
                title = stringResource(R.string.feed_reddit_title),
                body = stringResource(R.string.feed_reddit_expired),
                action = stringResource(R.string.feed_reddit_sign_in),
                tag = "reddit_expired",
                onAction = { showLogin = true },
            )
            posts.isEmpty() && failed -> RedditMessageCard(
                title = stringResource(R.string.feed_reddit_title),
                body = stringResource(R.string.feed_reddit_failed),
                action = stringResource(R.string.feed_retry),
                tag = "reddit_failed",
                onAction = { refreshTick++ },
            )
            posts.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.testTag("reddit_loading"))
            }
            visiblePosts.isEmpty() -> RedditMessageCard(
                title = stringResource(R.string.feed_reddit_title),
                body = stringResource(R.string.feed_reddit_all_read),
                action = stringResource(R.string.feed_retry),
                tag = "reddit_all_read",
                onAction = { refreshTick++ },
            )
            else -> PullToRefreshBox(
                isRefreshing = pulling,
                onRefresh = { pulling = true; refreshTick++ },
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("reddit_feed"),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(visiblePosts, key = { it.id }) { post ->
                        val isRead = post.id in readIds
                        RedditPostCard(
                            post = post,
                            playing = playingId == post.id,
                            read = readMode == RedditReadMode.GrayOut && isRead,
                            markedRead = isRead,
                            onMarkRead = { readStore.markRead(post.id) },
                            onPlay = { playingId = post.id },
                            onOpen = {
                                readStore.markRead(post.id)
                                onSelectedPostChange(post)
                            },
                        )
                    }
                    if (loadingMore) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.testTag("reddit_loading_more"))
                            }
                        }
                    } else if (moreFailed && !endReached) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                TextButton(
                                    onClick = { moreFailed = false; scope.launch { loadMore() } },
                                    modifier = Modifier.testTag("reddit_more_retry"),
                                ) {
                                    Text(stringResource(R.string.feed_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * Fixed feed header: the signed-in account's avatar and the feed name, kept
 * below the status bar so the first post is never covered by it, with the
 * Best/Hot/New switch underneath while signed in.
 */
@Composable
private fun RedditFeedHeader(
    avatarUrl: String?,
    username: String?,
    sort: RedditSort,
    onSortChange: (RedditSort) -> Unit,
    showSort: Boolean,
    textScale: Float = 1.25f,
) {
    val avatarSize = (36f * textScale).coerceIn(36f, 56f).dp
    // Clear of both the status bar and a punch-hole camera cutout (whichever
    // reaches further down), plus a further gap so neither covers the header.
    val topInset = with(LocalDensity.current) {
        maxOf(
            WindowInsets.statusBars.getTop(this),
            WindowInsets.displayCutout.getTop(this),
        ).toDp()
    }
    Column(
        Modifier.fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = topInset + 8.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (avatarUrl != null) {
                AsyncImage(
                    model = avatarUrl,
                    contentDescription = username?.let { "u/$it" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(avatarSize).clip(CircleShape).testTag("reddit_header_avatar"),
                )
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(avatarSize).testTag("reddit_header_avatar"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "R",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.feed_reddit_header_title),
                style = MaterialTheme.typography.titleMedium,
                fontSize = MaterialTheme.typography.titleMedium.fontSize * textScale,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 10.dp).testTag("reddit_header_title"),
            )
        }
        if (showSort) {
            Row(
                Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RedditSort.entries.forEach { option ->
                    val selected = option == sort
                    Surface(
                        onClick = { onSortChange(option) },
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.testTag("reddit_sort_${option.name.lowercase()}"),
                    ) {
                        Text(
                            stringResource(when (option) {
                                RedditSort.Best -> R.string.feed_reddit_sort_best
                                RedditSort.Hot -> R.string.feed_reddit_sort_hot
                                RedditSort.New -> R.string.feed_reddit_sort_new
                            }),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RedditMessageCard(title: String, body: String, action: String, tag: String, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 3.dp,
            modifier = Modifier.padding(24.dp).widthIn(max = 420.dp).testTag(tag),
        ) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onAction, modifier = Modifier.testTag("${tag}_action")) { Text(action) }
            }
        }
    }
}

@Composable
private fun RedditPostCard(
    post: RedditPost,
    playing: Boolean,
    read: Boolean,
    markedRead: Boolean,
    onMarkRead: () -> Unit,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
) {
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().testTag("reddit_post_${post.id}"),
    ) {
        Column(
            Modifier.padding(16.dp).graphicsLayer { alpha = if (read) 0.45f else 1f },
        ) {
            val header = buildString {
                append(post.subredditPrefixed)
                if (post.createdUtcSeconds > 0) {
                    append(" · ")
                    append(
                        DateUtils.getRelativeTimeSpanString(
                            post.createdUtcSeconds * 1000,
                            System.currentTimeMillis(),
                            DateUtils.MINUTE_IN_MILLIS,
                        ),
                    )
                }
                append(" · u/${post.author}")
            }
            Text(
                header,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            post.linkFlairText?.let { flair ->
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        flair,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(post.title, style = MaterialTheme.typography.titleMedium)
            if (post.selftext.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                val cover = MaterialTheme.colorScheme.onSurfaceVariant
                val snippet = remember(post.selftext, cover) { redditSnippetMarkdown(post.selftext, cover) }
                Text(
                    snippet,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (post.imageUrl != null || post.videoUrl != null ||
                post.mediaKind == com.galaxyrio.gracelauncher.platform.RedditMediaKind.ExternalVideo
            ) {
                Spacer(Modifier.height(12.dp))
                RedditMediaView(
                    post = post,
                    playing = playing,
                    onPlay = onPlay,
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    stringResource(R.string.feed_reddit_score_comments, formatRedditCount(post.score), formatRedditCount(post.numComments)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (post.domain.isNotBlank()) {
                    Text(
                        post.domain,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = onMarkRead,
                    enabled = !markedRead,
                    modifier = Modifier.testTag("reddit_mark_read_${post.id}"),
                ) {
                    Icon(
                        painterResource(R.drawable.ms_check),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(4.dp))
                    Text(
                        stringResource(
                            if (markedRead) R.string.feed_reddit_marked_read
                            else R.string.feed_reddit_mark_read,
                        ),
                    )
                }
            }
        }
    }
}

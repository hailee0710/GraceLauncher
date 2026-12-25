package com.galaxyrio.gracelauncher.ui.home

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.galaxyrio.gracelauncher.R
import com.galaxyrio.gracelauncher.platform.RedditClient
import com.galaxyrio.gracelauncher.platform.RedditComment
import com.galaxyrio.gracelauncher.platform.RedditMediaKind
import com.galaxyrio.gracelauncher.platform.RedditPost
import com.galaxyrio.gracelauncher.platform.RedditPostDetail
import com.galaxyrio.gracelauncher.platform.RedditSessionExpiredException
import com.galaxyrio.gracelauncher.platform.RedditSessionStore
import com.galaxyrio.gracelauncher.platform.RedditWeb
import kotlinx.coroutines.CancellationException

/** The first page paints fast, then the full page follows in the background, as in Ilay. */
private const val THREAD_FIRST_PAGE = 30
private const val THREAD_FULL_PAGE = 100
private val RedditCommentSorts = setOf("confidence", "top", "new", "controversial", "old", "qa")

/** Recently opened threads, so reopening one paints at once before the fresh load lands. */
private object RedditThreadCache {
    private val entries = object : LinkedHashMap<String, RedditPostDetail>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RedditPostDetail>?) = size > 8
    }

    @Synchronized fun get(postId: String): RedditPostDetail? = entries[postId]

    @Synchronized fun put(postId: String, detail: RedditPostDetail) {
        entries[postId] = detail
    }
}

/**
 * Full-screen popup for one post: the full post (media playable inline,
 * galleries side-scrollable) followed by its threaded comments. Read-only;
 * opening the post outside stays one tap away in the header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RedditPostPopup(post: RedditPost, onDismiss: () -> Unit, onSignInRequired: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { RedditSessionStore.get(context) }
    val client = remember(store) { RedditClient(store) }
    var detail by remember(post.id) { mutableStateOf(RedditThreadCache.get(post.id)) }
    var failed by remember(post.id) { mutableStateOf(false) }
    var expired by remember(post.id) { mutableStateOf(false) }
    var refreshing by remember(post.id) { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var retryTick by remember { mutableIntStateOf(0) }
    var playing by remember(post.id) { mutableStateOf(false) }
    var viewerIndex by remember(post.id) { mutableStateOf<Int?>(null) }
    var collapsed by remember(post.id) { mutableStateOf(emptySet<String>()) }
    val listState = rememberLazyListState()
    val comments = detail?.comments.orEmpty()
    val rows = remember(comments, collapsed) { visibleRedditComments(comments, collapsed) }

    // Stop the post's video once it scrolls out of the popup's viewport.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.key } }
            .collect { visible ->
                if (playing && "post" !in visible) playing = false
            }
    }

    val commentSort = (detail?.post?.suggestedSort ?: post.suggestedSort)
        ?.lowercase()
        ?.takeIf { it in RedditCommentSorts }
        ?: "confidence"

    LaunchedEffect(post.id, retryTick, refreshTick) {
        failed = false
        expired = false
        try {
            var sort = commentSort
            var first = client.fetchPostDetail(post.permalink, sort = sort, limit = THREAD_FIRST_PAGE)
            // AMAs and similar threads set a suggested sort, known only once the
            // post arrives: follow it, as Ilay does, unless the user picked one.
            val suggested = first.post.suggestedSort?.lowercase()?.takeIf { it in RedditCommentSorts }
            if (suggested != null && suggested != sort) {
                sort = suggested
                first = client.fetchPostDetail(post.permalink, sort = sort, limit = THREAD_FIRST_PAGE)
            }
            detail = first
            RedditThreadCache.put(post.id, first)
            // Cut off? Then fetch the full page and swap it in, keeping what the
            // user has collapsed (rows are keyed by id).
            if (first.comments.any { it.isMore }) {
                val full = try {
                    client.fetchPostDetail(post.permalink, sort = sort, limit = THREAD_FULL_PAGE)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (full != null) {
                    detail = full
                    RedditThreadCache.put(post.id, full)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RedditSessionExpiredException) {
            if (detail == null) expired = true
        } catch (_: Exception) {
            if (detail == null) failed = true
        } finally {
            refreshing = false
        }
    }

    fun openExternal() {
        val url = post.url.takeIf { it.startsWith("http") }
            ?: "${RedditWeb.BASE}${post.permalink}"
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE),
            )
        }
    }

    // decorFitsSystemWindows = false: the dialog window draws edge-to-edge
    // behind the gesture bar instead of stopping above it (which left the
    // feed showing through the transparent navigation bar strip).
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            Modifier.fillMaxSize().testTag("reddit_post_popup"),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("reddit_popup_close")) {
                        Text("✕", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        post.subredditPrefixed,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { openExternal() }, modifier = Modifier.testTag("reddit_popup_open")) {
                        Text(stringResource(R.string.feed_reddit_open))
                    }
                }
                val shown = detail?.post ?: post
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = { refreshing = true; refreshTick++ },
                    modifier = Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
                ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("reddit_popup_list"),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, bottom = 32.dp,
                    ),
                    verticalArrangement = Arrangement.Top,
                ) {
                    item("post") {
                        Column {
                            RedditPopupPostHeader(shown)
                            if (shown.mediaKind == RedditMediaKind.Gallery && shown.galleryUrls.size > 1) {
                                Spacer(Modifier.height(12.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(shown.galleryUrls, key = { _, url -> url }) { galleryIndex, url ->
                                        AsyncImage(
                                            model = url,
                                            contentDescription = shown.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.width(320.dp).height(300.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .clickable { viewerIndex = galleryIndex }
                                                .testTag("reddit_popup_gallery_image_$galleryIndex"),
                                        )
                                    }
                                }
                            } else if (shown.imageUrl != null || shown.videoUrl != null ||
                                shown.mediaKind == RedditMediaKind.ExternalVideo
                            ) {
                                Spacer(Modifier.height(12.dp))
                                RedditMediaView(
                                    post = shown,
                                    playing = playing,
                                    onPlay = {
                                        if (shown.mediaKind == RedditMediaKind.ExternalVideo) openExternal()
                                        else playing = true
                                    },
                                    onImageClick = { viewerIndex = 0 },
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                stringResource(
                                    R.string.feed_reddit_score_comments,
                                    formatRedditCount(shown.score),
                                    formatRedditCount(shown.numComments),
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                    when {
                        expired && detail == null -> item("expired") {
                            RedditPopupMessage(
                                stringResource(R.string.feed_reddit_expired),
                                stringResource(R.string.feed_reddit_sign_in),
                                "reddit_popup_sign_in",
                            ) { onSignInRequired() }
                        }
                        failed && detail == null -> item("failed") {
                            RedditPopupMessage(
                                stringResource(R.string.feed_reddit_post_failed),
                                stringResource(R.string.feed_retry),
                                "reddit_popup_retry",
                            ) { retryTick++ }
                        }
                        detail == null -> item("loading") {
                            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.testTag("reddit_popup_loading"))
                            }
                        }
                        else -> {
                            item("comments_heading") {
                                Text(
                                    stringResource(R.string.feed_reddit_comments),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
                                )
                            }
                            if (rows.isEmpty()) {
                                item("comments_empty") {
                                    Text(
                                        stringResource(R.string.feed_reddit_comments_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            } else {
                                itemsIndexed(rows, key = { index, row -> "${row.comment.id}-$index" }) { _, row ->
                                    val c = row.comment
                                    RedditCommentRow(
                                        row = row,
                                        opAuthor = shown.author,
                                        collapsed = c.id in collapsed,
                                        onToggle = {
                                            collapsed = if (c.id in collapsed) collapsed - c.id else collapsed + c.id
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }
    viewerIndex?.let { start ->
        val shownPost = detail?.post ?: post
        val urls = if (shownPost.mediaKind == RedditMediaKind.Gallery) shownPost.galleryUrls
            else listOfNotNull(shownPost.imageUrl)
        RedditImageViewer(shownPost.title, urls, start) { viewerIndex = null }
    }
}

@Composable
private fun RedditPopupPostHeader(post: RedditPost) {
    Column {
        val meta = buildString {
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
            meta,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Text(post.title, style = MaterialTheme.typography.titleLarge)
        post.linkFlairText?.let { flair ->
            Spacer(Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    flair,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        if (post.selftext.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            RedditMarkdown(post.selftext, fontSize = 15.sp, selectable = true)
        }
    }
}

/** One visible comment row in the flattened thread; [prevDepth]/[nextDepth] keep its rails unbroken. */
internal data class VisibleRedditComment(
    val comment: RedditComment,
    val firstInThread: Boolean,
    val lastInThread: Boolean,
    val prevDepth: Int,
    val nextDepth: Int,
    val hiddenReplies: Int = 0,
)

/**
 * Flattens the comment tree for display, hiding the descendants of collapsed
 * comments and recording each row's neighbours so the thread lines run on
 * unbroken and end with round caps where a branch starts or stops.
 */
internal fun visibleRedditComments(comments: List<RedditComment>, collapsed: Set<String>): List<VisibleRedditComment> {
    val visible = ArrayList<Pair<Int, RedditComment>>(comments.size)
    var hiddenBelow: Int? = null
    for (index in comments.indices) {
        val c = comments[index]
        val limit = hiddenBelow
        if (limit != null) {
            if (c.depth > limit) continue
            hiddenBelow = null
        }
        visible += index to c
        if (!c.isMore && c.id in collapsed) hiddenBelow = c.depth
    }
    return visible.mapIndexed { i, (sourceIndex, comment) ->
        val prev = visible.getOrNull(i - 1)?.second
        val next = visible.getOrNull(i + 1)?.second
        var hidden = 0
        if (!comment.isMore && comment.id in collapsed) {
            var j = sourceIndex + 1
            while (j < comments.size && comments[j].depth > comment.depth) {
                if (!comments[j].isMore) hidden++
                j++
            }
        }
        VisibleRedditComment(
            comment = comment,
            firstInThread = i == 0 || comment.depth == 0,
            lastInThread = next == null || next.depth == 0,
            prevDepth = prev?.depth ?: 0,
            nextDepth = next?.depth ?: 0,
            hiddenReplies = hidden,
        )
    }
}

private val CommentRailStep = 12.dp
private val CommentRailColors = listOf(
    Color(0xFF9F8BE8),
    Color(0xFF62B5AA),
    Color(0xFFE0A55C),
    Color(0xFFD88FB4),
    Color(0xFF7E9BE0),
)

/** One colored rail per ancestor, joined row to row, as Ilay's Calm thread draws them. */
private fun Modifier.commentRails(row: VisibleRedditComment) = drawBehind {
    val w = 2.5.dp.toPx()
    val inset = 6.dp.toPx()
    val depth = row.comment.depth.coerceIn(0, 8)
    for (level in 0 until depth) {
        val x = (CommentRailStep * (level + 1)).toPx()
        val cx = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
        val top = if (row.prevDepth <= level) inset else -w
        val bottom = if (row.nextDepth <= level) size.height - inset else size.height + w
        drawLine(CommentRailColors[level % CommentRailColors.size], Offset(cx, top), Offset(cx, bottom), w, StrokeCap.Round)
    }
}

@Composable
private fun RedditCommentRow(
    row: VisibleRedditComment,
    opAuthor: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
) {
    val comment = row.comment
    val shape = RoundedCornerShape(
        topStart = if (row.firstInThread) 22.dp else 0.dp,
        topEnd = if (row.firstInThread) 22.dp else 0.dp,
        bottomStart = if (row.lastInThread) 22.dp else 0.dp,
        bottomEnd = if (row.lastInThread) 22.dp else 0.dp,
    )
    val depth = comment.depth.coerceIn(0, 8)
    val contentStart = 16.dp + CommentRailStep * depth
    Box(Modifier.fillMaxWidth().padding(bottom = if (row.lastInThread) 10.dp else 0.dp)) {
        Box(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
            if (comment.isMore) {
                Column(
                    Modifier.fillMaxWidth().commentRails(row)
                        .padding(start = contentStart + 4.dp, top = 10.dp, end = 12.dp, bottom = 10.dp)
                        .testTag("reddit_comment_more_${comment.id}"),
                ) {
                    Text(
                        "↳ " + stringResource(R.string.feed_reddit_more_comments, comment.moreCount),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().commentRails(row)
                        .padding(start = contentStart, top = 10.dp, end = 12.dp, bottom = if (collapsed) 10.dp else 4.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onToggle),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "u/${comment.author}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (comment.author == opAuthor) {
                            Spacer(Modifier.width(6.dp))
                            Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    "OP",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        if (comment.stickied) {
                            Spacer(Modifier.width(4.dp))
                            Text("★", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Spacer(Modifier.weight(1f))
                        val meta = buildString {
                            append(formatRedditCount(comment.score))
                            if (comment.createdUtcSeconds > 0) {
                                append(" · ")
                                append(
                                    DateUtils.getRelativeTimeSpanString(
                                        comment.createdUtcSeconds * 1000,
                                        System.currentTimeMillis(),
                                        DateUtils.MINUTE_IN_MILLIS,
                                    ),
                                )
                            }
                        }
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (collapsed) "▸" else "▾",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (collapsed) {
                        val snippet = remember(comment.body) {
                            comment.body.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                        }
                        if (snippet.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                snippet,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (row.hiddenReplies > 0) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(R.string.feed_reddit_more_comments, row.hiddenReplies),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    } else if (comment.body.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        RedditMarkdown(comment.body, modifier = Modifier.fillMaxWidth(), fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RedditPopupMessage(message: String, action: String, tag: String, onAction: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onAction, modifier = Modifier.testTag(tag)) { Text(action) }
    }
}

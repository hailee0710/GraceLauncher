package com.galaxyrio.gracelauncher.platform

import android.net.Uri
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The stored reddit.com session no longer works; the user must sign in again. */
class RedditSessionExpiredException : Exception("Reddit sign-in expired")

/** Reddit answered with an HTTP error that signing in again will not fix. */
class RedditHttpException(val status: Int) : Exception("HTTP $status")

data class RedditPost(
    val id: String,
    val title: String,
    val subredditPrefixed: String,
    val author: String,
    val score: Int,
    val numComments: Int,
    val createdUtcSeconds: Long,
    val permalink: String,
    val domain: String,
    val selftext: String,
    val linkFlairText: String?,
    val imageUrl: String?,
    val imageWidth: Int?,
    val imageHeight: Int?,
    val over18: Boolean,
    val spoiler: Boolean,
    /** The post's own (external) URL: the link target, or the video page for embedded video. */
    val url: String = "",
    val mediaKind: RedditMediaKind = RedditMediaKind.None,
    /** Direct mp4 for [RedditMediaKind.Video]/[RedditMediaKind.Gif] posts (v.redd.it). */
    val videoUrl: String? = null,
    /** Every gallery image, in order; only set for [RedditMediaKind.Gallery]. */
    val galleryUrls: List<String> = emptyList(),
    /** The moderators' preferred comment sort (e.g. "qa" for AMAs), if the listing named one. */
    val suggestedSort: String? = null,
)

/** How a post's media can be shown in the feed. */
enum class RedditMediaKind {
    None, Image, Gallery,
    /** v.redd.it video with a direct mp4 ([RedditPost.videoUrl]) that plays inline. */
    Video,
    /** Animated v.redd.it post; its mp4 ([RedditPost.videoUrl]) loops inline. */
    Gif,
    /** Embedded third-party video (e.g. YouTube): no inline file, opens externally. */
    ExternalVideo,
}

data class RedditComment(
    val id: String,
    val author: String,
    val body: String,
    val score: Int,
    val createdUtcSeconds: Long,
    val depth: Int,
    val stickied: Boolean = false,
    /** A collapsed "more replies" stub from Reddit's tree cutting. */
    val isMore: Boolean = false,
    val moreCount: Int = 0,
)

data class RedditPostDetail(val post: RedditPost, val comments: List<RedditComment>)

/** The signed-in account (/api/me.json). */
data class RedditMe(val name: String, val avatarUrl: String?)

data class RedditListing(val posts: List<RedditPost>, val after: String?)

/**
 * Parses a reddit.com listing (`GET /best.json`): `data.children[].data` plus
 * the `data.after` cursor. Promoted and stickied posts are dropped.
 * `raw_json=1` keeps the text fields plain instead of HTML-escaped.
 */
fun parseRedditListing(json: JSONObject): RedditListing {
    val data = json.optJSONObject("data") ?: return RedditListing(emptyList(), null)
    val after = data.optString("after").takeIf { it.isNotBlank() && it != "null" }
    val children = data.optJSONArray("children") ?: return RedditListing(emptyList(), after)
    val posts = buildList {
        for (i in 0 until children.length()) {
            val child = children.optJSONObject(i) ?: continue
            if (child.optString("kind") != "t3") continue
            val post = child.optJSONObject("data") ?: continue
            if (!post.isNull("promoted") || post.optBoolean("stickied")) continue
            add(post.toRedditPost())
        }
    }
    return RedditListing(posts, after)
}

/** org.json answers the string "null" for a JSON null; treat it (and blank) as absent. */
private fun JSONObject.optStringOrNull(name: String): String? =
    optString(name).takeIf { it.isNotBlank() && it != "null" }

internal fun JSONObject.toRedditPost(): RedditPost {
    // Preview URLs arrive with "&amp;" entities even in raw_json listings.
    fun unescaped(value: String?): String? = value?.takeIf { it.isNotBlank() }?.replace("&amp;", "&")

    var imageUrl: String? = null
    var imageWidth: Int? = null
    var imageHeight: Int? = null
    val preview = optJSONObject("preview")?.optJSONArray("images")?.optJSONObject(0)
    val source = preview?.optJSONObject("source")
    if (source != null) {
        imageUrl = unescaped(source.optStringOrNull("url"))
        imageWidth = source.optInt("width").takeIf { it > 0 }
        imageHeight = source.optInt("height").takeIf { it > 0 }
    }
    // Galleries carry no preview image; every item's media file is kept, in order.
    val galleryUrls = buildList {
        val items = optJSONObject("gallery_data")?.optJSONArray("items") ?: return@buildList
        val metadata = optJSONObject("media_metadata") ?: return@buildList
        for (i in 0 until items.length()) {
            val mediaId = items.optJSONObject(i)?.optStringOrNull("media_id") ?: continue
            val sized = metadata.optJSONObject(mediaId)?.optJSONObject("s") ?: continue
            unescaped(sized.optStringOrNull("u"))?.let { add(it) }
        }
    }
    if (galleryUrls.isNotEmpty()) {
        imageUrl = galleryUrls.first()
        val firstId = optJSONObject("gallery_data")?.optJSONArray("items")?.optJSONObject(0)?.optStringOrNull("media_id")
        val sized = firstId?.let { optJSONObject("media_metadata")?.optJSONObject(it)?.optJSONObject("s") }
        imageWidth = sized?.optInt("w")?.takeIf { it > 0 }
        imageHeight = sized?.optInt("h")?.takeIf { it > 0 }
    }
    if (imageUrl == null) {
        val thumbnail = optStringOrNull("thumbnail")
        if (thumbnail != null && thumbnail.startsWith("http")) imageUrl = thumbnail
    }
    // v.redd.it posts: the preview carries an mp4 variant for animated posts,
    // and secure_media the direct file for video (and GIF) posts.
    val redditVideo = optJSONObject("secure_media")?.optJSONObject("reddit_video")
        ?: optJSONObject("media")?.optJSONObject("reddit_video")
    val mp4Variant = preview?.optJSONObject("variants")?.optJSONObject("mp4")
        ?.optJSONObject("source")?.optStringOrNull("url")?.let { unescaped(it) }
    val fallback = redditVideo?.optStringOrNull("fallback_url")?.takeIf { it.startsWith("http") }
    val previewVideo = preview?.optJSONObject("reddit_video_preview")?.optStringOrNull("fallback_url")
    val hlsUrl = redditVideo?.optStringOrNull("hls_url")?.takeIf { it.startsWith("http") }
    val videoUrl = mp4Variant ?: previewVideo ?: fallback ?: hlsUrl
    val isGif = redditVideo?.optBoolean("is_gif") == true
    val embedded = optJSONObject("media")?.optJSONObject("oembed")
        ?: optJSONObject("secure_media")?.optJSONObject("oembed")
    val mediaKind = when {
        videoUrl != null && (isGif || mp4Variant != null) ->
            if (isGif || optStringOrNull("post_hint") == "image") RedditMediaKind.Gif else RedditMediaKind.Video
        videoUrl != null -> RedditMediaKind.Video
        galleryUrls.size > 1 -> RedditMediaKind.Gallery
        embedded != null -> RedditMediaKind.ExternalVideo
        imageUrl != null -> RedditMediaKind.Image
        else -> RedditMediaKind.None
    }
    return RedditPost(
        id = optStringOrNull("id").orEmpty(),
        title = optStringOrNull("title").orEmpty().trim(),
        subredditPrefixed = optStringOrNull("subreddit_name_prefixed").orEmpty(),
        author = optStringOrNull("author") ?: "[deleted]",
        score = optInt("score"),
        numComments = optInt("num_comments"),
        createdUtcSeconds = optLong("created_utc"),
        permalink = optStringOrNull("permalink").orEmpty(),
        domain = optStringOrNull("domain").orEmpty(),
        selftext = optStringOrNull("selftext").orEmpty().trim(),
        linkFlairText = optStringOrNull("link_flair_text"),
        imageUrl = imageUrl,
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        over18 = optBoolean("over_18"),
        spoiler = optBoolean("spoiler"),
        url = optStringOrNull("url").orEmpty(),
        mediaKind = mediaKind,
        videoUrl = videoUrl.takeIf {
            mediaKind == RedditMediaKind.Video || mediaKind == RedditMediaKind.Gif ||
                (it != null && hlsUrl != null)
        },
        galleryUrls = galleryUrls.takeIf { mediaKind == RedditMediaKind.Gallery } ?: emptyList(),
        suggestedSort = optStringOrNull("suggested_sort"),
    )
}

/**
 * Parses a post page (`GET <permalink>.json`): `[post listing, comment listing]`.
 * Comments are flattened pre-order with their depth kept for indentation;
 * Reddit's cut-off "more" stubs become [RedditComment.isMore] entries.
 */
fun parseRedditPostDetail(json: org.json.JSONArray): RedditPostDetail? {
    val postListing = json.optJSONObject(0)?.optJSONObject("data") ?: return null
    val postChild = postListing.optJSONArray("children")?.optJSONObject(0)?.optJSONObject("data") ?: return null
    val post = postChild.toRedditPost()
    val comments = mutableListOf<RedditComment>()
    val commentChildren = json.optJSONObject(1)?.optJSONObject("data")?.optJSONArray("children")
    if (commentChildren != null) flattenComments(commentChildren, 0, comments)
    return RedditPostDetail(post, comments)
}

private fun flattenComments(children: org.json.JSONArray, depth: Int, out: MutableList<RedditComment>) {
    for (i in 0 until children.length()) {
        val child = children.optJSONObject(i) ?: continue
        val data = child.optJSONObject("data") ?: continue
        when (child.optString("kind")) {
            "t1" -> {
                out += RedditComment(
                    id = data.optStringOrNull("id").orEmpty(),
                    author = data.optStringOrNull("author") ?: "[deleted]",
                    body = data.optStringOrNull("body").orEmpty().trim(),
                    score = data.optInt("score"),
                    createdUtcSeconds = data.optLong("created_utc"),
                    depth = depth,
                    stickied = data.optBoolean("stickied"),
                )
                data.optJSONObject("replies")?.optJSONObject("data")
                    ?.optJSONArray("children")?.let { flattenComments(it, depth + 1, out) }
            }
            "more" -> {
                val count = data.optInt("count")
                if (count > 0) {
                    out += RedditComment(
                        id = data.optStringOrNull("id") ?: "more-$depth-$i",
                        author = "",
                        body = "",
                        score = 0,
                        createdUtcSeconds = 0,
                        depth = depth,
                        isMore = true,
                        moreCount = count,
                    )
                }
            }
        }
    }
}

// "2026-10-04T00:26:11.575000+0000": up to 9 fraction digits, offset without a colon.
private val gqlTimeFormatter = java.time.format.DateTimeFormatterBuilder()
    .appendPattern("yyyy-MM-dd'T'HH:mm:ss")
    .optionalStart().appendFraction(java.time.temporal.ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
    .appendPattern("[XXX][XX]")
    .toFormatter()

/** A GraphQL time in epoch seconds, or 0. */
private fun gqlSeconds(iso: String?): Long =
    iso?.let { runCatching { java.time.OffsetDateTime.parse(it, gqlTimeFormatter).toEpochSecond() }.getOrNull() } ?: 0L

/**
 * A GraphQL post node reshaped into the listing JSON [toRedditPost] reads:
 * what a card shows, with its media. Adapted from Ilay's gqlPostData (MIT).
 */
internal fun JSONObject.gqlPostData(): JSONObject {
    val fullname = optStringOrNull("id").orEmpty()
    val id = fullname.removePrefix("t3_")
    val community = optJSONObject("subreddit") ?: optJSONObject("profile") ?: JSONObject()
    val sub = community.optStringOrNull("name").orEmpty()
    val url = optStringOrNull("url").orEmpty()
    val host = runCatching { Uri.parse(url).host }.getOrNull() ?: ""
    val isSelf = optBoolean("isSelfPost")

    fun sizedImage(s: JSONObject?): Triple<String, Int?, Int?>? {
        val imageUrl = s?.optStringOrNull("url") ?: return null
        val dims = s.optJSONObject("dimensions")
        return Triple(
            imageUrl,
            dims?.optInt("width")?.takeIf { it > 0 },
            dims?.optInt("height")?.takeIf { it > 0 },
        )
    }

    val still = optJSONObject("media")?.optJSONObject("still")
    val galleryItems = optJSONObject("gallery")?.optJSONArray("items")
    val asset = galleryItems?.optJSONObject(0)?.optJSONObject("media")
    val sizes = buildList {
        if (still != null) {
            for (key in listOf("small", "medium", "large", "midlarge480", "xlarge", "xlargePlus720", "xxlarge", "xxxlarge", "source")) {
                sizedImage(still.optJSONObject(key))?.let { add(it) }
            }
        }
        if (asset != null) {
            for (key in listOf("small", "medium", "large", "xlarge", "xxlarge", "xxxlarge")) {
                sizedImage(asset.optJSONObject(key))?.let { add(it) }
            }
            asset.optStringOrNull("url")?.let {
                add(Triple(it, asset.optInt("width").takeIf { w -> w > 0 }, asset.optInt("height").takeIf { h -> h > 0 }))
            }
        }
    }.distinctBy { it.first }
    val media = optJSONObject("media")
    val streaming = media?.optJSONObject("streaming")
    val hls = streaming?.optStringOrNull("hlsUrl")
    val animated = media?.optJSONObject("animated")
    val gifMp4 = animated?.optJSONObject("mp4_source")?.optStringOrNull("url")
        ?: animated?.optJSONObject("mp4_xxxlarge")?.optStringOrNull("url")
    val galleryMedia = buildList {
        if (galleryItems != null) for (i in 0 until galleryItems.length()) {
            galleryItems.optJSONObject(i)?.optJSONObject("media")
                ?.takeIf { it.optStringOrNull("url") != null }?.let { add(it) }
        }
    }
    // Inside apply{} the receiver is the object being built, so every read
    // from the GraphQL node must go through this explicit reference.
    val node = this
    return JSONObject().apply {
        put("id", id)
        put("name", fullname)
        put("title", node.optStringOrNull("postTitle") ?: node.optStringOrNull("title").orEmpty())
        put("author", node.optJSONObject("authorInfo")?.optStringOrNull("name") ?: "[deleted]")
        put("subreddit", sub)
        put("subreddit_name_prefixed", community.optStringOrNull("prefixedName") ?: "r/$sub")
        put("score", node.optInt("score"))
        put("num_comments", node.optInt("commentCount"))
        put("created_utc", gqlSeconds(node.optStringOrNull("createdAt")))
        put("permalink", node.optStringOrNull("permalink") ?: "/r/$sub/comments/$id/")
        put("url", url)
        put("domain", if (isSelf) "self.$sub" else host)
        put("is_self", isSelf)
        put("is_video", host == "v.redd.it")
        put("selftext", node.optJSONObject("content")?.optStringOrNull("markdown").orEmpty())
        put("over_18", node.optBoolean("isNsfw"))
        put("spoiler", node.optBoolean("isSpoiler"))
        put("stickied", node.optBoolean("isStickied"))
        put("link_flair_text", node.optJSONObject("flair")?.optStringOrNull("text") ?: JSONObject.NULL)
        put("thumbnail", sizes.firstOrNull()?.first ?: if (isSelf) "self" else "default")
        if (sizes.isNotEmpty()) {
            put("post_hint", when (host) {
                "i.redd.it" -> "image"
                "v.redd.it" -> "hosted:video"
                else -> "link"
            })
        }
        if (hls != null) {
            put("media", JSONObject().put("reddit_video", JSONObject()
                .put("hls_url", hls)
                .put("is_gif", streaming?.optBoolean("isGif") == true)))
        }
        if (galleryMedia.isNotEmpty()) {
            val items = org.json.JSONArray()
            val metadata = JSONObject()
            galleryMedia.forEachIndexed { i, item ->
                items.put(JSONObject().put("media_id", "g$i"))
                metadata.put("g$i", JSONObject().put("s", JSONObject()
                    .put("u", item.optStringOrNull("url"))
                    .put("x", item.optInt("width"))
                    .put("y", item.optInt("height"))))
            }
            put("gallery_data", JSONObject().put("items", items))
            put("media_metadata", metadata)
        }
        if (sizes.isNotEmpty() || gifMp4 != null) {
            val preview = JSONObject()
            if (sizes.isNotEmpty()) {
                val src = sizes.last()
                preview.put("images", org.json.JSONArray().put(JSONObject().put("source", JSONObject()
                    .put("url", src.first)
                    .put("width", src.second ?: JSONObject.NULL)
                    .put("height", src.third ?: JSONObject.NULL))))
            }
            if (gifMp4 != null) {
                preview.put("variants", JSONObject().put("mp4", JSONObject()
                    .put("source", JSONObject().put("url", gifMp4))))
            }
            put("preview", preview)
        }
    }
}

/**
 * Fetches the signed-in user's frontpage from reddit.com with the website
 * session cookies captured at sign-in. Transport + token renewal adapted
 * from Ilay for Reddit (MIT, github.com/bennybar/LuliReddit): the session's
 * `token_v2` cookie (a JWT valid about a day) is renewed by asking reddit.com
 * for a page without one, which makes Reddit issue a fresh token.
 */
class RedditClient(private val store: RedditSessionStore) {
    private val renewMutex = Mutex()

    /**
     * One page of the signed-in frontpage, oldest cursor first on later pages.
     * Reddit's edge refuses some www listings (401/403 or an HTML challenge)
     * for website sessions — notably hot/new while best passes — so a refused
     * listing falls back to Reddit's app GraphQL feed, the route Ilay for
     * Reddit uses for the same refusals. Only a session every route refuses
     * counts as expired. Each route is time-boxed so a stuck request can
     * never strand the feed on its loading spinner.
     */
    suspend fun fetchListing(
        sort: com.galaxyrio.gracelauncher.data.RedditSort,
        after: String?,
        limit: Int = 25,
    ): RedditListing = withContext(Dispatchers.IO) {
        if (store.cookie.value == null) throw RedditSessionExpiredException()
        ensureFreshCookie()
        fun listingUrl(base: String) = buildString {
            append("$base/${sort.path}.json?limit=$limit&raw_json=1&sr_detail=true")
            if (!after.isNullOrBlank()) append("&after=$after")
        }
        try {
            val listing = kotlinx.coroutines.withTimeoutOrNull(25_000) {
                fetchJsonListing(listingUrl(RedditWeb.BASE), bearerToken = null)
            }
            if (listing != null) return@withContext listing
            Log.w(TAG, "www ${sort.path} listing timed out, trying GraphQL")
        } catch (e: Exception) {
            if (e is IOException || e is kotlinx.coroutines.CancellationException) throw e
            if (e is RedditHttpException && e.status >= 500) throw e
            Log.w(TAG, "www ${sort.path} listing refused (${e.javaClass.simpleName}), falling back")
        }
        kotlinx.coroutines.withTimeoutOrNull(30_000) { fetchListingGraphQl(sort, after) }
            ?: throw IOException("Reddit listing timed out")
    }

    private suspend fun fetchJsonListing(url: String, bearerToken: String?): RedditListing {
        var (status, body) = execute(url, bearerToken)
        if ((status == 401 || status == 403) && renewCookie()) {
            val retryToken = if (bearerToken != null) {
                store.cookie.value?.let { cookieValue(it, "token_v2") }
            } else {
                null
            }
            val retry = execute(url, retryToken)
            status = retry.first; body = retry.second
        }
        if (status == 401 || status == 403) throw RedditSessionExpiredException()
        if (status !in 200..299) throw RedditHttpException(status)
        // A bounced session comes back as the logged-out login page (HTML 200).
        if (body.trimStart().startsWith("<")) throw RedditSessionExpiredException()
        return parseRedditListing(JSONObject(body))
    }

    /** The frontpage via Reddit's app GraphQL: feed page of ids, then the full posts. */
    private suspend fun fetchListingGraphQl(
        sort: com.galaxyrio.gracelauncher.data.RedditSort,
        after: String?,
    ): RedditListing {
        ensureFreshCookie()
        val variables = JSONObject().put("sort", sort.name.uppercase())
        if (!after.isNullOrBlank()) {
            variables.put("after", java.util.Base64.getEncoder().encodeToString(after.toByteArray(Charsets.UTF_8)))
        }
        val data = gql("HomeFeedSdui", GQL_HOME_FEED, variables)
        val rootKey = data.keys().takeIf { it.hasNext() }?.next()
        val edges = rootKey?.let { data.optJSONObject(it) }?.optJSONObject("elements")?.optJSONArray("edges")
        val ids = buildList {
            if (edges != null) for (i in 0 until edges.length()) {
                val node = edges.optJSONObject(i)?.optJSONObject("node") ?: continue
                if (node.has("adPayload") && !node.isNull("adPayload")) continue
                val gid = node.optStringOrNull("groupId") ?: node.optStringOrNull("id")
                if (gid != null && gid.startsWith("t3_")) add(gid)
            }
        }.distinct()
        if (ids.isEmpty()) return RedditListing(emptyList(), null)
        val posts = fetchPostsByIds(ids)
        Log.w(TAG, "GraphQL ${sort.path} feed: ${posts.size}/${ids.size} posts")
        return RedditListing(posts, ids.lastOrNull())
    }

    private suspend fun fetchPostsByIds(ids: List<String>): List<RedditPost> {
        ensureFreshCookie()
        val variables = JSONObject()
        for ((key, value) in POST_FLAGS) variables.put(key, value)
        variables.put("ids", org.json.JSONArray(ids))
        val data = gql("PostsByIds", GQL_POSTS_BY_IDS, variables)
        val nodes = data.optJSONArray("postsInfoByIds") ?: return emptyList()
        val byId = HashMap<String, RedditPost>()
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optStringOrNull("__typename") !in setOf("SubredditPost", "ProfilePost", "DeletedSubredditPost")) continue
            val post = node.gqlPostData().toRedditPost()
            byId["t3_${post.id}"] = post
        }
        return ids.mapNotNull { byId[it] }
    }

    /** One persisted GraphQL query, as the session's token_v2 bearer. Returns `data`. */
    private suspend fun gql(operation: String, hash: String, variables: JSONObject): JSONObject {
        fun send(): Pair<Int, String> {
            val token = store.cookie.value?.let { cookieValue(it, "token_v2") }.orEmpty()
            val body = JSONObject()
                .put("operationName", operation)
                .put("variables", variables)
                .put("extensions", JSONObject().put("persistedQuery",
                    JSONObject().put("version", 1).put("sha256Hash", hash)))
                .toString()
            val request = Request.Builder().url("https://cf.gql-fed.reddit.com/")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", RedditWeb.USER_AGENT)
                .header("Accept", "application/json")
                .post(body.toRequestBody(JSON_TYPE))
                .build()
            HttpClient.newCall(request).execute().use { response ->
                return response.code to response.body?.string().orEmpty()
            }
        }
        var (status, text) = send()
        if ((status == 401 || status == 403) && renewCookie()) {
            val retry = send()
            status = retry.first; text = retry.second
        }
        if (status == 401 || status == 403) throw RedditSessionExpiredException()
        if (status !in 200..299) throw RedditHttpException(status)
        return JSONObject(text).optJSONObject("data") ?: throw RedditHttpException(status)
    }

    /** The signed-in account's name and avatar, from /api/me.json; also verifies the session. */
    suspend fun fetchMe(): RedditMe = withContext(Dispatchers.IO) {
        if (store.cookie.value == null) throw RedditSessionExpiredException()
        ensureFreshCookie()
        val url = "${RedditWeb.BASE}/api/me.json?raw_json=1"
        var (status, body) = execute(url)
        if ((status == 401 || status == 403) && renewCookie()) {
            val retry = execute(url)
            status = retry.first; body = retry.second
        }
        if (status !in 200..299 || body.trimStart().startsWith("<")) throw RedditSessionExpiredException()
        val data = JSONObject(body).optJSONObject("data") ?: throw RedditSessionExpiredException()
        val name = data.optStringOrNull("name") ?: throw RedditSessionExpiredException()
        val avatar = (data.optStringOrNull("icon_img") ?: data.optStringOrNull("snoovatar_img"))
            ?.replace("&amp;", "&")?.takeIf { it.startsWith("http") }
        RedditMe(name, avatar)
    }

    /**
     * One post with its comment tree, from `<permalink>.json`. [limit] lets
     * the popup paint the first page of comments quickly (30, as Ilay does)
     * and follow up with the full page; [sort] defaults to Best and otherwise
     * follows the post's suggested sort.
     */
    suspend fun fetchPostDetail(
        permalink: String,
        sort: String = "confidence",
        limit: Int = 100,
    ): RedditPostDetail = withContext(Dispatchers.IO) {
        if (store.cookie.value == null) throw RedditSessionExpiredException()
        ensureFreshCookie()
        val path = permalink.trimEnd('/') + ".json"
        val url = "${RedditWeb.BASE}$path?limit=$limit&sort=$sort&raw_json=1"
        var (status, body) = execute(url)
        if ((status == 401 || status == 403) && renewCookie()) {
            val retry = execute(url)
            status = retry.first; body = retry.second
        }
        if (status == 401 || status == 403) throw RedditSessionExpiredException()
        if (status !in 200..299) throw RedditHttpException(status)
        if (body.trimStart().startsWith("<")) throw RedditSessionExpiredException()
        parseRedditPostDetail(org.json.JSONArray(body)) ?: throw RedditHttpException(status)
    }

    private suspend fun ensureFreshCookie() {
        val cookie = store.cookie.value ?: return
        // Best-effort only: never queue behind an in-flight renewal here,
        // the 401/403 retries below renew properly when actually refused.
        if (needsNewToken(cookie)) renewCookie(tryOnly = true)
    }

    @Volatile private var lastRenewAttemptAt = 0L

    /** Asks reddit.com for a fresh token_v2 for the session; saves it on success. */
    private suspend fun renewCookie(tryOnly: Boolean = false): Boolean {
        val cookie = store.cookie.value ?: return false
        if (tryOnly) {
            if (!renewMutex.tryLock()) return false
        } else {
            renewMutex.lock()
        }
        try {
            if (store.cookie.value != cookie) return true // renewed meanwhile
            // One renewal attempt a minute at most: a failing renew must not
            // turn every fetch (and every caller queued on this mutex) slow.
            val now = System.currentTimeMillis()
            if (now - lastRenewAttemptAt < 60_000) return false
            lastRenewAttemptAt = now
            val fresh = runCatching { renewWebToken(cookie) }.getOrNull() ?: return false
            if (store.cookie.value != cookie) return false // signed out meanwhile
            store.saveCookie(fresh)
            return true
        } finally {
            renewMutex.unlock()
        }
    }

    private fun execute(url: String, bearerToken: String? = null): Pair<Int, String> {
        val cookie = store.cookie.value
        val request = Request.Builder().url(url)
            .header("User-Agent", RedditWeb.USER_AGENT)
            .header("Accept", "application/json")
            .apply {
                if (bearerToken != null) {
                    header("Authorization", "Bearer $bearerToken")
                } else if (cookie != null) {
                    header("Cookie", cookie)
                }
            }
            .build()
        HttpClient.newCall(request).execute().use { response ->
            return response.code to response.body?.string().orEmpty()
        }
    }

    private fun renewWebToken(cookieHeader: String): String? {
        // Reddit only issues a token to a request that does not carry one.
        var cookie = withCookie(cookieHeader, "token_v2", null)
        fun request(url: String) = Request.Builder().url(url)
            .header("Cookie", cookie)
            .header("User-Agent", RedditWeb.USER_AGENT)
        try {
            HttpClient.newCall(request("${RedditWeb.BASE}/").head().build()).execute().use { res ->
                cookie = mergeSetCookies(cookie, res.headers("Set-Cookie"))
            }
            val proxy = request("${RedditWeb.BASE}/svc/shreddit/graphql")
                .header("Accept", "application/json")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            HttpClient.newCall(proxy).execute().use { res ->
                cookie = mergeSetCookies(cookie, res.headers("Set-Cookie"))
            }
        } catch (_: IOException) {
            return null
        }
        // The page renews reddit_session too: it must stay the same account.
        if (sessionAccount(cookie) != sessionAccount(cookieHeader)) return null
        return if (needsNewToken(cookie)) null else cookie
    }

    private companion object {
        const val TAG = "GraceReddit"

        val JSON_TYPE = "application/json".toMediaType()

        val HttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            // A hard per-call cap: without it a trickling response can hold a
            // request (and the token-renew mutex) indefinitely.
            .callTimeout(20, TimeUnit.SECONDS)
            .build()

        // Persisted app GraphQL operations (hashes Reddit already knows), as
        // Ilay for Reddit runs them.
        const val GQL_HOME_FEED = "03d0ec0f2674005fe6c9777f952bd063ea2236527794344d4579fec8a669bea0"
        const val GQL_POSTS_BY_IDS = "b210ea1d852cdc2c25d9bff2d9fa8a406e1a968f36392798812f336694ac27f4"

        /** PostsByIds' post-fragment switches, as Reddit's app sets them. */
        val POST_FLAGS: Map<String, Boolean> = mapOf(
            "includeSubredditInPosts" to true, "includeAwards" to true, "includePostStats" to true,
            "includeCurrentUserAwards" to false, "includeStillMediaAltText" to true,
            "includeExtraStillResolutions" to true, "includeExtendedVideoAsset" to false,
            "includePlaybackMp4s" to true, "includeMuxedMp4s" to true, "includeDevvitData" to true,
            "includeCommunityStatus" to true, "includeIsModRemovedContentReadAllowed" to true,
            "includeVideoPlaybackInComments" to false, "includeSubredditBackgroundColor" to true,
            "includeOverlayData" to true, "includeCtaEnrichedPageTitle" to true, "includePlaCards" to true,
            "includePlaCardThumbnail" to false, "includeWebviewPrefetchField" to true,
            "includeAdBrowserDestinationField" to true, "includeCollectionsHeroCard" to true,
            "includeGalleryAdUrl" to true, "includeCtaMediaColor" to true,
            "includeFollowedForNotificationsStatus" to true, "includePredictedRemovalReasons" to true,
            "includeRedditHandleInfo" to true, "includeVerificationStatus" to true,
            "skipModerationInfo" to false, "includeIsReceivingPostReplies" to false,
            "includeIsActiveComments" to true, "includeMediaSynthesis" to true,
            "skipRedditPlayPlaybackMp4s" to true, "includeLinkPreviewTitle" to false,
        )
    }
}

/** The value of cookie [name] in a Cookie header. */
internal fun cookieValue(header: String, name: String): String? =
    header.split(';').map { it.trim() }
        .firstOrNull { it.startsWith("$name=") }?.substring(name.length + 1)

/** [header] with cookie [name] set to [value] (in place), or removed when [value] is null. */
internal fun withCookie(header: String, name: String, value: String?): String {
    val parts = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
    val i = parts.indexOfFirst { it.startsWith("$name=") }
    when {
        value == null -> if (i >= 0) parts.removeAt(i)
        i >= 0 -> parts[i] = "$name=$value"
        else -> parts.add("$name=$value")
    }
    return parts.joinToString("; ")
}

/** Claim [name] of a JWT (token_v2, reddit_session); null if it can't be read. */
private fun jwtClaim(jwt: String, name: String): String? = runCatching {
    val segment = jwt.split('.').getOrNull(1) ?: return null
    val payload = java.util.Base64.getUrlDecoder().decode(segment.trimEnd('='))
    JSONObject(String(payload, Charsets.UTF_8)).optString(name).takeIf { it.isNotBlank() && it != "null" }
}.getOrNull()

/** When a token_v2 JWT expires (epoch millis); null if it can't be read. */
private fun tokenExpiry(token: String): Long? =
    jwtClaim(token, "exp")?.toDoubleOrNull()?.let { (it * 1000).toLong() }

/** The account (t2_…) [cookieHeader]'s reddit_session belongs to, if readable. */
private fun sessionAccount(cookieHeader: String): String? =
    cookieValue(cookieHeader, "reddit_session")?.let { jwtClaim(it, "sub") }

/** Whether [cookieHeader]'s token_v2 is missing or expires within 5 minutes. */
internal fun needsNewToken(cookieHeader: String, now: Long = System.currentTimeMillis()): Boolean {
    val expiry = cookieValue(cookieHeader, "token_v2")?.let(::tokenExpiry)
    return expiry == null || expiry < now + 5 * 60_000
}

/** [header] with the cookies a response's Set-Cookie headers set (a deleted or emptied cookie is left out). */
internal fun mergeSetCookies(header: String, setCookies: List<String>): String {
    var out = header
    for (sc in setCookies) {
        val pair = sc.substringBefore(';')
        val i = pair.indexOf('=')
        if (i <= 0) continue
        val value = pair.substring(i + 1).trim()
        val gone = value.isEmpty() || sc.lowercase().contains("max-age=0")
        out = withCookie(out, pair.substring(0, i).trim(), if (gone) null else value)
    }
    return out
}

package com.galaxyrio.gracelauncher.data

import org.json.JSONObject

/** The package that hosts Google Discover and its launcher overlay service. */
const val GoogleAppPackage = "com.google.android.googlequicksearchbox"

/** Undocumented Launcher3 protocol used by Pixel, Lawnchair, Nova and other launchers. */
const val WindowOverlayAction = "com.android.launcher3.WINDOW_OVERLAY"

/** Where the page left of HOME gets its stories. */
enum class FeedSource {
    /** Native overlay when a provider actually attaches; otherwise the built-in web feed. */
    Automatic,
    /** Native overlay only, using the provider chosen below. */
    GoogleApp,
    /** Google's mobile web Discover inside Grace. No other app has to provide it. */
    Web,
    /** Reddit posts from the signed-in user's subreddits, fetched natively from reddit.com. */
    Reddit,
}

/** Reddit listing order, switched from the feed header. */
enum class RedditSort(val path: String) {
    Best("best"), Hot("hot"), New("new"),
}

/** What happens to Reddit posts the user has opened. */
enum class RedditReadMode {
    /** Every post looks the same. */
    Show,
    /** Opened posts are dimmed. */
    GrayOut,
    /** Opened posts leave the feed. */
    Hide,
}

/** What fills the feed page behind its content. */
enum class FeedBackground {
    /** The usual wallpaper treatment, as on HOME. */
    Theme,
    /** The theme background colour, fully opaque. */
    Solid,
    /** The theme background colour at [FeedSettings.backgroundOpacityPercent] over the wallpaper. */
    Translucent,
}

/**
 * The feed is the page left of HOME, mirroring Pixel Launcher's Discover.
 * Native providers are ordinary apps exposing [WindowOverlayAction]: the launcher binds
 * to them and relays the swipe. The built-in source instead renders Google's mobile web
 * feed in a WebView, for devices where the Google app refuses third-party launchers.
 */
data class FeedSettings(
    val enabled: Boolean = false,
    val swipeToOpen: Boolean = true,
    val source: FeedSource = FeedSource.Automatic,
    /** null follows the first installed provider. */
    val providerPackage: String? = null,
    val background: FeedBackground = FeedBackground.Theme,
    /** Opacity of [FeedBackground.Solid]/[FeedBackground.Translucent], 10..100. */
    val backgroundOpacityPercent: Int = 85,
    /** Whether the floating Grace button appears while the feed page is open. */
    val showGraceButton: Boolean = true,
    /** Grace button gestures used only on the feed page; null follows the main Grace button. */
    val graceButton: GraceButtonSettings? = null,
    val redditSort: RedditSort = RedditSort.Best,
    val redditReadMode: RedditReadMode = RedditReadMode.Show,
    /** Feed header title size, percent of the default (100) — 125 out of the box. */
    val redditHeaderTextSizePercent: Int = 125,
) {
    fun encode(): String = JSONObject().put("enabled", enabled).put("swipeToOpen", swipeToOpen)
        .put("source", source.name)
        .put("providerPackage", providerPackage ?: JSONObject.NULL)
        .put("background", background.name)
        .put("backgroundOpacityPercent", backgroundOpacityPercent.coerceIn(10, 100))
        .put("showGraceButton", showGraceButton)
        .put("graceButton", graceButton?.let { JSONObject(it.encode()) } ?: JSONObject.NULL)
        .put("redditSort", redditSort.name)
        .put("redditReadMode", redditReadMode.name)
        .put("redditHeaderTextSizePercent", redditHeaderTextSizePercent.coerceIn(80, 200))
        .toString()

    companion object {
        fun decode(json: String?): FeedSettings = runCatching {
            val data = JSONObject(json ?: "{}")
            FeedSettings(
                enabled = data.optBoolean("enabled", false),
                swipeToOpen = data.optBoolean("swipeToOpen", true),
                source = FeedSource.entries.firstOrNull { it.name == data.optString("source") }
                    ?: FeedSource.Automatic,
                providerPackage = data.optString("providerPackage").takeIf { it.isNotBlank() && it != "null" },
                background = FeedBackground.entries.firstOrNull { it.name == data.optString("background") }
                    ?: FeedBackground.Theme,
                backgroundOpacityPercent = data.optInt("backgroundOpacityPercent", 85).coerceIn(10, 100),
                showGraceButton = data.optBoolean("showGraceButton", true),
                graceButton = data.optJSONObject("graceButton")?.let { GraceButtonSettings.decode(it.toString()) },
                redditSort = RedditSort.entries.firstOrNull { it.name == data.optString("redditSort") }
                    ?: RedditSort.Best,
                redditReadMode = RedditReadMode.entries.firstOrNull { it.name == data.optString("redditReadMode") }
                    ?: RedditReadMode.Show,
                redditHeaderTextSizePercent = data.optInt("redditHeaderTextSizePercent", 125).coerceIn(80, 200),
            )
        }.getOrDefault(FeedSettings())
    }
}

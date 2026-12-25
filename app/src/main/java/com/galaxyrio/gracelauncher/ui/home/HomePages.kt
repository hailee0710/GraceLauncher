package com.galaxyrio.gracelauncher.ui.home

/**
 * Page indices of the home pager. The feed sits left of HOME and the widget screen right,
 * so indices shift whenever a side page is enabled.
 */
internal data class HomePages(val feed: Boolean, val widgets: Boolean) {
    val feedIndex: Int? get() = if (feed) 0 else null
    val homeIndex: Int get() = if (feed) 1 else 0
    val widgetIndex: Int? get() = if (widgets) homeIndex + 1 else null
    val count: Int get() = homeIndex + 1 + if (widgets) 1 else 0

    fun isFeed(page: Int): Boolean = feedIndex == page
    fun isHome(page: Int): Boolean = page == homeIndex
    fun isWidget(page: Int): Boolean = widgetIndex == page

    /**
     * Launcher3's overlay progress: 1 means the feed is fully open, 0 means HOME is visible.
     * Widget pages keep the feed closed.
     */
    fun progress(page: Int, offset: Float): Float = (homeIndex - (page + offset)).coerceIn(0f, 1f)
}

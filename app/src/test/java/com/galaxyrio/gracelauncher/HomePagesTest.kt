package com.galaxyrio.gracelauncher

import com.galaxyrio.gracelauncher.ui.home.HomePages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePagesTest {
    @Test fun withoutSidePagesHomeIsTheOnlyPage() {
        val pages = HomePages(feed = false, widgets = false)
        assertEquals(0, pages.homeIndex)
        assertEquals(1, pages.count)
        assertNull(pages.feedIndex)
        assertNull(pages.widgetIndex)
    }

    @Test fun feedGoesLeftOfHome() {
        val pages = HomePages(feed = true, widgets = false)
        assertEquals(0, pages.feedIndex)
        assertEquals(1, pages.homeIndex)
        assertEquals(2, pages.count)
        assertTrue(pages.isFeed(0))
        assertTrue(pages.isHome(1))
    }

    @Test fun widgetScreenStaysRightOfHome() {
        val pages = HomePages(feed = false, widgets = true)
        assertEquals(0, pages.homeIndex)
        assertEquals(1, pages.widgetIndex)
        assertEquals(2, pages.count)
    }

    @Test fun bothSidePagesKeepFeedHomeWidgetOrder() {
        val pages = HomePages(feed = true, widgets = true)
        assertEquals(0, pages.feedIndex)
        assertEquals(1, pages.homeIndex)
        assertEquals(2, pages.widgetIndex)
        assertEquals(3, pages.count)
    }

    @Test fun progressMatchesLauncher3OverlayConvention() {
        val pages = HomePages(feed = true, widgets = true)
        assertEquals(0f, pages.progress(pages.homeIndex, 0f))
        assertEquals(1f, pages.progress(0, 0f))
        assertEquals(0.5f, pages.progress(0, 0.5f))
        // Widget pages never open the feed.
        assertEquals(0f, pages.progress(2, 0f))
    }
}

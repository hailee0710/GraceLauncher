package com.galaxyrio.gracelauncher

import com.galaxyrio.gracelauncher.ui.home.isFeedSwipeTowardHome
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedSwipeTest {
    private val slop = 16f

    @Test fun ltrLeftSwipeReturnsHome() {
        assertTrue(isFeedSwipeTowardHome(dx = -40f, dy = 0f, rtl = false, slop = slop))
        assertTrue(isFeedSwipeTowardHome(dx = -40f, dy = 30f, rtl = false, slop = slop))
    }

    @Test fun ltrRightSwipeIsNotTowardHome() {
        assertFalse(isFeedSwipeTowardHome(dx = 40f, dy = 0f, rtl = false, slop = slop))
    }

    @Test fun rtlMirrorsTheDirection() {
        assertTrue(isFeedSwipeTowardHome(dx = 40f, dy = 0f, rtl = true, slop = slop))
        assertFalse(isFeedSwipeTowardHome(dx = -40f, dy = 0f, rtl = true, slop = slop))
    }

    @Test fun tapsAndVerticalDragsPassThrough() {
        assertFalse(isFeedSwipeTowardHome(dx = -10f, dy = 0f, rtl = false, slop = slop))
        assertFalse(isFeedSwipeTowardHome(dx = -20f, dy = 60f, rtl = false, slop = slop))
    }
}

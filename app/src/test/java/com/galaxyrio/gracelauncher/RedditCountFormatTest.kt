package com.galaxyrio.gracelauncher

import com.galaxyrio.gracelauncher.ui.home.formatRedditCount
import org.junit.Assert.assertEquals
import org.junit.Test

class RedditCountFormatTest {
    @Test fun formatsPlainCounts() {
        assertEquals("0", formatRedditCount(0))
        assertEquals("999", formatRedditCount(999))
    }

    @Test fun formatsThousandsAndMillions() {
        assertEquals("1k", formatRedditCount(1_000))
        assertEquals("1.2k", formatRedditCount(1_234))
        assertEquals("1m", formatRedditCount(1_000_000))
        assertEquals("3.4m", formatRedditCount(3_400_000))
    }

    @Test fun keepsTheSignOfNegativeScores() {
        assertEquals("-523", formatRedditCount(-523))
        assertEquals("-1.5k", formatRedditCount(-1_500))
    }
}

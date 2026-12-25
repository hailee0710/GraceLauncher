package com.galaxyrio.gracelauncher

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.galaxyrio.gracelauncher.data.FeedBackground
import com.galaxyrio.gracelauncher.data.FeedSettings
import com.galaxyrio.gracelauncher.data.FeedSource
import com.galaxyrio.gracelauncher.data.GraceButtonAction
import com.galaxyrio.gracelauncher.data.RedditReadMode
import com.galaxyrio.gracelauncher.data.RedditSort
import com.galaxyrio.gracelauncher.data.GraceButtonSettings
import com.galaxyrio.gracelauncher.data.GraceButtonTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeedSettingsTest {
    @Test fun missingJsonKeepsTheFeedOff() {
        assertEquals(FeedSettings(), FeedSettings.decode(null))
    }

    @Test fun roundTripsSwitchesSourceAndProvider() {
        val settings = FeedSettings(
            enabled = true,
            swipeToOpen = false,
            source = FeedSource.Web,
            providerPackage = "com.example.feed",
        )
        assertEquals(settings, FeedSettings.decode(settings.encode()))
    }

    @Test fun roundTripsRedditSource() {
        val settings = FeedSettings(enabled = true, source = FeedSource.Reddit)
        assertEquals(settings, FeedSettings.decode(settings.encode()))
    }

    @Test fun roundTripsBackgroundAndFeedGraceButton() {
        val settings = FeedSettings(
            background = FeedBackground.Translucent,
            backgroundOpacityPercent = 60,
            showGraceButton = false,
            graceButton = GraceButtonSettings(tap = GraceButtonTarget(GraceButtonAction.Settings)),
        )
        assertEquals(settings, FeedSettings.decode(settings.encode()))
    }

    @Test fun roundTripsRedditSortAndReadMode() {
        val settings = FeedSettings(
            redditSort = RedditSort.New,
            redditReadMode = RedditReadMode.Hide,
            redditHeaderTextSizePercent = 160,
        )
        assertEquals(settings, FeedSettings.decode(settings.encode()))
    }

    @Test fun unknownSourceFallsBackToAutomatic() {
        val decoded = FeedSettings.decode("""{"enabled":true,"source":"future","providerPackage":null}""")
        assertEquals(FeedSource.Automatic, decoded.source)
    }

    @Test fun blankProviderFallsBackToAutomaticDiscovery() {
        val decoded = FeedSettings.decode(FeedSettings(providerPackage = "com.example.feed").encode()
            .replace("com.example.feed", ""))
        assertNull(decoded.providerPackage)
    }

    @Test fun malformedJsonKeepsDefaults() {
        assertEquals(FeedSettings(), FeedSettings.decode("not json"))
    }
}

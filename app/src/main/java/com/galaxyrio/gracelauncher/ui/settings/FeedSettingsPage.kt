package com.galaxyrio.gracelauncher.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.galaxyrio.gracelauncher.R
import com.galaxyrio.gracelauncher.data.FeedBackground
import com.galaxyrio.gracelauncher.data.FeedSource
import com.galaxyrio.gracelauncher.data.RedditReadMode
import com.galaxyrio.gracelauncher.platform.FeedOverlayClient
import com.galaxyrio.gracelauncher.platform.RedditReadStore
import com.galaxyrio.gracelauncher.platform.RedditSessionStore
import com.galaxyrio.gracelauncher.platform.expireRedditWebCookies
import com.galaxyrio.gracelauncher.ui.LauncherActions
import com.galaxyrio.gracelauncher.ui.LauncherUiState
import com.galaxyrio.gracelauncher.ui.home.RedditLoginDialog
import com.galaxyrio.gracelauncher.ui.home.clearFeedWebSignIn

@Composable
internal fun FeedSettingsPage(uiState: LauncherUiState, actions: LauncherActions, onBack: () -> Unit, navigate: (SettingsPage) -> Unit) {
    val settings = uiState.settings.feed
    val context = LocalContext.current
    val providers = remember(context) { FeedOverlayClient.providers(context) }
    val labels = remember(context, providers) {
        providers.associateWith { packageName ->
            runCatching {
                val manager = context.packageManager
                manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
            }.getOrDefault(packageName)
        }
    }
    val selected = settings.providerPackage?.takeIf { it in providers } ?: providers.firstOrNull()
    val redditStore = remember(context) { RedditSessionStore.get(context) }
    val redditUsername by redditStore.username.collectAsStateWithLifecycle()
    val redditSignedIn by redditStore.cookie.collectAsStateWithLifecycle()
    var showRedditLogin by remember { mutableStateOf(false) }
    SettingsScaffold(stringResource(R.string.settings_feed_screen), "feed_screen_settings", onBack) { padding ->
        SettingsList(padding) {
            item {
                SettingsFeatureBanner(stringResource(R.string.feed_enable), settings.enabled, "feed_enabled") { enabled ->
                    actions.updateSettings { it.copy(feed = it.feed.copy(enabled = enabled)) }
                }
            }
            item {
                SettingsToggleItem(stringResource(R.string.feed_swipe), null, settings.swipeToOpen,
                    0, 1, "feed_swipe") { enabled ->
                    actions.updateSettings { it.copy(feed = it.feed.copy(swipeToOpen = enabled)) }
                }
            }
            item { SettingsHeading(stringResource(R.string.feed_source)) }
            val sources = listOf(
                FeedSource.Automatic to R.string.feed_source_automatic,
                FeedSource.GoogleApp to R.string.feed_source_google_app,
                FeedSource.Web to R.string.feed_source_web,
                FeedSource.Reddit to R.string.feed_source_reddit,
            )
            sources.forEachIndexed { index, (source, title) ->
                item {
                    SettingsActionItem(stringResource(title), stringResource(when (source) {
                        FeedSource.Automatic -> R.string.feed_source_automatic_summary
                        FeedSource.GoogleApp -> R.string.feed_source_google_app_summary
                        FeedSource.Web -> R.string.feed_source_web_summary
                        FeedSource.Reddit -> R.string.feed_source_reddit_summary
                    }), index, sources.size, "feed_source:${source.name}",
                        leading = { RadioButton(settings.source == source, onClick = null) },
                    ) {
                        actions.updateSettings { it.copy(feed = it.feed.copy(source = source)) }
                    }
                }
            }
            if (settings.source == FeedSource.Web) {
                item {
                    Text(stringResource(R.string.feed_web_note), Modifier.padding(start = 4.dp, end = 4.dp, top = 16.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (settings.source == FeedSource.Reddit) {
                item {
                    Text(
                        redditUsername?.let { stringResource(R.string.feed_reddit_signed_in, it) }
                            ?: stringResource(R.string.feed_reddit_signed_out),
                        Modifier.padding(start = 4.dp, end = 4.dp, top = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item {
                    val signedIn = redditSignedIn != null
                    SettingsActionItem(
                        stringResource(if (signedIn) R.string.feed_reddit_sign_out else R.string.feed_reddit_sign_in),
                        stringResource(if (signedIn) R.string.feed_reddit_sign_out_summary else R.string.feed_reddit_sign_in_summary),
                        0, 1, if (signedIn) "feed_reddit_sign_out" else "feed_reddit_sign_in",
                    ) {
                        if (signedIn) {
                            redditStore.clear()
                            expireRedditWebCookies()
                        } else {
                            showRedditLogin = true
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.feed_reddit_note), Modifier.padding(start = 4.dp, end = 4.dp, top = 16.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item { SettingsHeading(stringResource(R.string.feed_reddit_section)) }
                val readModes = listOf(
                    RedditReadMode.Show to R.string.feed_reddit_read_show,
                    RedditReadMode.GrayOut to R.string.feed_reddit_read_gray,
                    RedditReadMode.Hide to R.string.feed_reddit_read_hide,
                )
                readModes.forEachIndexed { index, (mode, title) ->
                    item {
                        SettingsActionItem(stringResource(title), stringResource(when (mode) {
                            RedditReadMode.Show -> R.string.feed_reddit_read_show_summary
                            RedditReadMode.GrayOut -> R.string.feed_reddit_read_gray_summary
                            RedditReadMode.Hide -> R.string.feed_reddit_read_hide_summary
                        }), index, readModes.size, "feed_reddit_read:${mode.name}",
                            leading = { RadioButton(settings.redditReadMode == mode, onClick = null) },
                        ) {
                            actions.updateSettings { it.copy(feed = it.feed.copy(redditReadMode = mode)) }
                        }
                    }
                }
                item {
                    SettingsActionItem(stringResource(R.string.feed_reddit_clear_read),
                        stringResource(R.string.feed_reddit_clear_read_summary),
                        0, 1, "feed_reddit_clear_read") { RedditReadStore.get(context).clear() }
                }
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Row {
                            Text(
                                stringResource(R.string.feed_reddit_header_size),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(R.string.feed_background_opacity_value, settings.redditHeaderTextSizePercent),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Slider(
                            value = settings.redditHeaderTextSizePercent.toFloat(),
                            onValueChange = { value ->
                                actions.updateSettings {
                                    it.copy(feed = it.feed.copy(
                                        redditHeaderTextSizePercent = value.toInt().coerceIn(80, 200)))
                                }
                            },
                            valueRange = 80f..200f,
                            modifier = Modifier.fillMaxWidth().testTag("feed_reddit_header_size"),
                        )
                    }
                }
            } else {
                item { SettingsHeading(stringResource(R.string.feed_provider)) }
                if (providers.isEmpty()) {
                    item {
                        Text(stringResource(R.string.feed_no_providers), Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else providers.forEachIndexed { index, packageName ->
                    item {
                        SettingsActionItem(labels[packageName] ?: packageName, packageName, index, providers.size,
                            "feed_provider:$packageName",
                            leading = { RadioButton(selected == packageName, onClick = null) },
                        ) {
                            actions.updateSettings {
                                it.copy(feed = it.feed.copy(
                                    source = if (it.feed.source == FeedSource.Automatic) FeedSource.Automatic else FeedSource.GoogleApp,
                                    providerPackage = packageName,
                                ))
                            }
                        }
                    }
                }
                item {
                    Text(stringResource(R.string.feed_provider_note), Modifier.padding(start = 4.dp, end = 4.dp, top = 16.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { SettingsHeading(stringResource(R.string.feed_background)) }
            val backgrounds = listOf(
                FeedBackground.Theme to R.string.feed_background_theme,
                FeedBackground.Solid to R.string.feed_background_solid,
                FeedBackground.Translucent to R.string.feed_background_translucent,
            )
            backgrounds.forEachIndexed { index, (background, title) ->
                item {
                    SettingsActionItem(stringResource(title), stringResource(when (background) {
                        FeedBackground.Theme -> R.string.feed_background_theme_summary
                        FeedBackground.Solid -> R.string.feed_background_solid_summary
                        FeedBackground.Translucent -> R.string.feed_background_translucent_summary
                    }), index, backgrounds.size, "feed_background:${background.name}",
                        leading = { RadioButton(settings.background == background, onClick = null) },
                    ) {
                        actions.updateSettings { it.copy(feed = it.feed.copy(background = background)) }
                    }
                }
            }
            if (settings.background == FeedBackground.Translucent) {
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Row {
                            Text(
                                stringResource(R.string.feed_background_opacity),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                stringResource(R.string.feed_background_opacity_value, settings.backgroundOpacityPercent),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Slider(
                            value = settings.backgroundOpacityPercent.toFloat(),
                            onValueChange = { value ->
                                actions.updateSettings {
                                    it.copy(feed = it.feed.copy(
                                        backgroundOpacityPercent = value.toInt().coerceIn(10, 100)))
                                }
                            },
                            valueRange = 10f..100f,
                            modifier = Modifier.fillMaxWidth().testTag("feed_background_opacity"),
                        )
                    }
                }
            }
            item { SettingsHeading(stringResource(R.string.feed_grace_button_section)) }
            item {
                SettingsToggleItem(stringResource(R.string.feed_grace_button_show), null,
                    settings.showGraceButton, 0, 1, "feed_grace_button_show") { enabled ->
                    actions.updateSettings { it.copy(feed = it.feed.copy(showGraceButton = enabled)) }
                }
            }
            item {
                SettingsActionItem(stringResource(R.string.feed_grace_button_actions),
                    stringResource(
                        if (settings.graceButton != null) R.string.feed_grace_button_actions_separate
                        else R.string.feed_grace_button_actions_follow),
                    0, 1, "feed_grace_button_actions") { navigate(SettingsPage.FeedGraceButton) }
            }
            item {
                SettingsActionItem(stringResource(R.string.feed_clear_sign_in), stringResource(R.string.feed_clear_sign_in_summary),
                    0, 1, "feed_clear_sign_in") { clearFeedWebSignIn() }
            }
            relatedSettings(navigate,
                SettingsPage.WidgetScreen to R.string.widget_screen_title,
                SettingsPage.GraceButton to R.string.settings_grace_button,
                SettingsPage.HomeScreen to R.string.settings_home_screen,
            )
        }
    }
    if (showRedditLogin) {
        RedditLoginDialog(onDismiss = { showRedditLogin = false })
    }
}

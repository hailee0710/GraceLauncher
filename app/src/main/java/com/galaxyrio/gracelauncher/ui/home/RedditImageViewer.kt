package com.galaxyrio.gracelauncher.ui.home

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage

/**
 * Full-screen image viewer layered over the post popup: pinch to zoom and
 * pan, double-tap toggles zoom, single tap (unzoomed) or ✕ closes. Galleries
 * page by swiping sideways while unzoomed (the image follows the finger and
 * flips at the threshold) or with the ‹ › buttons and an index counter.
 */
@Composable
internal fun RedditImageViewer(title: String?, urls: List<String>, initialIndex: Int, onDismiss: () -> Unit) {
    if (urls.isEmpty()) return
    var index by remember { mutableIntStateOf(initialIndex.coerceIn(urls.indices)) }
    var scale by remember(index) { mutableFloatStateOf(1f) }
    var offset by remember(index) { mutableStateOf(Offset.Zero) }
    var swipeX by remember(index) { mutableFloatStateOf(0f) }
    val pageThresholdPx = with(LocalDensity.current) { 120.dp.toPx() }

    // Edge-to-edge like the post popup: black fills behind the gesture bar.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            Modifier.fillMaxSize().testTag("reddit_image_viewer"),
            color = Color.Black,
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.fillMaxSize()
                        .pointerInput(index) {
                            detectTapGestures(
                                onTap = { if (scale <= 1.01f) onDismiss() },
                                onDoubleTap = {
                                    if (scale > 1.01f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                    }
                                },
                            )
                        }
                        .pointerInput(index) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                if (scale <= 1.01f) {
                                    offset = Offset.Zero
                                    // Unzoomed sideways drags page through the set:
                                    // the image follows the finger and flips at the threshold.
                                    if (urls.size > 1) {
                                        swipeX += pan.x
                                        if (swipeX < -pageThresholdPx) {
                                            index = (index + 1) % urls.size
                                        } else if (swipeX > pageThresholdPx) {
                                            index = (index - 1 + urls.size) % urls.size
                                        }
                                    }
                                } else {
                                    swipeX = 0f
                                    offset += pan
                                }
                            }
                        }
                        .pointerInput(index) {
                            // A drag that never reached the threshold snaps back on release.
                            awaitPointerEventScope {
                                while (true) {
                                    if (awaitPointerEvent().type == PointerEventType.Release) swipeX = 0f
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = urls[index],
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x + swipeX
                            translationY = offset.y
                        },
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().testTag("reddit_image_close"),
                ) {
                    Text("✕", color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                }
                if (urls.size > 1) {
                    Row(
                        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp)
                            .testTag("reddit_image_pager"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        TextButton(
                            onClick = { index = (index - 1 + urls.size) % urls.size },
                            modifier = Modifier.testTag("reddit_image_prev"),
                        ) {
                            Text("‹", color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                        }
                        Text(
                            "${index + 1}/${urls.size}",
                            color = Color.White,
                            modifier = Modifier.testTag("reddit_image_index"),
                        )
                        TextButton(
                            onClick = { index = (index + 1) % urls.size },
                            modifier = Modifier.testTag("reddit_image_next"),
                        ) {
                            Text("›", color = Color.White, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
        }
    }
}

package com.galaxyrio.gracelauncher.ui.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.galaxyrio.gracelauncher.platform.RedditMediaKind
import com.galaxyrio.gracelauncher.platform.RedditPost

/**
 * A post's media as shown in the feed and the detail popup: the poster/first
 * image, with a centred play button over video-like posts. Tapping play
 * swaps in an inline player looping GIFs; embedded third-party video (no
 * direct file) opens externally through [onPlay].
 */
@Composable
internal fun RedditMediaView(
    post: RedditPost,
    playing: Boolean,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
    /** Tapping a still image opens the full-size viewer (popup only). */
    onImageClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val ratio = if (post.imageWidth != null && post.imageHeight != null && post.imageHeight > 0) {
        (post.imageWidth.toFloat() / post.imageHeight).coerceIn(0.6f, 2f)
    } else {
        16f / 9f
    }
    val playableUrl = post.videoUrl.takeIf {
        post.mediaKind == RedditMediaKind.Video || post.mediaKind == RedditMediaKind.Gif
    }
    val hasPlayButton = playableUrl != null || post.mediaKind == RedditMediaKind.ExternalVideo
    Box(
        modifier.fillMaxWidth().aspectRatio(ratio)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (onImageClick != null && post.mediaKind == RedditMediaKind.Image) {
                    Modifier.clickable(onClick = onImageClick)
                } else {
                    Modifier
                },
            ),
    ) {
        if (playing && playableUrl != null) {
            InlineVideoPlayer(context, playableUrl, post.mediaKind == RedditMediaKind.Gif, Modifier.fillMaxSize())
        } else {
            val image = post.imageUrl
            if (!image.isNullOrBlank()) {
                AsyncImage(
                    model = image,
                    contentDescription = post.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (hasPlayButton) {
                PlayButton(post.id, onPlay, Modifier.align(Alignment.Center))
            }
        }
        if (post.mediaKind == RedditMediaKind.Gallery && post.galleryUrls.size > 1) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
            ) {
                Text(
                    "▣ ${post.galleryUrls.size}",
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun PlayButton(postId: String, onPlay: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.55f),
        modifier = modifier.clickable(onClick = onPlay),
    ) {
        Text(
            "▶",
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        )
    }
}

@Composable
private fun InlineVideoPlayer(context: Context, url: String, loop: Boolean, modifier: Modifier = Modifier) {
    val player = remember(url, loop) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(url))
            repeatMode = if (loop) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            playWhenReady = true
            prepare()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> player.pause()
                Lifecycle.Event.ON_RESUME -> player.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }
    AndroidView(
        factory = { factoryContext ->
            PlayerView(factoryContext).apply {
                this.player = player
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        },
        modifier = modifier,
    )
}

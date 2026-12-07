package online.hcraft.hvlog.ui.common

import android.net.Uri
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import online.hcraft.hvlog.R
import java.io.File

internal fun mediaItem(
    path: String,
    id: String = path,
    startMs: Long = 0L,
    endMs: Long? = null,
): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(if (path.startsWith('/')) Uri.fromFile(File(path)) else Uri.parse(path))
    .setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(startMs)
            .apply { endMs?.let { setEndPositionMs(it) } }
            .build(),
    )
    .build()

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoPreview(
    items: List<MediaItem>,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    selectionRevision: Int = 0,
    autoplay: Boolean = false,
    repeat: Boolean = false,
    muted: Boolean = false,
    onItemChanged: (String?) -> Unit = {},
    overlay: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val notify by rememberUpdatedState(onItemChanged)
    val player = remember(context) { ExoPlayer.Builder(context).build() }
    var playbackFailed by remember { mutableStateOf(false) }

    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                notify(mediaItem?.mediaId)
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackFailed = true
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }

    LaunchedEffect(player, items) {
        playbackFailed = false
        val currentId = player.currentMediaItem?.mediaId
        val index = items.indexOfFirst { it.mediaId == (currentId ?: selectedId) }.coerceAtLeast(0)
        val keepPlaying = player.playWhenReady
        val firstLoad = player.mediaItemCount == 0
        if (items.isEmpty()) {
            player.clearMediaItems()
        } else {
            player.setMediaItems(items, index, 0)
            player.prepare()
            player.playWhenReady = if (firstLoad) autoplay else keepPlaying
        }
    }
    LaunchedEffect(player, selectedId, selectionRevision) {
        val index = items.indexOfFirst { it.mediaId == selectedId }
        if (index >= 0 && index < player.mediaItemCount) player.seekToDefaultPosition(index)
    }
    LaunchedEffect(player, repeat, muted) {
        player.repeatMode = if (repeat) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        player.volume = if (muted) 0f else 1f
    }

    Box(
        modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
            .background(Color.Black),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = {
                (LayoutInflater.from(it).inflate(R.layout.vlog_video_preview, null) as PlayerView).apply {
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                }
            },
            update = { view -> if (view.player !== player) view.player = player },
            onRelease = { it.player = null },
        )
        overlay()
        if (playbackFailed) {
            Text(
                "Não foi possível reproduzir o vídeo.",
                Modifier.align(Alignment.Center).background(Color.Black).padding(8.dp),
                color = Color.White,
            )
        }
    }
}

package online.hcraft.hvlog.ui.common

import android.net.Uri
import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import online.hcraft.hvlog.R
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.StudioMuted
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
    showSeekBar: Boolean = false,
    onItemChanged: (String?) -> Unit = {},
    overlay: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val notify by rememberUpdatedState(onItemChanged)
    val player = remember(context) { ExoPlayer.Builder(context).build() }
    var playbackFailed by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(autoplay) }
    var isDragging by remember { mutableStateOf(false) }
    var sliderPos by remember { mutableFloatStateOf(0f) }
    var durationMs by remember { mutableLongStateOf(0L) }

    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                notify(mediaItem?.mediaId)
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val dur = player.duration
                if (dur > 0L && dur != C.TIME_UNSET) {
                    durationMs = dur
                }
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
        isDragging = false
        sliderPos = 0f
        durationMs = 0L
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
    LaunchedEffect(player, showSeekBar, isPlaying, isDragging) {
        if (!showSeekBar) return@LaunchedEffect
        val dur = player.duration
        if (dur > 0L && dur != C.TIME_UNSET) {
            durationMs = dur
        }
        if (!isDragging) {
            sliderPos = player.currentPosition.coerceAtLeast(0L).toFloat()
        }
        while (isPlaying && !isDragging) {
            val liveDur = player.duration
            if (liveDur > 0L && liveDur != C.TIME_UNSET) {
                durationMs = liveDur
            }
            sliderPos = player.currentPosition.coerceAtLeast(0L).toFloat()
            delay(100)
        }
    }

    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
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
                        useController = !showSeekBar
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    if (view.useController == showSeekBar) view.useController = !showSeekBar
                },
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
        if (showSeekBar) {
            VideoSeekBar(
                isPlaying = isPlaying,
                sliderPos = sliderPos,
                durationMs = durationMs,
                onTogglePlay = {
                    if (player.isPlaying) {
                        player.pause()
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.seekTo(0L)
                        }
                        player.play()
                    }
                },
                onSeekChange = { newPos ->
                    isDragging = true
                    sliderPos = newPos
                },
                onSeekFinished = {
                    player.seekTo(sliderPos.toLong())
                    isDragging = false
                },
            )
        }
    }
}

@Composable
private fun VideoSeekBar(
    isPlaying: Boolean,
    sliderPos: Float,
    durationMs: Long,
    onTogglePlay: () -> Unit,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit,
) {
    val maxRange = durationMs.coerceAtLeast(1L).toFloat()
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(onClick = onTogglePlay) {
            Icon(
                imageVector = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (isPlaying) "Pausar" else "Reproduzir",
            )
        }
        Slider(
            value = sliderPos.coerceIn(0f, maxRange),
            onValueChange = onSeekChange,
            onValueChangeFinished = onSeekFinished,
            valueRange = 0f..maxRange,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "${durationLabel(sliderPos.toLong())} / ${durationLabel(durationMs)}",
            style = CameraDigits,
            color = StudioMuted,
        )
    }
}

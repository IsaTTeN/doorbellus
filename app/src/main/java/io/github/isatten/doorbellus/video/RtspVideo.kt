package io.github.isatten.doorbellus.video

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

/** What the RTSP view is doing, for the UI to show. */
sealed interface RtspStatus {
    data object Connecting : RtspStatus
    /** First frame on screen; [startupMs] = time from connect to first frame. */
    data class Playing(val startupMs: Long) : RtspStatus
    data class Error(val message: String) : RtspStatus
}

/**
 * Live RTSP view of the doorbell, tuned for low latency. Reconnects by itself
 * after an error. The codec is not fixed: whatever the doorbell sends (H.264
 * today, H.265 later) is played if the phone can decode it.
 */
@OptIn(UnstableApi::class)
@Composable
fun RtspVideo(
    url: String,
    listen: Boolean,
    onStatus: (RtspStatus) -> Unit,
    modifier: Modifier = Modifier,
    /** Close the RTSP session but keep its last picture, freeing bandwidth for SIP video. */
    frozen: Boolean = false,
) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }

    val player = remember(url, attempt) {
        ExoPlayer.Builder(context)
            // Small buffers: start fast and stay close to real time.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(500, 2_000, 100, 200)
                    .build(),
            )
            .build()
    }

    DisposableEffect(player) {
        val startedAt = SystemClock.elapsedRealtime()
        failed = false
        onStatus(RtspStatus.Connecting)
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                onStatus(RtspStatus.Playing(SystemClock.elapsedRealtime() - startedAt))
            }

            override fun onPlayerError(error: PlaybackException) {
                onStatus(RtspStatus.Error(error.errorCodeName))
                failed = true
            }
        })
        player.setMediaSource(
            RtspMediaSource.Factory()
                .setForceUseRtpTcp(true) // like ffplay -rtsp_transport tcp; safer over VPN
                .createMediaSource(MediaItem.fromUri(url)),
        )
        player.playWhenReady = true
        player.prepare()
        onDispose { player.release() }
    }

    // Audio track on/off without reconnecting.
    LaunchedEffect(player, listen) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !listen)
            .build()
    }

    LaunchedEffect(player, frozen) {
        if (frozen) player.stop()
    }

    // Retry 2 s after an error.
    LaunchedEffect(failed) {
        if (failed && !frozen) {
            delay(2_000)
            attempt++
        }
    }

    AndroidView(
        modifier = modifier,
        factory = {
            PlayerView(it).apply {
                useController = false
                setKeepContentOnPlayerReset(true) // frozen: keep the last picture
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        },
        update = { it.player = player },
    )
}

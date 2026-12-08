package io.github.isatten.doorbellus.video

import android.os.SystemClock
import android.view.TextureView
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
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.util.EventLogger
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
 *
 * The picture fills the view: give it the camera's real shape with
 * [CAMERA_ASPECT]. The sub stream (352x288) is the same 16:9 scene squeezed,
 * so drawing it as-is would look taller than the SIP video (1280x720).
 */
/** Shape of the door station's picture (main and sub stream show the same 16:9 scene). */
const val CAMERA_ASPECT = 16f / 9f

@OptIn(UnstableApi::class)
@Composable
fun RtspVideo(
    url: String,
    listen: Boolean,
    onStatus: (RtspStatus) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Draw into a TextureView, which stacks like a normal view, instead of the player's
     * SurfaceView: for a camera drawn over another video (two SurfaceViews overlapping
     * have no defined order).
     */
    textureView: Boolean = false,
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
            // Player events and errors to logcat (tag EventLogger), so they reach the remote logs.
            .apply { addAnalyticsListener(EventLogger()) }
            .apply { volume = 0f } // unmuted once the screen is visible (LifecycleStartEffect)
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

    // The door's sound only while this screen is visible (it may stay alive in the background).
    LifecycleStartEffect(player) {
        player.volume = 1f
        onStopOrDispose { player.volume = 0f }
    }

    // Audio track on/off without reconnecting.
    LaunchedEffect(player, listen) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !listen)
            .build()
    }

    // Retry 2 s after an error.
    LaunchedEffect(failed) {
        if (failed) {
            delay(2_000)
            attempt++
        }
    }

    if (textureView) {
        // The picture is stretched to the view: give it the camera's shape.
        AndroidView(
            modifier = modifier,
            factory = { TextureView(it) },
            update = { player.setVideoTextureView(it) },
        )
    } else {
        AndroidView(
            modifier = modifier,
            factory = {
                PlayerView(it).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
            },
            update = { it.player = player },
        )
    }
}

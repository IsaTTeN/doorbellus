package io.github.isatten.doorbellus.video

import android.os.SystemClock
import android.view.LayoutInflater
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
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.util.EventLogger
import androidx.media3.ui.PlayerView
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/** What the RTSP view is doing, for the UI to show. */
sealed interface RtspStatus {
    data object Connecting : RtspStatus

    /** First frame on screen; [startupMs] = time from connect to first frame; the stream's format and size. */
    data class Playing(
        val startupMs: Long,
        val codec: String? = null,
        val width: Int = 0,
        val height: Int = 0,
    ) : RtspStatus
    data class Error(val message: String) : RtspStatus
}

/** Shape of the door station's picture (main and sub stream show the same 16:9 scene). */
const val CAMERA_ASPECT = 16f / 9f

/**
 * Live RTSP view of the doorbell, tuned for low latency. Reconnects by itself
 * after an error. The codec is not fixed: whatever the doorbell sends (H.264
 * today, H.265 later) is played if the phone can decode it.
 *
 * The picture fills the view: give it the camera's real shape with
 * [CAMERA_ASPECT]. The sub stream (352x288) is the same 16:9 scene squeezed,
 * so drawing it as-is would look taller than the SIP video (1280x720).
 */
@OptIn(UnstableApi::class)
@Composable
fun RtspVideo(
    url: String,
    listen: Boolean,
    onStatus: (RtspStatus) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var firstFrameShown by remember { mutableStateOf(false) }
    var soundPlayed by remember { mutableStateOf(false) }
    // The camera's sound never came (some Reolink cameras): the picture goes on without it.
    // Remembered while the app runs, so the next time the picture doesn't wait for it again.
    var soundStuck by remember(url) { mutableStateOf(url in noSound) }

    val player = remember(url, attempt) {
        ExoPlayer.Builder(context)
            // Small buffers: start fast and stay close to real time.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(
                        MIN_BUFFER_MS,
                        MAX_BUFFER_MS,
                        BUFFER_FOR_PLAYBACK_MS,
                        BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                    )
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
        firstFrameShown = false
        soundPlayed = false
        onStatus(RtspStatus.Connecting)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioPositionAdvancing(
                eventTime: AnalyticsListener.EventTime,
                playoutStartSystemTimeMs: Long,
            ) {
                soundPlayed = true
            }
        })
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameShown = true
                val format = player.videoFormat
                onStatus(
                    RtspStatus.Playing(
                        SystemClock.elapsedRealtime() - startedAt,
                        codecName(format?.sampleMimeType),
                        format?.width?.coerceAtLeast(0) ?: 0,
                        format?.height?.coerceAtLeast(0) ?: 0,
                    ),
                )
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
    LaunchedEffect(player, listen, soundStuck) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !listen || soundStuck)
            .build()
    }

    // The player keeps the picture in step with the sound: when the sound never comes, the
    // picture stops at its first image. Then it plays without the sound. Only when a sound
    // track is chosen and has never played: a picture held up by the network alone (a short
    // rebuffer) must not cost a camera its sound.
    LaunchedEffect(player, listen, firstFrameShown) {
        if (!listen || !firstFrameShown || soundStuck) return@LaunchedEffect
        val shownAt = player.currentPosition
        delay(SOUND_WAIT_MS)
        val soundChosen = player.currentTracks.groups.any {
            it.type == C.TRACK_TYPE_AUDIO && it.isSelected
        }
        if (soundChosen && !soundPlayed && player.currentPosition - shownAt < SOUND_WAIT_MS / 4) {
            Log.w(TAG, "RTSP sound never came; playing the picture without it")
            soundStuck = true
            noSound += url
        }
    }

    // Stay live. A camera with sparse key frames shows its first picture seconds after the
    // first data, and the player then stays that far behind for good. When what has arrived
    // runs ahead of what is shown, play faster until caught up.
    LaunchedEffect(player, firstFrameShown) {
        if (!firstFrameShown) return@LaunchedEffect
        var catchingUp = false
        while (true) {
            delay(CATCH_UP_CHECK_MS)
            val behind = player.bufferedPosition - player.currentPosition
            val wanted = when {
                behind > CATCH_UP_START_MS -> true
                behind < CATCH_UP_STOP_MS -> false
                else -> catchingUp
            }
            if (wanted != catchingUp) {
                catchingUp = wanted
                player.setPlaybackSpeed(if (wanted) CATCH_UP_SPEED else 1f)
                Log.i(
                    TAG,
                    if (wanted) "RTSP $behind ms behind: catching up" else "RTSP live again",
                )
            }
        }
    }

    // Retry after an error.
    LaunchedEffect(failed) {
        if (failed) {
            delay(RETRY_AFTER_MS)
            attempt++
        }
    }

    AndroidView(
        modifier = modifier,
        // From a layout: the surface type (TextureView) can only be chosen there.
        factory = {
            LayoutInflater.from(it).inflate(R.layout.rtsp_player_view, null) as PlayerView
        },
        update = { it.player = player },
    )
}

/**
 * Cameras whose sound never came, by address (in memory only: it holds the password). Shared
 * with RtspRecorder, which records missed calls.
 */
internal val noSound: MutableSet<String> = ConcurrentHashMap.newKeySet()

/** The least the player tries to keep buffered. */
private const val MIN_BUFFER_MS = 500

/** The most the player buffers before it stops loading. */
private const val MAX_BUFFER_MS = 2_000

/** What the player needs buffered to start playing, or to go on after a seek. */
private const val BUFFER_FOR_PLAYBACK_MS = 100

/** What the player needs buffered to go on after it ran out. */
private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 200

/** How long a camera that failed waits before the player tries again. */
private const val RETRY_AFTER_MS = 2_000L

/** How long the picture may wait for the camera's sound before it plays without it. */
private const val SOUND_WAIT_MS = 3_000L

/**
 * Catching up with a live camera: past this much behind, faster; under the other, normal
 * speed. A camera played live still has 0.5-1 s waiting in the player (measured on two
 * Reolink and a Dahua): stopping under that would keep it fast for good, stuttering. The
 * start stays under the load control's [MAX_BUFFER_MS], in case loading ever stops there (over
 * RTSP/TCP it doesn't: 4-7 s behind were measured).
 */
private const val CATCH_UP_START_MS = 1_800L
private const val CATCH_UP_STOP_MS = 1_200L
private const val CATCH_UP_SPEED = 2f
private const val CATCH_UP_CHECK_MS = 500L

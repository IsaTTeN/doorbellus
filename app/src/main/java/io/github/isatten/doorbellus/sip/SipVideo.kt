package io.github.isatten.doorbellus.sip

import android.view.Surface
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.pjsip.pjsua2.Call
import org.pjsip.pjsua2.OnCallMediaEventParam
import org.pjsip.pjsua2.VideoWindow
import org.pjsip.pjsua2.VideoWindowHandle
import org.pjsip.pjsua2.pjmedia_event_type
import org.pjsip.pjsua2.pjmedia_type
import org.pjsip.pjsua2.pjsua_call_media_status
import java.lang.ref.Reference

/**
 * The door station's picture inside the SIP call: its PJSIP window, drawn into the UI's
 * surface. Everything here runs on the [pjsip] thread, but for [onEvent].
 */
internal class SipVideo(
    private val pjsip: PjsipThread,
    /** The door's call in progress, if any: no other has video of ours. */
    private val currentCall: () -> Call?,
) {
    private val _videoSize = MutableStateFlow<VideoSize?>(null)

    /** See [SipEngine.videoSize]. */
    val videoSize: StateFlow<VideoSize?> = _videoSize.asStateFlow()

    private val _decodedSize = MutableStateFlow<VideoSize?>(null)

    /** See [SipEngine.decodedVideoSize]. */
    val decodedSize: StateFlow<VideoSize?> = _decodedSize.asStateFlow()

    private var videoWindow: VideoWindow? = null // the incoming SIP video's renderer
    private var videoWindowId: Int? = null // its PJSIP id (VideoWindow does not tell)
    private var surface: Surface? = null // where the UI wants it drawn

    /** Draws the video into [surface]; null takes the last one away, then calls [onDetached]. */
    fun setSurface(surface: Surface?, onDetached: () -> Unit) {
        val old = this.surface
        this.surface = surface
        if (surface == null) {
            setWindow(null)
            old?.release()
            onDetached()
        } else {
            attach()
        }
    }

    /** The UI drew the call's first picture. */
    fun rendered() {
        if (_videoSize.value != null) return
        currentCall()?.let(::dropGoneWindow)
        val size = videoWindow?.info?.size
        val w = size?.w?.toInt() ?: 0
        val h = size?.h?.toInt() ?: 0
        Log.i(TAG, "First SIP picture on screen (${w}x$h)")
        _videoSize.value = firstVideoSize(w, h)
    }

    /**
     * Hooks the incoming SIP video to the screen, once per video window (also called from
     * video events, in case the media-state callback missed it). After a network change
     * PJSIP renews the media with a new window: hook that one too.
     */
    fun start(call: Call) {
        if (currentCall() !== call) return
        dropGoneWindow(call)
        if (videoWindow != null) return
        val windowId = incomingWindowId(call) ?: return
        // A picture was already shown: this is renewed media, not the first window.
        val renewed = _videoSize.value != null
        Log.i(
            TAG,
            "SIP video stream active (window $windowId${if (renewed) ", renewed media" else ""})",
        )
        videoWindow = VideoWindow(windowId)
        videoWindowId = windowId
        try {
            attach()
        } catch (e: Exception) {
            // Not hooked: let the next media callback try again.
            videoWindow = null
            videoWindowId = null
            throw e
        }
        // Like Wadophone: ask for a key frame right away instead of waiting for the
        // next scheduled one, and again while there is still no picture. Renewed media
        // keeps the last picture's size, so then ask again regardless.
        requestKeyFrame(call)
        for (delaySec in 1L..2L) {
            pjsip.postDelayed(delaySec * 1000) {
                if (currentCall() === call && videoWindowId == windowId &&
                    (renewed || _videoSize.value == null)
                ) {
                    requestKeyFrame(call)
                }
            }
        }
    }

    /** PJSIP's id of [call]'s active incoming video window, if any. */
    private fun incomingWindowId(call: Call): Int? {
        // Keep alive while its media vector is read (see PjsipEngine's onCallMediaState).
        val ci = call.info
        // Read the id while ci is alive: vector items may point into its memory.
        val windowId = ci.media.firstOrNull {
            it.type == pjmedia_type.PJMEDIA_TYPE_VIDEO &&
                it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE &&
                it.videoIncomingWindowId >= 0
        }?.videoIncomingWindowId
        Reference.reachabilityFence(ci)
        return windowId
    }

    /**
     * Forgets our video window, without touching it, once it is no longer [call]'s:
     * PJSIP destroyed it with the old media (see [end] for why touching it aborts).
     */
    fun dropGoneWindow(call: Call) {
        if (currentCall() !== call ||
            !videoWindowGone(videoWindowId, incomingWindowId(call))
        ) {
            return
        }
        Log.i(TAG, "SIP video window $videoWindowId gone with the old media: dropped")
        videoWindow = null
        videoWindowId = null
    }

    /** SIP INFO picture_fast_update: the door station sends a key frame at once. */
    private fun requestKeyFrame(call: Call) {
        try {
            call.sendRequest(keyFrameRequest())
            Log.i(TAG, "Key frame requested (SIP INFO)")
        } catch (e: Exception) {
            Log.w(TAG, "Key frame request failed", e)
        }
    }

    /**
     * An event of [call]'s media. PJSIP may tell it from its media event thread, not the
     * pjsip one (mainThreadOnly is off): copy what the event says while [prm] is valid,
     * then act on the pjsip thread, where the call, its video window and [currentCall]
     * may be touched.
     */
    fun onEvent(call: Call, prm: OnCallMediaEventParam) {
        val ev = prm.ev
        val type = ev.type
        val fmt = if (type == pjmedia_event_type.PJMEDIA_EVENT_FMT_CHANGED) {
            ev.data.fmtChanged
        } else {
            null
        }
        val width = fmt?.newWidth?.toInt() ?: 0
        val height = fmt?.newHeight?.toInt() ?: 0
        pjsip.post {
            if (currentCall() !== call) return@post
            try {
                start(call)
            } catch (e: Exception) {
                Log.e(TAG, "Starting SIP video failed", e)
            }
            when (type) {
                // The decoder found the picture size: the first frame is decoded.
                pjmedia_event_type.PJMEDIA_EVENT_FMT_CHANGED -> {
                    Log.i(TAG, "SIP video ${width}x$height")
                    if (width > 0 && height > 0) _decodedSize.value = VideoSize(width, height)
                    // Only a size change once the picture is shown: the hand-over waits for
                    // a picture actually drawn ([rendered]).
                    if (_videoSize.value != null && width > 0 && height > 0) {
                        _videoSize.value = VideoSize(width, height)
                    }
                }
                // PJSIP asks the door station for a key frame itself (SIP INFO / RTCP PLI).
                pjmedia_event_type.PJMEDIA_EVENT_KEYFRAME_MISSING ->
                    Log.i(TAG, "SIP video: waiting for a key frame")
            }
        }
    }

    /** Draws the incoming SIP video into the UI's surface, once both exist. */
    private fun attach() {
        if (videoWindow == null || surface == null) return
        setWindow(surface)
        Log.i(TAG, "SIP video attached to the screen")
    }

    private fun setWindow(target: Surface?) {
        currentCall()?.let(::dropGoneWindow) // never hand a surface to a destroyed window
        val window = videoWindow ?: return
        window.setWindow(VideoWindowHandle().apply { handle.setWindow(target) })
    }

    /**
     * Forget the call's video window. Never touch it here: PJSIP has already destroyed
     * it with the call's media, and using it aborts the app (vid_port.c assertion).
     */
    fun end() {
        videoWindow = null
        videoWindowId = null
        _videoSize.value = null
        _decodedSize.value = null
    }
}

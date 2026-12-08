package io.github.isatten.doorbellus.data

import android.net.Uri
import java.util.UUID

/** A doorbell name fits a notification title and the call screen without being cut (#17). */
const val DOORBELL_NAME_MAX = 20

/** How a doorbell's RTSP address is built (#17). */
enum class RtspPreset(
    /** Stored name: never rename one, installed apps keep it. */
    val key: String,
) {
    /** The door station we test with: `/cam/realmonitor`, sub stream 1, main stream 0. */
    DAHUA("dahua"),

    /** The user's own address, with [RTSP_USER], [RTSP_PASS] and [RTSP_HOST] placeholders. */
    CUSTOM("custom"),
    ;

    companion object {
        /** The preset stored as [key]; the tested one if unknown. */
        fun fromKey(key: String?): RtspPreset = entries.firstOrNull { it.key == key } ?: DAHUA
    }
}

const val RTSP_USER = "{user}"
const val RTSP_PASS = "{pass}"
const val RTSP_HOST = "{host}"

/**
 * One door station (#17): its name, how to tell its calls apart, its camera and its door.
 * The phone line it rings on is the app's one (DoorbellConfig).
 */
data class Doorbell(
    /** Never shown nor reused: the stored settings and, later, the call history refer to it. */
    val id: String = "",
    /** Chosen by the user, at most [DOORBELL_NAME_MAX] characters; blank: the PBX's caller name. */
    val name: String = "",
    /** Its user (extension) on the PBX, to know which doorbell calls; blank: not set. */
    val sipCaller: String = "",
    // Camera
    val host: String = "",
    val username: String = "",
    val password: String = "",
    val highQuality: Boolean = false,
    /** The door's sound plays while it rings. */
    val listen: Boolean = false,
    val rtspPreset: RtspPreset = RtspPreset.DAHUA,
    /** [RtspPreset.CUSTOM]: the main stream's address template. */
    val rtspMain: String = "",
    /** [RtspPreset.CUSTOM]: the sub stream's, for the ringing screen; blank: the main one. */
    val rtspSub: String = "",
    // Door opening
    val dtmfCode: String = "",
) {
    val isCameraComplete: Boolean get() = when (rtspPreset) {
        RtspPreset.DAHUA -> host.isNotBlank() && username.isNotBlank()
        RtspPreset.CUSTOM -> rtspMain.isNotBlank()
    }

    /**
     * The camera's RTSP address. The sub stream starts faster and is what the ringing screen
     * uses; [highQuality] asks for the main one (720p on the tested door station).
     */
    fun rtspUrl(): String = when (rtspPreset) {
        RtspPreset.DAHUA -> {
            val subtype = if (highQuality) 0 else 1
            "rtsp://${credentials()}@${host.trim()}:554/cam/realmonitor?channel=1&subtype=$subtype"
        }
        RtspPreset.CUSTOM -> (if (highQuality || rtspSub.isBlank()) rtspMain else rtspSub).trim()
            .replace(RTSP_USER, Uri.encode(username))
            .replace(RTSP_PASS, Uri.encode(password))
            .replace(RTSP_HOST, host.trim())
    }

    private fun credentials() = "${Uri.encode(username)}:${Uri.encode(password)}"
}

/** A new doorbell's [Doorbell.id]. */
fun newDoorbellId(): String = UUID.randomUUID().toString()

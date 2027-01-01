package io.github.isatten.doorbellus.data

import android.net.Uri
import java.util.UUID

/** A doorbell name fits a notification title and the call screen without being cut. */
const val DOORBELL_NAME_MAX = 20

/** How a doorbell's RTSP address is built. */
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

/** What a doorbell's card on the home screen shows. */
enum class HomePicture(
    /** Stored name: never rename one, installed apps keep it. */
    val key: String,
) {
    /** A still from the doorbell's camera, refreshed while the home screen is open. */
    CAMERA("camera"),

    /** A photo the user chose, so the home screen never shows outside (privacy). */
    PHOTO("photo"),
    ;

    companion object {
        fun fromKey(key: String?): HomePicture = entries.firstOrNull { it.key == key } ?: CAMERA
    }
}

/** The shape of a doorbell's picture (#179). */
enum class PictureShape(
    /** Stored name: never rename one, installed apps keep it. */
    val key: String,
) {
    /** Told by its main stream, else 16:9 (see pictureAspect). */
    AUTO("auto"),

    /** 16:9, whatever the stream says. */
    WIDE("16:9"),

    /** 4:3, whatever the stream says. */
    STANDARD("4:3"),
    ;

    companion object {
        fun fromKey(key: String?): PictureShape = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

const val RTSP_USER = "{user}"
const val RTSP_PASS = "{pass}"
const val RTSP_HOST = "{host}"

/**
 * One door station: its name, how to tell its calls apart, its camera and its door.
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
    /**
     * [RtspPreset.CUSTOM]: the still image's HTTP address template, for the call history's
     * photo, with the same placeholders; blank: no photo. Dahua's is built in.
     */
    val snapshotTemplate: String = "",
    // Door opening
    val dtmfCode: String = "",
    /** Home Assistant entity telling whether the door is open (`binary_sensor.front_door`); blank: none. */
    val doorSensor: String = "",
    // Indoor camera
    /**
     * Indoor camera looking at the same door, shown small once the call is answered: its
     * RTSP address, with [RTSP_USER] and [RTSP_PASS] replaced by [indoorUser] and
     * [indoorPassword]; blank: none.
     */
    val indoorRtsp: String = "",
    val indoorUser: String = "",
    val indoorPassword: String = "",
    /** What its card on the home screen shows; the photo itself is a file named after [id]. */
    val homePicture: HomePicture = HomePicture.CAMERA,
    /** The picture's shape; [PictureShape.AUTO]: from its main stream. */
    val pictureShape: PictureShape = PictureShape.AUTO,
) {
    val isCameraComplete: Boolean get() = when (rtspPreset) {
        RtspPreset.DAHUA -> host.isNotBlank() && username.isNotBlank()
        RtspPreset.CUSTOM -> rtspMain.isNotBlank()
    }

    /**
     * The camera's RTSP address. The sub stream starts faster and is what the ringing screen
     * uses; [highQuality] asks for the main one (720p on the tested door station).
     */
    fun rtspUrl(): String = streamUrl(main = highQuality)

    /** The main stream's RTSP address, whatever [highQuality]: its size tells the picture's shape. */
    fun rtspMainUrl(): String = streamUrl(main = true)

    private fun streamUrl(main: Boolean): String = when (rtspPreset) {
        RtspPreset.DAHUA -> {
            val subtype = if (main) 0 else 1
            "rtsp://${credentials()}@${host.trim()}:554/cam/realmonitor?channel=1&subtype=$subtype"
        }
        RtspPreset.CUSTOM -> (if (main || rtspSub.isBlank()) rtspMain else rtspSub).trim()
            .replace(RTSP_USER, Uri.encode(username))
            .replace(RTSP_PASS, Uri.encode(password))
            .replace(RTSP_HOST, host.trim())
    }

    /**
     * The indoor camera's RTSP address; null when there is none. Typed as a full address, or
     * just `host/path` (as `192.168.1.50/cam/realmonitor?channel=1&subtype=1`): `rtsp://` is
     * added, and so are [indoorUser] and [indoorPassword] when the address holds neither
     * credentials nor the [RTSP_USER] / [RTSP_PASS] placeholders.
     */
    fun indoorRtspUrl(): String? {
        val typed = indoorRtsp.trim().ifEmpty { return null }
        val withScheme = if ("://" in typed) typed else "rtsp://$typed"
        val start = withScheme.indexOf("://") + 3
        val authority = withScheme.substring(start).substringBefore('/')
        val placeholders = RTSP_USER in withScheme || RTSP_PASS in withScheme
        val url = if (!placeholders && '@' !in authority && indoorUser.isNotBlank()) {
            withScheme.substring(0, start) + "{user}:{pass}@" + withScheme.substring(start)
        } else {
            withScheme
        }
        return url.replace(
            RTSP_USER,
            Uri.encode(indoorUser.trim()),
        ).replace(RTSP_PASS, Uri.encode(indoorPassword))
    }

    private fun credentials() = "${Uri.encode(username)}:${Uri.encode(password)}"
}

/** A new doorbell's [Doorbell.id]. */
fun newDoorbellId(): String = UUID.randomUUID().toString()

/**
 * The doorbell calling from [caller], its SIP user: the one with that extension; or,
 * if none has it, the only doorbell left without an extension, so a single doorbell works
 * without setting one. Null when no doorbell matches: the call rings without a preview
 * and the door code is never sent (it could open the wrong door).
 */
fun List<Doorbell>.forCaller(caller: String): Doorbell? {
    val user = caller.trim()
    if (user.isNotEmpty()) {
        firstOrNull { it.sipCaller.trim().equals(user, ignoreCase = true) }?.let { return it }
    }
    return filter { it.sipCaller.isBlank() }.singleOrNull()
}

/** Why a doorbell's name cannot be stored. */
enum class NameProblem {
    /** Blank: every doorbell needs a name, to tell them apart. */
    EMPTY,

    /** Another doorbell already has it (case ignored). */
    TAKEN,
}

/** What is wrong with [doorbell]'s name among [all] the doorbells; null when it can be stored. */
fun nameProblem(doorbell: Doorbell, all: List<Doorbell>): NameProblem? {
    val name = doorbell.name.trim()
    return when {
        name.isEmpty() -> NameProblem.EMPTY
        all.any {
            it.id != doorbell.id && it.name.trim().equals(name, ignoreCase = true)
        } -> NameProblem.TAKEN
        else -> null
    }
}

/** [base], or `base 2`, `base 3`... : the first name no doorbell in [all] has. */
fun uniqueDoorbellName(base: String, all: List<Doorbell>): String = generateSequence(1) { it + 1 }
    .map { n ->
        val suffix = if (n == 1) "" else " $n"
        base.trim().take(DOORBELL_NAME_MAX - suffix.length) + suffix
    }
    .first { name -> all.none { it.name.trim().equals(name, ignoreCase = true) } }

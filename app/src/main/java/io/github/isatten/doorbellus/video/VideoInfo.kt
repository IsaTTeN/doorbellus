package io.github.isatten.doorbellus.video

/*
 * What the picture on screen is, for the small line under it (Settings, Video details):
 * where it comes from, its format and size, and how long the first image took.
 */

/** Where the picture comes from: the camera's own stream, or the call's video once answered. */
enum class VideoSource(val label: String) { RTSP("RTSP"), SIP("SIP") }

data class VideoInfo(
    val source: VideoSource,
    /** As people know it: H.264, H.265; null when unknown. */
    val codec: String?,
    /** The stream's own size in pixels; 0 when unknown. */
    val width: Int,
    val height: Int,
    /** From connecting (RTSP) or answering (SIP) to the first image on screen. */
    val firstImageMs: Long,
)

/** A video MIME type's usual name: `video/avc` is H.264. */
fun codecName(mime: String?): String? = when (mime) {
    null -> null
    "video/avc" -> "H.264"
    "video/hevc" -> "H.265"
    else -> mime.substringAfter('/').uppercase()
}

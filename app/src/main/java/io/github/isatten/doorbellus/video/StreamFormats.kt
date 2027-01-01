package io.github.isatten.doorbellus.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.PictureShape
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * What each camera stream says of its picture, asked once per address with DESCRIBE
 * (see describeFormat) and kept while the app runs: at start for every doorbell, then
 * again when it rings or its picture shows, if it had not answered yet. In memory only:
 * the addresses hold the passwords.
 */
object StreamFormats {
    private val _known = MutableStateFlow<Map<String, StreamFormat>>(emptyMap())

    /** The formats known, by stream address. */
    val known: StateFlow<Map<String, StreamFormat>> = _known.asStateFlow()

    /** The format of the stream at [url], asked if not known; null when it does not say. */
    suspend fun of(url: String): StreamFormat? {
        _known.value[url]?.let { return it }
        val format = describeFormat(url) ?: return null
        Log.i(TAG, "Stream picture: ${format.describe()}")
        _known.update { it + (url to format) }
        return format
    }

    /** Asks for [doorbell]'s main stream when its shape is automatic; returns its shape. */
    suspend fun aspectOf(doorbell: Doorbell): Float {
        if (doorbell.needsFormat) of(doorbell.rtspMainUrl())
        return doorbell.aspect(_known.value)
    }
}

/** `1280x720, 16:9` or `704x576, pixels 12:11, 4:3`, with no address. */
private fun StreamFormat.describe(): String = buildString {
    append("${width}x$height")
    if (sarWidth > 0 && sarHeight > 0) append(", pixels $sarWidth:$sarHeight")
    val shape = detectedAspect(this@describe)?.let { "%.2f".format(java.util.Locale.ROOT, it) }
    append(if (shape != null) ", shape $shape" else ", shape not told: 16:9")
}

private val Doorbell.needsFormat: Boolean
    get() = pictureShape == PictureShape.AUTO && isCameraComplete

/** Width over height of this doorbell's camera picture, with the formats [known]. */
fun Doorbell.aspect(known: Map<String, StreamFormat>): Float =
    pictureAspect(pictureShape, if (needsFormat) known[rtspMainUrl()] else null)

/** [doorbell]'s picture shape on screen; asks its main stream once if not known yet. */
@Composable
fun rememberAspect(doorbell: Doorbell): Float {
    val known by StreamFormats.known.collectAsState()
    val url = doorbell.takeIf { it.needsFormat }?.rtspMainUrl()
    LaunchedEffect(url) { url?.let { StreamFormats.of(it) } }
    return doorbell.aspect(known)
}

/**
 * The shape of the picture of the camera at [url], which has no setting of its own (the
 * indoor camera): from that stream, else 16:9.
 */
@Composable
fun rememberStreamAspect(url: String): Float {
    val known by StreamFormats.known.collectAsState()
    LaunchedEffect(url) { StreamFormats.of(url) }
    return pictureAspect(PictureShape.AUTO, known[url])
}

/**
 * Width over height of [doorbell]'s SIP video, [width] x [height] (0: not known yet): its
 * setting; else that size when it tells (see pictureAspect); else the camera's shape, from
 * the formats [known]; else 16:9. No doorbell: as [PictureShape.AUTO].
 */
fun sipAspect(
    doorbell: Doorbell?,
    known: Map<String, StreamFormat>,
    width: Int,
    height: Int,
): Float {
    val setting = doorbell?.pictureShape ?: PictureShape.AUTO
    if (setting != PictureShape.AUTO) return pictureAspect(setting, null)
    return detectedAspect(StreamFormat(width, height)) ?: doorbell?.aspect(known) ?: WIDE_ASPECT
}

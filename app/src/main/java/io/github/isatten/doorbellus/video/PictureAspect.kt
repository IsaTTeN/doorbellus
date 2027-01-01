package io.github.isatten.doorbellus.video

import io.github.isatten.doorbellus.data.PictureShape

/*
 * The shape a doorbell's picture is drawn with, on screen and in recordings (#179). Many
 * door stations squeeze a 16:9 scene into sizes such as 352x288 (CIF) or 704x576 (D1), so
 * the size alone does not tell: decided in this order, nothing changing for them.
 */

/** A 16:9 picture: the shape when nothing tells otherwise. */
const val WIDE_ASPECT = 16f / 9f

/** A 4:3 picture. */
const val STANDARD_ASPECT = 4f / 3f

/**
 * Width over height of a picture whose [setting] is the user's, and [format] what its
 * stream says (null: not known):
 * 1. the [setting], unless it is [PictureShape.AUTO];
 * 2. the pixel shape, when the stream sends one other than square;
 * 3. the size, when it is exactly 16:9 (1280x720, 1920x1080...) or 4:3 (640x480...);
 * 4. otherwise 16:9: D1, CIF, WVGA and the like are a squeezed 16:9 scene on the door
 *    stations tested.
 */
fun pictureAspect(setting: PictureShape, format: StreamFormat?): Float = when (setting) {
    PictureShape.WIDE -> WIDE_ASPECT
    PictureShape.STANDARD -> STANDARD_ASPECT
    PictureShape.AUTO -> format?.let(::detectedAspect) ?: WIDE_ASPECT
}

/** Steps 2 and 3 of [pictureAspect]; null when [format] does not tell. */
internal fun detectedAspect(format: StreamFormat): Float? {
    val (w, h, sarW, sarH) = format
    if (w <= 0 || h <= 0) return null
    // A square pixel says nothing: many encoders write 1:1 for a squeezed picture too.
    if (sarW > 0 && sarH > 0 && sarW != sarH) return w.toFloat() * sarW / (h.toFloat() * sarH)
    return when {
        w * 9 == h * 16 -> WIDE_ASPECT
        w * 3 == h * 4 -> STANDARD_ASPECT
        else -> null
    }
}

/** A rectangle in pixels, from its bottom-left corner (as glViewport takes it). */
data class Viewport(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * The largest [aspect]-shaped rectangle centred in a [width] x [height] canvas: a narrower
 * picture gets black bars at the sides, a wider one above and below, never stretched. Even
 * sizes, as video encoders like them.
 */
fun fitInside(width: Int, height: Int, aspect: Float): Viewport {
    val canvas = width.toFloat() / height
    return if (aspect < canvas) {
        val w = (Math.round(height * aspect / 2f) * 2).coerceIn(2, width)
        Viewport((width - w) / 2, 0, w, height)
    } else {
        val h = (Math.round(width / aspect / 2f) * 2).coerceIn(2, height)
        Viewport(0, (height - h) / 2, width, h)
    }
}
